/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.data.cloud

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleCloudGeminiBillingRepositoryTest {
  private fun json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
    respond(body, status, headersOf(HttpHeaders.ContentType to listOf("application/json")))

  @Test
  fun paidProjectIsResolvedFromApiKeyAndRequiresBillingAndGenerativeLanguageApi() = runBlocking {
    val paths = mutableListOf<String>()
    val client = HttpClient(MockEngine { request ->
      assertEquals("Bearer oauth-token", request.headers[HttpHeaders.Authorization])
      paths += request.url.encodedPath
      when {
        request.url.encodedPath.endsWith("/keys:lookupKey") -> {
          assertEquals("AIza-test-key", request.url.parameters["keyString"])
          json("""{"parent":"projects/123456789/locations/global","name":"projects/123456789/locations/global/keys/key-id"}""")
        }
        request.url.encodedPath.endsWith("/keys/key-id") -> {
          json("""{"name":"projects/123456789/locations/global/keys/key-id","restrictions":{"apiTargets":[{"service":"generativelanguage.googleapis.com"}]}}""")
        }
        request.url.encodedPath.endsWith("/billingInfo") -> {
          assertTrue(request.url.encodedPath.contains("/projects/123456789/"))
          json("""{"projectId":"gemini-project","billingEnabled":true,"billingAccountName":"billingAccounts/ABC"}""")
        }
        request.url.encodedPath.endsWith("/generativelanguage.googleapis.com") -> {
          assertTrue(request.url.encodedPath.contains("/projects/123456789/"))
          json("""{"state":"ENABLED"}""")
        }
        else -> error("Unexpected Google Cloud endpoint: ${request.url}")
      }
    })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("AIza-test-key", "oauth-token")
      assertEquals(CloudAccountVerificationStatus.VERIFIED, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.ENABLED, result.paidTierAccess)
      assertEquals(CloudPaidUsageReadiness.READY, result.paidUsageReadiness)
      assertEquals("123456789", result.accountIdentity)
      assertEquals("gemini-project", result.accountLabel)
      assertEquals(true, result.projectBillingEnabled)
      assertEquals(true, result.generativeLanguageApiEnabled)
      assertEquals(true, result.apiKeyAllowedForGenerativeLanguage)
      assertEquals(4, paths.size)
      assertTrue(result.explanation.contains("spending consent remain separate"))
    } finally { client.close() }
  }

  @Test
  fun apiKeyRestrictionThatExcludesGeminiBlocksPaidUsage() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      when {
        request.url.encodedPath.endsWith("/keys:lookupKey") -> json("""{"parent":"projects/41/locations/global","name":"projects/41/locations/global/keys/k"}""")
        request.url.encodedPath.endsWith("/keys/k") -> json("""{"name":"projects/41/locations/global/keys/k","restrictions":{"apiTargets":[{"service":"storage.googleapis.com"}]}}""")
        else -> error("Billing and Service Usage must not be queried for a Gemini-restricted key")
      }
    })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("key", "token")
      assertEquals(CloudAccountVerificationStatus.VERIFIED, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.DISABLED, result.paidTierAccess)
      assertEquals(CloudPaidUsageReadiness.BLOCKED, result.paidUsageReadiness)
      assertEquals(false, result.apiKeyAllowedForGenerativeLanguage)
    } finally { client.close() }
  }

  @Test
  fun disabledProjectBillingBlocksPaidUsageEvenWhenApiIsEnabled() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      when {
        request.url.encodedPath.endsWith("/keys:lookupKey") -> json("""{"parent":"projects/42/locations/global","name":"projects/42/locations/global/keys/k"}""")
        request.url.encodedPath.endsWith("/keys/k") -> json("""{"name":"projects/42/locations/global/keys/k"}""")
        request.url.encodedPath.endsWith("/billingInfo") -> json("""{"projectId":"no-billing","billingEnabled":false}""")
        request.url.encodedPath.endsWith("/generativelanguage.googleapis.com") -> json("""{"state":"ENABLED"}""")
        else -> error("Unexpected endpoint")
      }
    })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("key", "token")
      assertEquals(CloudPaidTierAccess.DISABLED, result.paidTierAccess)
      assertEquals(CloudPaidUsageReadiness.BLOCKED, result.paidUsageReadiness)
      assertEquals(false, result.projectBillingEnabled)
      assertEquals(true, result.generativeLanguageApiEnabled)
    } finally { client.close() }
  }

  @Test
  fun disabledGenerativeLanguageApiBlocksPaidUsageEvenWhenBillingIsEnabled() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      when {
        request.url.encodedPath.endsWith("/keys:lookupKey") -> json("""{"parent":"projects/43/locations/global","name":"projects/43/locations/global/keys/k"}""")
        request.url.encodedPath.endsWith("/keys/k") -> json("""{"name":"projects/43/locations/global/keys/k"}""")
        request.url.encodedPath.endsWith("/billingInfo") -> json("""{"projectId":"api-disabled","billingEnabled":true}""")
        request.url.encodedPath.endsWith("/generativelanguage.googleapis.com") -> json("""{"state":"DISABLED"}""")
        else -> error("Unexpected endpoint")
      }
    })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("key", "token")
      assertEquals(CloudPaidTierAccess.DISABLED, result.paidTierAccess)
      assertEquals(CloudPaidUsageReadiness.BLOCKED, result.paidUsageReadiness)
      assertEquals(true, result.projectBillingEnabled)
      assertEquals(false, result.generativeLanguageApiEnabled)
    } finally { client.close() }
  }

  @Test
  fun keyLookupPermissionFailureNeverGuessesProjectOrPaidAccess() = runBlocking {
    var calls = 0
    val client = HttpClient(MockEngine {
      calls++
      json("{}", HttpStatusCode.Forbidden)
    })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("key", "token")
      assertEquals(CloudAccountVerificationStatus.UNKNOWN, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.UNKNOWN, result.paidTierAccess)
      assertNull(result.accountIdentity)
      assertEquals(1, calls)
    } finally { client.close() }
  }

  @Test
  fun missingApiKeyResourceNameDoesNotClaimProjectOwnership() = runBlocking {
    val client = HttpClient(MockEngine {
      json("""{"parent":"projects/46/locations/global"}""")
    })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("key", "token")
      assertEquals(CloudAccountVerificationStatus.UNKNOWN, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.UNKNOWN, result.paidTierAccess)
      assertEquals("46", result.accountIdentity)
    } finally { client.close() }
  }

  @Test
  fun apiKeyResourceFromDifferentProjectDoesNotVerifyOwnership() = runBlocking {
    val client = HttpClient(MockEngine {
      json("""{"parent":"projects/49/locations/global","name":"projects/50/locations/global/keys/k"}""")
    })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("key", "token")
      assertEquals(CloudAccountVerificationStatus.UNKNOWN, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.UNKNOWN, result.paidTierAccess)
      assertEquals("49", result.accountIdentity)
    } finally { client.close() }
  }

  @Test
  fun keyMetadataPermissionFailureDoesNotAssumeAnUnrestrictedKey() = runBlocking {
    val paths = mutableListOf<String>()
    val client = HttpClient(MockEngine { request ->
      paths += request.url.encodedPath
      when {
        request.url.encodedPath.endsWith("/keys:lookupKey") ->
          json("""{"parent":"projects/51/locations/global","name":"projects/51/locations/global/keys/k"}""")
        request.url.encodedPath.endsWith("/keys/k") -> json("{}", HttpStatusCode.Forbidden)
        else -> error("Billing and Service Usage must not be queried without API-key restriction evidence")
      }
    })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("key", "token")
      assertEquals(CloudAccountVerificationStatus.UNKNOWN, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.UNKNOWN, result.paidTierAccess)
      assertNull(result.apiKeyAllowedForGenerativeLanguage)
      assertEquals(2, paths.size)
    } finally { client.close() }
  }

  @Test
  fun billingPermissionFailureRetainsKeyOwnedProjectButDoesNotClaimPaidAccess() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      when {
        request.url.encodedPath.endsWith("/keys:lookupKey") -> json("""{"parent":"projects/44/locations/global","name":"projects/44/locations/global/keys/k"}""")
        request.url.encodedPath.endsWith("/keys/k") -> json("""{"name":"projects/44/locations/global/keys/k"}""")
        request.url.encodedPath.endsWith("/billingInfo") -> json("{}", HttpStatusCode.Forbidden)
        else -> error("Service Usage must not be queried when billing verification fails")
      }
    })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("key", "token")
      assertEquals(CloudAccountVerificationStatus.UNKNOWN, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.UNKNOWN, result.paidTierAccess)
      assertEquals("44", result.accountIdentity)
      assertNull(result.projectBillingEnabled)
    } finally { client.close() }
  }

  @Test
  fun missingServiceStateDoesNotUpgradeProjectToPaid() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      when {
        request.url.encodedPath.endsWith("/keys:lookupKey") -> json("""{"parent":"projects/45/locations/global","name":"projects/45/locations/global/keys/k"}""")
        request.url.encodedPath.endsWith("/keys/k") -> json("""{"name":"projects/45/locations/global/keys/k"}""")
        request.url.encodedPath.endsWith("/billingInfo") -> json("""{"projectId":"incomplete","billingEnabled":true}""")
        request.url.encodedPath.endsWith("/generativelanguage.googleapis.com") -> json("{}")
        else -> error("Unexpected endpoint")
      }
    })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("key", "token")
      assertEquals(CloudAccountVerificationStatus.UNKNOWN, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.UNKNOWN, result.paidTierAccess)
      assertNull(result.generativeLanguageApiEnabled)
    } finally { client.close() }
  }

  @Test
  fun malformedApiKeyRestrictionDoesNotAssumeGeminiIsAllowed() = runBlocking {
    val client = HttpClient(MockEngine {
      when {
        it.url.encodedPath.endsWith("/keys:lookupKey") -> json("""{"parent":"projects/47/locations/global","name":"projects/47/locations/global/keys/k"}""")
        it.url.encodedPath.endsWith("/keys/k") -> json("""{"name":"projects/47/locations/global/keys/k","restrictions":{"apiTargets":"not-an-array"}}""")
        else -> error("Unexpected endpoint")
      }
    })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("key", "token")
      assertEquals(CloudAccountVerificationStatus.UNKNOWN, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.UNKNOWN, result.paidTierAccess)
      assertNull(result.apiKeyAllowedForGenerativeLanguage)
    } finally { client.close() }
  }

  @Test
  fun unrecognizedServiceUsageStateDoesNotClaimApiIsDisabled() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      when {
        request.url.encodedPath.endsWith("/keys:lookupKey") -> json("""{"parent":"projects/48/locations/global","name":"projects/48/locations/global/keys/k"}""")
        request.url.encodedPath.endsWith("/keys/k") -> json("""{"name":"projects/48/locations/global/keys/k"}""")
        request.url.encodedPath.endsWith("/billingInfo") -> json("""{"projectId":"unknown-state","billingEnabled":true}""")
        request.url.encodedPath.endsWith("/generativelanguage.googleapis.com") -> json("""{"state":"PENDING"}""")
        else -> error("Unexpected endpoint")
      }
    })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("key", "token")
      assertEquals(CloudAccountVerificationStatus.UNKNOWN, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.UNKNOWN, result.paidTierAccess)
      assertNull(result.generativeLanguageApiEnabled)
    } finally { client.close() }
  }

  @Test
  fun blankCredentialsFailClosedWithoutNetworkRequests() = runBlocking {
    val client = HttpClient(MockEngine { error("No request expected") })
    try {
      val result = GoogleCloudGeminiBillingRepository(client).verifyProject("", "token")
      assertEquals(CloudPaidTierAccess.UNKNOWN, result.paidTierAccess)
      assertFalse(result.isFreshAt(result.checkedAtEpochMillis - 1L))
    } finally { client.close() }
  }
}

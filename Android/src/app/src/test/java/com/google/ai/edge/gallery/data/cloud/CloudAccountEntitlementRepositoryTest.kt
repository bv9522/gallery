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
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudAccountEntitlementRepositoryTest {
  private class FakeCredentials : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? = "test-key"
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }

  @Test
  fun geminiSuccessfulApiKeyCheckDoesNotClaimPaidBilling() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      assertEquals("test-key", request.headers["x-goog-api-key"])
      assertEquals("1", request.url.parameters["pageSize"])
      respond("""{"models":[{"name":"models/gemini-test"}]}""", HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val result = CloudAccountEntitlementRepository(client, FakeCredentials()).refreshGemini()
      assertEquals(CloudAccountVerificationStatus.VERIFIED, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.UNKNOWN, result.paidTierAccess)
      assertEquals(CloudPaidUsageReadiness.UNKNOWN, result.paidUsageReadiness)
      assertTrue(result.explanation.contains("does not establish"))
    } finally { client.close() }
  }

  @Test
  fun geminiBillingCannotBeInferredFromForbiddenApiKeyCheck() = runBlocking {
    val client = HttpClient(MockEngine { respond("{}", HttpStatusCode.Forbidden) })
    try {
      val result = CloudAccountEntitlementRepository(client, FakeCredentials()).refreshGemini()
      assertEquals(CloudAccountVerificationStatus.UNKNOWN, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.UNKNOWN, result.paidTierAccess)
    } finally { client.close() }
  }

  @Test
  fun rejectedGeminiApiKeyIsDistinguishedFromUnknownBillingVerification() = runBlocking {
    val client = HttpClient(MockEngine { respond("{}", HttpStatusCode.Unauthorized) })
    try {
      val result = CloudAccountEntitlementRepository(client, FakeCredentials()).refreshGemini()
      assertEquals(CloudAccountVerificationStatus.REJECTED, result.verificationStatus)
      assertEquals(CloudPaidTierAccess.UNKNOWN, result.paidTierAccess)
    } finally { client.close() }
  }

  @Test
  fun openRouterKeyMetadataSeparatesPurchaseHistoryQuotaAndSpendLimits() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      assertEquals("Bearer test-key", request.headers[HttpHeaders.Authorization])
      respond("""{"data":{"label":"Gallery key","is_free_tier":true,"free_model_daily_requests":{"used":2,"limit":50,"remaining":48},"usage_daily":0.25,"limit":5,"limit_remaining":4.75,"effective_budget":{"scope":"workspace","remaining_usd":3.0},"budgets":[{"scope":"workspace","limit_usd":10.0,"spend_usd":7.0,"remaining_usd":3.0,"reset_interval":"weekly","resets_at":"2027-01-05T00:00:00Z"}]}}""",
        HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val result = OpenRouterUsageRepository(client, FakeCredentials()).refresh()
      assertEquals(2, result.freeModelQuota?.usedToday)
      assertEquals(48, result.freeModelQuota?.remainingToday)
      assertEquals(0.25, result.usageUsdToday!!, 0.0001)
      assertEquals(4.75, result.remainingCreditUsd!!, 0.0001)
      val entitlement = result.accountEntitlement!!
      assertEquals(CloudAccountVerificationStatus.VERIFIED, entitlement.verificationStatus)
      assertEquals(CloudCreditPurchaseHistory.NO_PURCHASED_CREDITS, entitlement.creditPurchaseHistory)
      assertEquals(CloudPaidTierAccess.UNKNOWN, entitlement.paidTierAccess)
      assertEquals(CloudPaidUsageReadiness.UNKNOWN, entitlement.paidUsageReadiness)
      assertEquals(5.0, entitlement.keySpendLimitUsd!!, 0.0001)
      assertEquals(3.0, entitlement.effectiveBudgetRemainingUsd!!, 0.0001)
      assertEquals("workspace", entitlement.effectiveBudgetScope)
      assertEquals("weekly", entitlement.applicableBudgets.single().resetInterval)
      assertEquals(10.0, entitlement.applicableBudgets.single().limitUsd!!, 0.0001)
    } finally { client.close() }
  }

  @Test
  fun openRouterUnauthorizedKeyCannotProduceVerifiedEntitlement() = runBlocking {
    val client = HttpClient(MockEngine { respond("{}", HttpStatusCode.Unauthorized) })
    try {
      var failedClosed = false
      try {
        OpenRouterUsageRepository(client, FakeCredentials()).refresh()
      } catch (error: CloudProviderException) {
        failedClosed = error.message?.contains("401") == true
      }
      assertTrue(failedClosed)
    } finally { client.close() }
  }

  @Test
  fun historicalCreditPurchaseDoesNotProveCurrentPaidAccess() = runBlocking {
    val client = HttpClient(MockEngine {
      respond("""{"data":{"is_free_tier":false,"limit":5,"limit_remaining":2,"effective_budget":{"remaining_usd":2.0}}}""",
        HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val entitlement = OpenRouterUsageRepository(client, FakeCredentials()).refresh().accountEntitlement!!
      assertEquals(CloudCreditPurchaseHistory.HAS_PURCHASED_CREDITS, entitlement.creditPurchaseHistory)
      assertEquals(CloudPaidTierAccess.UNKNOWN, entitlement.paidTierAccess)
      assertEquals(CloudPaidUsageReadiness.UNKNOWN, entitlement.paidUsageReadiness)
    } finally { client.close() }
  }

  @Test
  fun exhaustedOpenRouterKeyOrEffectiveBudgetBlocksPaidReadiness() = runBlocking {
    val client = HttpClient(MockEngine {
      respond("""{"data":{"is_free_tier":false,"limit":5,"limit_remaining":2,"effective_budget":{"remaining_usd":0.0}}}""",
        HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val entitlement = OpenRouterUsageRepository(client, FakeCredentials()).refresh().accountEntitlement!!
      assertEquals(CloudPaidTierAccess.UNKNOWN, entitlement.paidTierAccess)
      assertEquals(CloudPaidUsageReadiness.BLOCKED, entitlement.paidUsageReadiness)
    } finally { client.close() }
  }

  @Test
  fun entitlementFreshnessExpiresWithoutChangingVerificationEvidence() {
    val evidence = CloudAccountEntitlementSnapshot(
      provider = CloudProvider.OPENROUTER,
      verificationStatus = CloudAccountVerificationStatus.VERIFIED,
      evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
      checkedAtEpochMillis = 1_000L,
      explanation = "test",
    )
    assertTrue(evidence.isFreshAt(2_000L))
    assertFalse(evidence.isFreshAt(1_000L + 24L * 60L * 60L * 1000L + 1L))
  }
}

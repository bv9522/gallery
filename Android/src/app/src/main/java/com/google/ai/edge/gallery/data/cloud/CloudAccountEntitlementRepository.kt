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
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Verifies Gemini API-key authentication only. The Developer API key does not grant the OAuth
 * permission needed to inspect the linked Google Cloud project's billing account, so paid-tier
 * entitlement deliberately remains UNKNOWN until a separate authorized billing check exists.
 */
@Singleton
class CloudAccountEntitlementRepository @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) {
  suspend fun refreshGemini(): CloudAccountEntitlementSnapshot {
    val apiKey = credentials.getApiKey(CloudProvider.GEMINI_DEVELOPER)
      ?: throw CloudProviderException(CloudProvider.GEMINI_DEVELOPER, null, "Gemini API key is not configured.")
    val now = System.currentTimeMillis()
    return try {
      val response = httpClient.get("https://generativelanguage.googleapis.com/v1beta/models") {
        header("x-goog-api-key", apiKey)
        parameter("pageSize", 1)
      }
      if (response.status.isSuccess()) {
        val parsed = runCatching { Json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
        if (parsed == null || parsed["models"] !is JsonArray) {
          unknown(now, "Gemini returned a successful but malformed catalog response; account verification is unknown.")
        } else {
          CloudAccountEntitlementSnapshot(
            provider = CloudProvider.GEMINI_DEVELOPER,
            verificationStatus = CloudAccountVerificationStatus.VERIFIED,
            paidTierAccess = CloudPaidTierAccess.UNKNOWN,
            paidUsageReadiness = CloudPaidUsageReadiness.UNKNOWN,
            evidenceSourceUrl = "https://ai.google.dev/api/models",
            checkedAtEpochMillis = now,
            explanation = "The Gemini API key was accepted. This does not establish whether the associated Google Cloud project has paid Gemini API billing enabled. A separate Google Cloud OAuth billing check is required; paid access remains Unknown.",
          )
        }
      } else if (response.status == HttpStatusCode.Unauthorized) {
        CloudAccountEntitlementSnapshot(
          provider = CloudProvider.GEMINI_DEVELOPER,
          verificationStatus = CloudAccountVerificationStatus.REJECTED,
          paidTierAccess = CloudPaidTierAccess.UNKNOWN,
          paidUsageReadiness = CloudPaidUsageReadiness.UNKNOWN,
          evidenceSourceUrl = "https://ai.google.dev/api/models",
          checkedAtEpochMillis = now,
          explanation = "Google rejected the Gemini API key. Paid-tier entitlement remains Unknown.",
        )
      } else {
        unknown(now, "Gemini account verification could not be completed (HTTP ${response.status.value}); paid access remains Unknown.")
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      unknown(now, "Gemini account verification failed; paid access remains Unknown.")
    }
  }

  private fun unknown(now: Long, explanation: String) = CloudAccountEntitlementSnapshot(
    provider = CloudProvider.GEMINI_DEVELOPER,
    verificationStatus = CloudAccountVerificationStatus.UNKNOWN,
    paidTierAccess = CloudPaidTierAccess.UNKNOWN,
    paidUsageReadiness = CloudPaidUsageReadiness.UNKNOWN,
    evidenceSourceUrl = "https://cloud.google.com/billing/docs/reference/rest/v1/projects/getBillingInfo",
    checkedAtEpochMillis = now,
    explanation = explanation,
  )
}

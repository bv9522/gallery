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
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Read-only verification of the Google Cloud project that owns the configured Gemini API key.
 *
 * The key lookup binds the API key to its actual parent project; Gallery never asks the user to
 * guess or manually type a project ID. Cloud Billing and Service Usage are then queried for that
 * same project. This is evidence of project-level paid-service configuration, not a spending
 * authorization or a promise that every model/quota is available.
 */
@Singleton
class GoogleCloudGeminiBillingRepository @Inject constructor(
  private val httpClient: HttpClient,
) {
  suspend fun verifyProject(apiKey: String, oauthAccessToken: String): CloudAccountEntitlementSnapshot {
    val checkedAt = System.currentTimeMillis()
    if (apiKey.isBlank() || oauthAccessToken.isBlank()) {
      return unknown(checkedAt, "A Gemini API key and Google Cloud read-only authorization are both required.")
    }
    return try {
      val lookup = httpClient.get(KEY_LOOKUP_URL) {
        header(HttpHeaders.Authorization, "Bearer $oauthAccessToken")
        parameter("keyString", apiKey)
      }
      if (!lookup.status.isSuccess()) {
        return unknown(
          checkedAt,
          "Google could not resolve the Gemini API key to its owning project (HTTP ${lookup.status.value}). Check the Google Cloud API Keys lookup permission and OAuth authorization.",
        )
      }
      val lookupJson = parseObject(lookup.bodyAsText())
        ?: return unknown(checkedAt, "Google returned malformed API-key ownership evidence.")
      val projectNumber = lookupJson.string("parent")
        ?.removePrefix("projects/")?.substringBefore("/")
        ?.takeIf { it.matches(Regex("[0-9]+")) }
        ?: return unknown(checkedAt, "Google did not return a valid owning project number for this API key.")
      val apiKeyResource = lookupJson.string("name")
      val expectedKeyResource = Regex(
        "^projects/${Regex.escape(projectNumber)}/locations/[^/]+/keys/[^/]+$"
      )
      if (apiKeyResource.isNullOrBlank() || !expectedKeyResource.matches(apiKeyResource)) {
        return unknown(
          checkedAt,
          "Google did not return a valid API-key resource identity under the resolved owning project.",
          projectNumber,
        )
      }

      // LookupKey returns only parent + name. Restrictions are available from GetKey, so do
      // not infer an unrestricted key from the LookupKey response's intentionally absent fields.
      val keyMetadataResponse = httpClient.get("https://apikeys.googleapis.com/v2/$apiKeyResource") {
        header(HttpHeaders.Authorization, "Bearer $oauthAccessToken")
      }
      if (!keyMetadataResponse.status.isSuccess()) {
        return unknown(
          checkedAt,
          "The Gemini API key's restrictions could not be verified (HTTP \${keyMetadataResponse.status.value}). Paid access remains Unknown.",
          projectNumber,
        )
      }
      val keyMetadata = parseObject(keyMetadataResponse.bodyAsText())
        ?: return unknown(checkedAt, "Google returned malformed API-key metadata.", projectNumber)
      if (keyMetadata.string("name") != apiKeyResource) {
        return unknown(
          checkedAt,
          "Google API-key metadata did not match the exact key resource returned by LookupKey.",
          projectNumber,
        )
      }
      val restrictionsElement = keyMetadata["restrictions"]
      val restrictions = when (restrictionsElement) {
        null -> null // GetKey reports no restrictions object: no API-target restriction is configured.
        is JsonObject -> restrictionsElement
        else -> return unknown(
          checkedAt,
          "Google returned malformed API-key restrictions.",
          projectNumber,
        )
      }
      val apiTargetsElement = restrictions?.get("apiTargets")
      val apiTargets = when (apiTargetsElement) {
        null -> null // No API-target restriction was configured.
        is JsonArray -> apiTargetsElement.map { element ->
          (element as? JsonObject)?.string("service")
            ?: return unknown(checkedAt, "Google returned malformed API-key API-target restrictions.", projectNumber)
        }
        else -> return unknown(
          checkedAt,
          "Google returned malformed API-key API-target restrictions.",
          projectNumber,
        )
      }
      if (apiTargets != null && apiTargets.isEmpty()) {
        return unknown(
          checkedAt,
          "Google returned an empty API-target restriction list; Gemini access cannot be established.",
          projectNumber,
        )
      }
      val keyAllowsGenerativeLanguage = apiTargets == null ||
        "generativelanguage.googleapis.com" in apiTargets
      if (!keyAllowsGenerativeLanguage) {
        return CloudAccountEntitlementSnapshot(
          provider = CloudProvider.GEMINI_DEVELOPER,
          verificationStatus = CloudAccountVerificationStatus.VERIFIED,
          paidTierAccess = CloudPaidTierAccess.DISABLED,
          paidUsageReadiness = CloudPaidUsageReadiness.BLOCKED,
          accountIdentity = projectNumber,
          apiKeyAllowedForGenerativeLanguage = false,
          evidenceSourceUrl = KEY_LOOKUP_DOCS_URL,
          checkedAtEpochMillis = checkedAt,
          explanation = "The Gemini API key belongs to project $projectNumber, but its API restrictions do not allow generativelanguage.googleapis.com. Paid Gemini API use with this key is blocked.",
        )
      }

      val billing = httpClient.get("$CLOUD_BILLING_BASE/projects/$projectNumber/billingInfo") {
        header(HttpHeaders.Authorization, "Bearer $oauthAccessToken")
      }
      if (!billing.status.isSuccess()) {
        return unknown(
          checkedAt,
          "The Gemini key belongs to project $projectNumber, but Cloud Billing could not verify its billing state (HTTP ${billing.status.value}). Check resourcemanager.projects.get permission.",
          projectNumber,
        )
      }
      val billingJson = parseObject(billing.bodyAsText())
        ?: return unknown(checkedAt, "Cloud Billing returned malformed project billing evidence.", projectNumber)
      val billingEnabled = billingJson.boolean("billingEnabled")
        ?: return unknown(checkedAt, "Cloud Billing did not report billingEnabled for project $projectNumber.", projectNumber)
      val projectId = billingJson.string("projectId") ?: projectNumber

      val service = httpClient.get("$SERVICE_USAGE_BASE/projects/$projectNumber/services/generativelanguage.googleapis.com") {
        header(HttpHeaders.Authorization, "Bearer $oauthAccessToken")
      }
      if (!service.status.isSuccess()) {
        return CloudAccountEntitlementSnapshot(
          provider = CloudProvider.GEMINI_DEVELOPER,
          verificationStatus = CloudAccountVerificationStatus.VERIFIED,
          paidTierAccess = CloudPaidTierAccess.UNKNOWN,
          paidUsageReadiness = CloudPaidUsageReadiness.UNKNOWN,
          accountIdentity = projectNumber,
          projectBillingEnabled = billingEnabled,
          apiKeyAllowedForGenerativeLanguage = true,
          accountLabel = projectId,
          evidenceSourceUrl = SERVICE_USAGE_DOCS_URL,
          checkedAtEpochMillis = checkedAt,
          explanation = "The API key is bound to Google Cloud project $projectId and billing is ${if (billingEnabled) "enabled" else "disabled"}, but Generative Language API enablement could not be verified (HTTP ${service.status.value}). Paid access remains Unknown.",
        )
      }
      val serviceJson = parseObject(service.bodyAsText())
        ?: return unknown(checkedAt, "Service Usage returned malformed API enablement evidence.", projectNumber)
      val serviceEnabled = when (serviceJson.string("state")?.uppercase()) {
        "ENABLED" -> true
        "DISABLED" -> false
        else -> return unknown(
          checkedAt,
          "Service Usage did not return a recognized Generative Language API state.",
          projectNumber,
        )
      }

      val paidAccess = if (billingEnabled && serviceEnabled && keyAllowsGenerativeLanguage) CloudPaidTierAccess.ENABLED
        else CloudPaidTierAccess.DISABLED
      val readiness = if (billingEnabled && serviceEnabled && keyAllowsGenerativeLanguage) CloudPaidUsageReadiness.READY
        else CloudPaidUsageReadiness.BLOCKED
      CloudAccountEntitlementSnapshot(
        provider = CloudProvider.GEMINI_DEVELOPER,
        verificationStatus = CloudAccountVerificationStatus.VERIFIED,
        paidTierAccess = paidAccess,
        paidUsageReadiness = readiness,
        accountIdentity = projectNumber,
        projectBillingEnabled = billingEnabled,
        generativeLanguageApiEnabled = serviceEnabled,
        apiKeyAllowedForGenerativeLanguage = true,
        accountLabel = projectId,
        evidenceSourceUrl = CLOUD_BILLING_DOCS_URL,
        checkedAtEpochMillis = checkedAt,
        explanation = when {
          !billingEnabled -> "The Gemini API key belongs to project $projectId, but that project does not have an open Cloud Billing account. Paid Gemini API usage is not enabled."
          !serviceEnabled -> "Project $projectId has Cloud Billing enabled, but the Generative Language API is disabled. Paid Gemini API use is not ready."
          else -> "The Gemini API key was resolved to project $projectId. Cloud Billing is enabled and the Generative Language API is enabled. This verifies project-level paid-service configuration only; model-specific tier, quota, and explicit user spending consent remain separate."
        },
      )
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      unknown(checkedAt, "Google Cloud project billing verification failed; paid access remains Unknown.")
    }
  }

  private fun unknown(now: Long, explanation: String, projectNumber: String? = null) =
    CloudAccountEntitlementSnapshot(
      provider = CloudProvider.GEMINI_DEVELOPER,
      verificationStatus = CloudAccountVerificationStatus.UNKNOWN,
      paidTierAccess = CloudPaidTierAccess.UNKNOWN,
      paidUsageReadiness = CloudPaidUsageReadiness.UNKNOWN,
      accountIdentity = projectNumber,
      evidenceSourceUrl = KEY_LOOKUP_DOCS_URL,
      checkedAtEpochMillis = now,
      explanation = explanation,
    )

  private fun parseObject(raw: String): JsonObject? =
    runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()

  private fun JsonObject.string(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

  private fun JsonObject.boolean(name: String): Boolean? =
    (this[name] as? JsonPrimitive)?.booleanOrNull

  private companion object {
    const val KEY_LOOKUP_URL = "https://apikeys.googleapis.com/v2/keys:lookupKey"
    const val CLOUD_BILLING_BASE = "https://cloudbilling.googleapis.com/v1"
    const val SERVICE_USAGE_BASE = "https://serviceusage.googleapis.com/v1"
    const val KEY_LOOKUP_DOCS_URL = "https://docs.cloud.google.com/api-keys/docs/get-info-api-keys"
    const val CLOUD_BILLING_DOCS_URL = "https://docs.cloud.google.com/billing/docs/reference/rest/v1/projects/getBillingInfo"
    const val SERVICE_USAGE_DOCS_URL = "https://docs.cloud.google.com/service-usage/docs/reference/rest/v1/services/get"
  }
}

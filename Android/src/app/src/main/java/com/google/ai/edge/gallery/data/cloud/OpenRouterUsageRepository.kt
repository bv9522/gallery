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
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.contentOrNull

@Singleton
class OpenRouterUsageRepository @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) {
  suspend fun refresh(): OpenRouterUsageSnapshot {
    val apiKey = credentials.getApiKey(CloudProvider.OPENROUTER)
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, null, "OpenRouter API key is not configured.")
    val response = httpClient.get("https://openrouter.ai/api/v1/key") {
      header(HttpHeaders.Authorization, "Bearer $apiKey")
    }
    if (!response.status.isSuccess()) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER, response.status.value,
        "OpenRouter account verification failed (HTTP ${response.status.value}).",
      )
    }
    val root = Json.parseToJsonElement(response.bodyAsText()) as? JsonObject
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, null, "OpenRouter account response was malformed.")
    val data = root["data"] as? JsonObject
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, null, "OpenRouter account response did not include data.")
    val quota = (data["free_model_daily_requests"] as? JsonObject)?.let { q ->
      val used = q.int("used")
      val limit = q.int("limit")
      val remaining = q.int("remaining")
      if (used != null && limit != null && remaining != null &&
        used >= 0 && used <= limit && limit > 0 && remaining >= 0 && remaining <= limit &&
        used.toLong() + remaining.toLong() == limit.toLong()
      ) {
        OpenRouterFreeRequestQuota(
          usedToday = used,
          dailyLimit = limit,
          remainingToday = remaining,
          // OpenRouter documents 20 RPM for free variants; this is a documented platform limit,
          // not an account-specific value returned by /key.
          requestsPerMinuteLimit = OPENROUTER_FREE_REQUESTS_PER_MINUTE,
        )
      } else null
    }
    val keyLimit = data.decimal("limit")
    val keyRemaining = data.decimal("limit_remaining")
    val effectiveBudget = data["effective_budget"] as? JsonObject
    val effectiveRemaining = effectiveBudget?.decimal("remaining_usd")
    val budgets = (data["budgets"] as? JsonArray)?.mapNotNull { element ->
      val budget = element as? JsonObject ?: return@mapNotNull null
      val scope = budget.string("scope") ?: return@mapNotNull null
      CloudSpendBudgetEvidence(
        scope = scope,
        limitUsd = budget.decimal("limit_usd"),
        spendUsd = budget.decimal("spend_usd"),
        remainingUsd = budget.decimal("remaining_usd"),
        resetInterval = budget.string("reset_interval"),
        resetsAt = budget.string("resets_at"),
      )
    }.orEmpty()
    val now = System.currentTimeMillis()
    val exhausted = (keyRemaining != null && keyRemaining <= 0.0) ||
      (effectiveRemaining != null && effectiveRemaining <= 0.0)
    val isFreeTier = (data["is_free_tier"] as? JsonPrimitive)?.booleanOrNull
    val entitlement = CloudAccountEntitlementSnapshot(
      provider = CloudProvider.OPENROUTER,
      verificationStatus = CloudAccountVerificationStatus.VERIFIED,
      // /key does not establish paid-model entitlement or account-wide credit balance.
      paidTierAccess = CloudPaidTierAccess.UNKNOWN,
      paidUsageReadiness = if (exhausted) CloudPaidUsageReadiness.BLOCKED else CloudPaidUsageReadiness.UNKNOWN,
      creditPurchaseHistory = when (isFreeTier) {
        true -> CloudCreditPurchaseHistory.NO_PURCHASED_CREDITS
        false -> CloudCreditPurchaseHistory.HAS_PURCHASED_CREDITS
        null -> CloudCreditPurchaseHistory.UNKNOWN
      },
      accountLabel = data.string("label"),
      keySpendLimitUsd = keyLimit,
      keySpendRemainingUsd = keyRemaining,
      effectiveBudgetRemainingUsd = effectiveRemaining,
      effectiveBudgetScope = effectiveBudget?.string("scope"),
      applicableBudgets = budgets,
      freeModelRequestsRemainingToday = quota?.remainingToday,
      freeModelDailyRequestLimit = quota?.dailyLimit,
      freeModelQuotaObservedAtEpochMillis = now.takeIf { quota != null },
      evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
      checkedAtEpochMillis = now,
      explanation = when {
        exhausted -> "The API key's spend limit or effective budget is exhausted. Paid usage is blocked by the reported limit."
        isFreeTier == true -> "The key is authenticated and reports no all-time credit purchases. This does not prove paid-model access; free-model quota is reported separately."
        isFreeTier == false -> "The key is authenticated and reports prior credit purchases. This does not prove current account balance or paid-model access."
        else -> "The key is authenticated. OpenRouter did not provide enough evidence to determine paid-model access or current account-wide credit balance."
      },
    )
    return OpenRouterUsageSnapshot(
      freeModelQuota = quota,
      usageUsdToday = data.decimal("usage_daily"),
      // This legacy field represents key-scoped limit remaining, never total account credits.
      remainingCreditUsd = keyRemaining,
      accountEntitlement = entitlement,
      fetchedAtEpochMillis = now,
    )
  }
}

private const val OPENROUTER_FREE_REQUESTS_PER_MINUTE = 20

private fun JsonObject.int(name: String): Int? = (this[name] as? JsonPrimitive)?.intOrNull
private fun JsonObject.decimal(name: String): Double? =
  (this[name] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0.0 }
private fun JsonObject.string(name: String): String? =
  (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

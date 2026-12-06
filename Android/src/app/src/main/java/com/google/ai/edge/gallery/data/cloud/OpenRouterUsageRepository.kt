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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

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
        CloudProvider.OPENROUTER,
        response.status.value,
        "OpenRouter usage request failed (HTTP ${response.status.value}).",
      )
    }
    val root = Json.parseToJsonElement(response.bodyAsText()) as JsonObject
    val data = root["data"] as? JsonObject
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, null, "OpenRouter usage response did not include data.")
    val quota = data["free_model_daily_requests"] as? JsonObject
    return OpenRouterUsageSnapshot(
      freeModelQuota = quota?.let {
        OpenRouterFreeRequestQuota(
          usedToday = it.int("used") ?: 0,
          dailyLimit = it.int("limit") ?: 0,
          remainingToday = it.int("remaining") ?: 0,
        )
      },
      usageUsdToday = data.decimal("usage_daily"),
      remainingCreditUsd = data.decimal("limit_remaining"),
      fetchedAtEpochMillis = System.currentTimeMillis(),
    )
  }
}

private fun JsonObject.int(name: String): Int? =
  (this[name] as? JsonPrimitive)?.content?.toIntOrNull()

private fun JsonObject.decimal(name: String): Double? =
  (this[name] as? JsonPrimitive)?.content?.toDoubleOrNull()

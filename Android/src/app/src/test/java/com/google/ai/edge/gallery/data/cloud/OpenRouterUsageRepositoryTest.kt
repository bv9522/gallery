/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRouterUsageRepositoryTest {
  @Test
  fun authenticatedKeyQuotaIsExposedAsAccountEvidence() = runBlocking {
    val client = HttpClient(MockEngine {
      assertEquals("/api/v1/key", it.url.encodedPath)
      assertEquals("Bearer test-key", it.headers[HttpHeaders.Authorization])
      respond(
        """{"data":{"free_model_daily_requests":{"used":12,"limit":50,"remaining":38},"is_free_tier":true,"limit":10,"limit_remaining":8.5}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType, "application/json"),
      )
    })
    try {
      val usage = OpenRouterUsageRepository(client, TestCredentialStore()).refresh()
      val quota = usage.freeModelQuota
      assertNotNull(quota)
      assertEquals(12, quota!!.usedToday)
      assertEquals(50, quota.dailyLimit)
      assertEquals(38, quota.remainingToday)
      assertEquals(20, quota.requestsPerMinuteLimit)
      assertEquals(38, usage.accountEntitlement?.freeModelRequestsRemainingToday)
      assertEquals(50, usage.accountEntitlement?.freeModelDailyRequestLimit)
      assertNotNull(usage.accountEntitlement?.freeModelQuotaObservedAtEpochMillis)
    } finally {
      client.close()
    }
  }

  @Test
  fun malformedOrInconsistentQuotaIsNotPresentedAsAuthoritative() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"data":{"free_model_daily_requests":{"used":5,"limit":50,"remaining":55}}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType, "application/json"),
      )
    })
    try {
      val usage = OpenRouterUsageRepository(client, TestCredentialStore()).refresh()
      assertNull(usage.freeModelQuota)
      assertNull(usage.accountEntitlement?.freeModelRequestsRemainingToday)
      assertNull(usage.accountEntitlement?.freeModelDailyRequestLimit)
    } finally {
      client.close()
    }
  }

  private class TestCredentialStore : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? =
      if (provider == CloudProvider.OPENROUTER) "test-key" else null
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
    override fun isPaidUsageEnabled(provider: CloudProvider): Boolean = false
  }
}

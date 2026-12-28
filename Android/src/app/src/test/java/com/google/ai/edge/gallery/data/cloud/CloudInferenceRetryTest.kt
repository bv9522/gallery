/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.data.cloud

import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CloudInferenceRetryTest {
  private val request = CloudInferenceRequest(
    model = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-test",
      displayName = "Gemini test",
      pricing = CloudModelPricing(PricingClass.FREE),
    ),
    messages = listOf(CloudChatMessage(CloudMessageRole.USER, "Hello")),
    consentGranted = true,
  )

  @Test
  fun retryAfterSupportsDeltaSecondsAndHttpDates() {
    val now = Instant.parse("2026-12-27T00:00:00Z")
    val retryAt = now.plusSeconds(45)
    val httpDate = DateTimeFormatter.RFC_1123_DATE_TIME.format(retryAt.atZone(ZoneOffset.UTC))
    assertEquals(30L, parseCloudRetryAfterSeconds("30", now.toEpochMilli()))
    assertEquals(0L, parseCloudRetryAfterSeconds("-5", now.toEpochMilli()))
    assertEquals(45L, parseCloudRetryAfterSeconds(httpDate, now.toEpochMilli()))
    assertEquals(0L, parseCloudRetryAfterSeconds(
      DateTimeFormatter.RFC_1123_DATE_TIME.format(now.minusSeconds(5).atZone(ZoneOffset.UTC)),
      now.toEpochMilli(),
    ))
    assertEquals(null, parseCloudRetryAfterSeconds("not-a-date", now.toEpochMilli()))
  }

  @Test
  fun streamRetriesServerFailureBeforeAnyEvent() = runBlocking {
    var attempts = 0
    val source = fakeSource(
      stream = {
        attempts++
        if (attempts == 1) throw CloudProviderException(
          CloudProvider.GEMINI_DEVELOPER, 503, "Temporary provider failure."
        )
        emit(CloudStreamEvent.Completed(CloudInferenceResult("Hello.")))
      },
    )

    val events = source.streamWithBoundedRetry(request, maxAttempts = 2).toList()

    assertEquals(2, attempts)
    assertEquals(2, events.size)
    assertEquals(1, (events.first() as CloudStreamEvent.Retried).retryCount)
    val completed = (events.last() as CloudStreamEvent.Completed).result
    assertEquals("Hello.", completed.text)
    assertEquals(1, completed.retryCount)
  }

  @Test
  fun streamRetriesTransientRateLimitBeforeAnyEvent() = runBlocking {
    var attempts = 0
    val source = fakeSource(
      stream = {
        attempts++
        if (attempts == 1) {
          throw CloudProviderException(CloudProvider.OPENROUTER, 429, "Rate limit exceeded.")
        }
        emit(CloudStreamEvent.Completed(CloudInferenceResult("Recovered after rate limit.")))
      },
    )

    val events = source.streamWithBoundedRetry(request, maxAttempts = 2).toList()

    assertEquals(2, attempts)
    assertEquals(1, (events.first() as CloudStreamEvent.Retried).retryCount)
    assertEquals("Recovered after rate limit.", (events.last() as CloudStreamEvent.Completed).result.text)
  }

  @Test
  fun streamHonorsProviderDoNotRetryRateLimitSignal() = runBlocking {
    var attempts = 0
    val source = fakeSource(
      stream = {
        attempts++
        throw CloudProviderException(
          provider = CloudProvider.OPENROUTER,
          statusCode = 429,
          message = "Request exceeds the provider token capacity.",
          errorKindOverride = CloudProviderErrorKind.RATE_LIMIT,
          rateLimit = CloudRateLimitMetadata(shouldRetry = false),
        )
      },
    )
    assertThrows(CloudProviderException::class.java) {
      runBlocking { source.streamWithBoundedRetry(request, maxAttempts = 3).toList() }
    }
    assertEquals(1, attempts)

    var longWindowAttempts = 0
    val longWindowSource = fakeSource(
      stream = {
        longWindowAttempts++
        throw CloudProviderException(
          provider = CloudProvider.OPENROUTER,
          statusCode = 429,
          message = "Rate limit reset is beyond the automatic retry window.",
          retryAfterSeconds = 120L,
        )
      },
    )
    assertThrows(CloudProviderException::class.java) {
      runBlocking { longWindowSource.streamWithBoundedRetry(request, maxAttempts = 3).toList() }
    }
    assertEquals(1, longWindowAttempts)
  }

  @Test
  fun streamDoesNotRetryPermissionOrExhaustedQuotaFailures() = runBlocking {
    listOf(
      CloudProviderException(CloudProvider.OPENROUTER, 403, "Model access is forbidden."),
      CloudProviderException(
        CloudProvider.OPENROUTER,
        429,
        "Daily free-model quota exhausted.",
        errorKindOverride = CloudProviderErrorKind.QUOTA_EXHAUSTED,
      ),
    ).forEach { failure ->
      var attempts = 0
      val source = fakeSource(
        stream = {
          attempts++
          throw failure
        },
      )

      assertThrows(CloudProviderException::class.java) {
        runBlocking { source.streamWithBoundedRetry(request, maxAttempts = 3).toList() }
      }
      assertEquals(1, attempts)
    }
  }

  @Test
  fun streamDoesNotRetryAfterVisibleTextWasEmitted() = runBlocking {
    var attempts = 0
    val source = fakeSource(
      stream = {
        attempts++
        emit(CloudStreamEvent.TextDelta("Partial answer"))
        throw IOException("Connection lost after first token.")
      },
    )

    assertThrows(IOException::class.java) {
      runBlocking { source.streamWithBoundedRetry(request, maxAttempts = 3).toList() }
    }
    assertEquals(1, attempts)
  }

  @Test
  fun streamDoesNotRetryAuthenticationFailure() = runBlocking {
    var attempts = 0
    val source = fakeSource(
      stream = {
        attempts++
        throw CloudProviderException(
          CloudProvider.GEMINI_DEVELOPER, 401, "Invalid test credential."
        )
      },
    )

    assertThrows(CloudProviderException::class.java) {
      runBlocking { source.streamWithBoundedRetry(request, maxAttempts = 3).toList() }
    }
    assertEquals(1, attempts)
  }

  @Test
  fun generateRetriesServerFailureBeforeReturningAResult() = runBlocking {
    var attempts = 0
    val source = fakeSource(
      generate = {
        attempts++
        if (attempts == 1) {
          throw CloudProviderException(
            CloudProvider.GEMINI_DEVELOPER, 503, "Temporary provider failure."
          )
        }
        CloudInferenceResult("Recovered.")
      },
    )

    val result = source.generateWithBoundedRetry(request, maxAttempts = 2)

    assertEquals(2, attempts)
    assertEquals("Recovered.", result.text)
    assertEquals(1, result.retryCount)
  }

  @Test
  fun cancellationIsNeverRetried() = runBlocking {
    var attempts = 0
    val source = fakeSource(
      stream = {
        attempts++
        throw CancellationException("Test cancellation.")
      },
    )

    assertThrows(CancellationException::class.java) {
      runBlocking { source.streamWithBoundedRetry(request, maxAttempts = 3).toList() }
    }
    assertEquals(1, attempts)
  }

  private fun fakeSource(
    generate: suspend () -> CloudInferenceResult = { CloudInferenceResult("unused") },
    stream: suspend kotlinx.coroutines.flow.FlowCollector<CloudStreamEvent>.() -> Unit = {},
  ): CloudInferenceSource = object : CloudInferenceSource {
    override suspend fun generate(request: CloudInferenceRequest): CloudInferenceResult = generate()

    override fun stream(request: CloudInferenceRequest): Flow<CloudStreamEvent> = flow {
      stream()
    }
  }
}

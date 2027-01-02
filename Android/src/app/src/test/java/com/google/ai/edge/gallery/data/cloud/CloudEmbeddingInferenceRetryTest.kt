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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CloudEmbeddingInferenceRetryTest {
  private val request = CloudEmbeddingRequest(
    model = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-embedding-2",
      displayName = "Retry test model",
    ),
    parts = listOf(CloudEmbeddingInputPart.Text("retry test")),
  )

  @Test
  fun transientServerFailureRetriesBeforeReturningVector() = runBlocking {
    var attempts = 0
    val source = object : CloudEmbeddingInferenceSource {
      override suspend fun embed(request: CloudEmbeddingRequest): CloudEmbeddingResult {
        attempts++
        if (attempts == 1) {
          throw CloudProviderException(
            provider = CloudProvider.GEMINI_DEVELOPER,
            statusCode = 503,
            message = "temporary",
            retryAfterSeconds = 0,
          )
        }
        return CloudEmbeddingResult(
          listOf(CloudEmbeddingArtifact(listOf(0.1, 0.2), "gemini-embedding-2")),
        )
      }
    }

    val result = source.embedWithBoundedRetry(request)

    assertEquals(2, attempts)
    assertEquals(listOf(0.1, 0.2), result.embeddings.single().values)
  }

  @Test
  fun authenticationFailureIsNotRetried() = runBlocking {
    var attempts = 0
    val source = object : CloudEmbeddingInferenceSource {
      override suspend fun embed(request: CloudEmbeddingRequest): CloudEmbeddingResult {
        attempts++
        throw CloudProviderException(CloudProvider.GEMINI_DEVELOPER, 401, "unauthorized")
      }
    }

    assertThrows(CloudProviderException::class.java) {
      runBlocking { source.embedWithBoundedRetry(request) }
    }
    assertEquals(1, attempts)
  }

  @Test
  fun cancellationIsNeverRetried() = runBlocking {
    var attempts = 0
    val source = object : CloudEmbeddingInferenceSource {
      override suspend fun embed(request: CloudEmbeddingRequest): CloudEmbeddingResult {
        attempts++
        throw CancellationException("cancel")
      }
    }

    assertThrows(CancellationException::class.java) {
      runBlocking { source.embedWithBoundedRetry(request) }
    }
    assertEquals(1, attempts)
  }
}

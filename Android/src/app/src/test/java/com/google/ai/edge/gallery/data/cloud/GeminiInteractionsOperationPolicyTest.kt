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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GeminiInteractionsOperationPolicyTest {
  private fun videoRequest(
    modelId: String = GeminiInteractionsOperationPolicy.VIDEO_GENERATION_MODEL_ID,
    responseFormat: String = """{"type":"video","delivery":"inline","duration":"8s","resolution":"720p","aspect_ratio":"16:9"}""",
  ) = CloudJobSubmission(
    provider = CloudProvider.GEMINI_DEVELOPER,
    operation = CloudOperation.VIDEO_GENERATION,
    modelId = modelId,
    requestJson = """{"input":"A short cinematic landscape","response_format":$responseFormat}""",
    consentGranted = true,
    paidOrUnknownCostAcknowledged = true,
  )

  @Test
  fun videoGenerationRequiresExactOmniModelAndVideoResponseFormat() {
    val request = videoRequest()
    val input = Json.parseToJsonElement(request.requestJson) as JsonObject
    GeminiInteractionsOperationPolicy.validate(request, input)
    assertEquals(GeminiInteractionsOperationPolicy.VIDEO_GENERATION_MODEL_ID, request.modelId)

    val wrongModel = videoRequest(modelId = "gemini-omni-1.1-flash-preview")
    assertThrows(IllegalArgumentException::class.java) {
      GeminiInteractionsOperationPolicy.validate(
        wrongModel,
        Json.parseToJsonElement(wrongModel.requestJson) as JsonObject,
      )
    }

    val wrongFormat = videoRequest(responseFormat = """{"type":"image","delivery":"inline"}""")
    assertThrows(IllegalArgumentException::class.java) {
      GeminiInteractionsOperationPolicy.validate(
        wrongFormat,
        Json.parseToJsonElement(wrongFormat.requestJson) as JsonObject,
      )
    }

    val uriDelivery = videoRequest(
      responseFormat = """{"type":"video","delivery":"uri","gcs_uri":"gs://bucket/out.mp4"}""",
    )
    assertThrows(IllegalArgumentException::class.java) {
      GeminiInteractionsOperationPolicy.validate(
        uriDelivery,
        Json.parseToJsonElement(uriDelivery.requestJson) as JsonObject,
      )
    }

    val wrongTask = videoRequest().copy(
      requestJson = """{"input":"A short cinematic landscape","generation_config":{"video_config":{"task":"edit"}},"response_format":{"type":"video","delivery":"inline"}}""",
    )
    assertThrows(IllegalArgumentException::class.java) {
      GeminiInteractionsOperationPolicy.validate(
        wrongTask,
        Json.parseToJsonElement(wrongTask.requestJson) as JsonObject,
      )
    }

    val imageInput = videoRequest().copy(
      requestJson = """{"input":[{"type":"image","mime_type":"image/png","data":"AQID"}],"response_format":{"type":"video","delivery":"inline"}}""",
    )
    assertThrows(IllegalArgumentException::class.java) {
      GeminiInteractionsOperationPolicy.validate(
        imageInput,
        Json.parseToJsonElement(imageInput.requestJson) as JsonObject,
      )
    }

    val invalidDuration = videoRequest(
      responseFormat = """{"type":"video","delivery":"inline","duration":"30s"}""",
    )
    assertThrows(IllegalArgumentException::class.java) {
      GeminiInteractionsOperationPolicy.validate(
        invalidDuration,
        Json.parseToJsonElement(invalidDuration.requestJson) as JsonObject,
      )
    }
  }

  @Test
  fun backgroundTextJobsRequireExactDocumentedModelAndSupportedOperation() {
    val valid = CloudJobSubmission(
      provider = CloudProvider.GEMINI_DEVELOPER,
      operation = CloudOperation.TEXT_GENERATION,
      modelId = GeminiInteractionsOperationPolicy.BACKGROUND_TEXT_MODEL_ID,
      requestJson = """{"input":"Summarize this report"}""",
      consentGranted = true,
      paidOrUnknownCostAcknowledged = true,
    )
    GeminiInteractionsOperationPolicy.validate(
      valid,
      Json.parseToJsonElement(valid.requestJson) as JsonObject,
    )

    val wrongModel = valid.copy(modelId = "gemini-3.7-flash")
    assertThrows(IllegalArgumentException::class.java) {
      GeminiInteractionsOperationPolicy.validate(
        wrongModel,
        Json.parseToJsonElement(wrongModel.requestJson) as JsonObject,
      )
    }

    val unsupportedOperation = valid.copy(operation = CloudOperation.EMBEDDINGS)
    assertThrows(IllegalArgumentException::class.java) {
      GeminiInteractionsOperationPolicy.validate(
        unsupportedOperation,
        Json.parseToJsonElement(unsupportedOperation.requestJson) as JsonObject,
      )
    }
  }
}

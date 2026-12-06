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

import io.ktor.utils.io.ByteChannel
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiToolResponseSerializationTest {
  @Test
  fun preservesJsonObjectToolResults() {
    val payload = geminiToolResponsePayload("""{"ready":true}""")
    assertEquals("true", payload["ready"].toString())
  }

  @Test
  fun wrapsPlainTextToolResultsInsteadOfFailingJsonParsing() {
    val payload = geminiToolResponsePayload("permission denied")
    assertEquals(JsonPrimitive("permission denied"), payload["result"])
  }

  @Test
  fun preservesFunctionNameAndCallIdInResponseEnvelope() {
    val payload = geminiFunctionResponsePayload(
      name = "read_battery",
      callId = "cloud-4-0-call",
      content = "battery is 80 percent",
    )
    assertEquals(JsonPrimitive("read_battery"), payload["name"])
    assertEquals(JsonPrimitive("cloud-4-0-call"), payload["id"])
    assertEquals(JsonPrimitive("battery is 80 percent"), payload["response"]?.let {
      (it as kotlinx.serialization.json.JsonObject)["result"]
    })
  }

  @Test
  fun wrapsEmptyToolOutputAsAValidResponseObject() {
    val payload = geminiToolResponsePayload("")
    assertEquals(JsonPrimitive(""), payload["result"])
  }

  @Test
  fun sseLineReaderFailsAfterTheConfiguredIdleDeadline() = runBlocking {
    val channel = ByteChannel(autoFlush = true)
    try {
      readCloudSseLine(channel, idleTimeoutMillis = 10)
      throw AssertionError("Expected an idle stream to time out.")
    } catch (expected: IOException) {
      assertTrue(expected.message.orEmpty().contains("idle"))
    } finally {
      channel.cancel()
    }
  }

  @Test
  fun wrapsJsonArraysAndScalarsInTheRequiredResponseObject() {
    val arrayPayload = geminiToolResponsePayload("""[1,2,3]""")
    val scalarPayload = geminiToolResponsePayload("42")
    assertTrue(arrayPayload["result"].toString().startsWith("["))
    assertEquals("42", scalarPayload["result"].toString())
  }
}

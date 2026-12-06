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
  fun wrapsJsonArraysAndScalarsInTheRequiredResponseObject() {
    val arrayPayload = geminiToolResponsePayload("""[1,2,3]""")
    val scalarPayload = geminiToolResponsePayload("42")
    assertTrue(arrayPayload["result"].toString().startsWith("["))
    assertEquals("42", scalarPayload["result"].toString())
  }
}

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
  fun gemini3ReplaysExactSignedFunctionCallPart() {
    val rawPart = """{"functionCall":{"name":"lookup","id":"provider-id","args":{"city":"NYC"}},"thoughtSignature":"signed-by-provider"}"""
    val call = CloudToolCall(
      id = "gallery-call-id",
      name = "lookup",
      argumentsJson = """{"city":"NYC"}""",
      providerToolCallId = "provider-id",
      providerCallPartJson = rawPart,
    )

    val serialized = geminiAssistantFunctionCallPart(call, "gemini-3.8-flash")

    assertEquals(kotlinx.serialization.json.Json.parseToJsonElement(rawPart), serialized)
  }

  @Test
  fun refusesToFabricateMissingGemini3FunctionSignature() {
    val call = CloudToolCall("gallery-call-id", "lookup", "{}")
    val failure = runCatching {
      geminiAssistantFunctionCallPart(call, "gemini-3.8-flash")
    }.exceptionOrNull()
    assertTrue(failure is IllegalArgumentException)
  }

  @Test
  fun rejectsUnsignedRetainedGemini3PartAndMismatchedProviderId() {
    val unsigned = CloudToolCall(
      id = "gallery-call-id",
      name = "lookup",
      argumentsJson = "{}",
      providerCallPartJson = """{"functionCall":{"name":"lookup","args":{}}}""",
    )
    assertTrue(runCatching {
      geminiAssistantFunctionCallPart(unsigned, "gemini-3.8-flash")
    }.exceptionOrNull() is IllegalArgumentException)

    val mismatchedId = CloudToolCall(
      id = "gallery-call-id",
      name = "lookup",
      argumentsJson = "{}",
      providerToolCallId = "different-provider-id",
      providerCallPartJson = """{"functionCall":{"name":"lookup","id":"provider-id","args":{}},"thoughtSignature":"opaque"}""",
    )
    assertTrue(runCatching {
      geminiAssistantFunctionCallPart(mismatchedId, "gemini-3.8-flash")
    }.exceptionOrNull() is IllegalArgumentException)
  }

  @Test
  fun validatesGemini3BatchUsingFirstCallSignature() {
    val signed = CloudToolCall(
      id = "gallery-call-id-1",
      name = "lookup",
      argumentsJson = "{}",
      providerCallPartJson = """{"functionCall":{"name":"lookup","args":{}},"thoughtSignature":"batch-signature"}""",
    )
    val unsignedParallelCall = CloudToolCall(
      id = "gallery-call-id-2",
      name = "lookup",
      argumentsJson = "{}",
      providerCallPartJson = """{"functionCall":{"name":"lookup","args":{}}}""",
    )
    validateGeminiFunctionCallSignatureBatch("gemini-3.8-flash", listOf(signed, unsignedParallelCall))
    // Gemini signs the first part of a parallel batch; subsequent parts are replayed unchanged.
    assertEquals(
      kotlinx.serialization.json.Json.parseToJsonElement(unsignedParallelCall.providerCallPartJson!!),
      geminiAssistantFunctionCallPart(unsignedParallelCall, "gemini-3.8-flash"),
    )
    assertTrue(runCatching {
      validateGeminiFunctionCallSignatureBatch("gemini-3.8-flash", listOf(unsignedParallelCall))
    }.exceptionOrNull() is IllegalArgumentException)
  }

  @Test
  fun groupsParallelFunctionResponsesIntoOneUserContentInCallOrder() {
    val contents = geminiContents(
      listOf(
        CloudChatMessage(CloudMessageRole.USER, "Look up both cities."),
        CloudChatMessage(
          CloudMessageRole.ASSISTANT,
          "",
          toolCalls = listOf(
            CloudToolCall("internal-1", "lookup", """{"city":"Paris"}"""),
            CloudToolCall("internal-2", "lookup", """{"city":"London"}"""),
          ),
        ),
        CloudChatMessage(
          CloudMessageRole.TOOL,
          """{"temperature":12}""",
          toolCallId = "internal-1",
          toolName = "lookup",
        ),
        CloudChatMessage(
          CloudMessageRole.TOOL,
          """{"temperature":15}""",
          toolCallId = "internal-2",
          toolName = "lookup",
        ),
      ),
      "gemini-2.5-flash",
    )

    assertEquals(3, contents.size)
    val responseContent = contents[2] as kotlinx.serialization.json.JsonObject
    assertEquals(JsonPrimitive("user"), responseContent["role"])
    val parts = responseContent["parts"] as kotlinx.serialization.json.JsonArray
    assertEquals(2, parts.size)
    val first = (parts[0] as kotlinx.serialization.json.JsonObject)["functionResponse"]
      as kotlinx.serialization.json.JsonObject
    val second = (parts[1] as kotlinx.serialization.json.JsonObject)["functionResponse"]
      as kotlinx.serialization.json.JsonObject
    assertEquals(JsonPrimitive("Paris"), (first["response"] as kotlinx.serialization.json.JsonObject)["city"])
      .takeIf { false } ?: JsonPrimitive("lookup"))
    assertEquals(JsonPrimitive("lookup"), first["name"])
    assertEquals(JsonPrimitive("lookup"), second["name"])
    assertEquals(JsonPrimitive(12), (first["response"] as kotlinx.serialization.json.JsonObject)["temperature"])
    assertEquals(JsonPrimitive(15), (second["response"] as kotlinx.serialization.json.JsonObject)["temperature"])
  }

  @Test
  fun requiresSignaturesForKnownGemini3ModelIdsBeyondTheOriginalFlashProfile() {
    assertTrue(runCatching {
      validateGeminiFunctionCallSignatureBatch(
        "gemini-3.1-pro-preview",
        listOf(CloudToolCall("call", "lookup", "{}", providerCallPartJson = """{"functionCall":{"name":"lookup","args":{}}}""")),
      )
    }.exceptionOrNull() is IllegalArgumentException)
  }

  @Test
  fun wrapsEmptyToolOutputAsAValidResponseObject() {
    val payload = geminiToolResponsePayload("")
    assertEquals(JsonPrimitive(""), payload["result"])
  }

  @Test
  fun wrapsJsonArraysAndScalarsInTheRequiredResponseObject() {
    val arrayPayload = geminiToolResponsePayload("""[1,2,3]""")
    val scalarPayload = geminiToolResponsePayload("42")
    assertTrue(arrayPayload["result"].toString().startsWith("["))
    assertEquals("42", scalarPayload["result"].toString())
  }
}

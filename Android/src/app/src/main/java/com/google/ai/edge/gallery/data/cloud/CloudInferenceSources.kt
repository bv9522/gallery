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
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readUTF8Line
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GeminiDeveloperInferenceSource @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) : CloudInferenceSource {
  override fun stream(request: CloudInferenceRequest): Flow<CloudStreamEvent> = flow {
    require(request.model.provider == CloudProvider.GEMINI_DEVELOPER)
    requirePricingAcknowledgement(request)
    val apiKey = credentials.getApiKey(CloudProvider.GEMINI_DEVELOPER)
      ?: throw CloudProviderException(CloudProvider.GEMINI_DEVELOPER, null, "Gemini API key is not configured.")
    val body = buildJsonObject {
      putJsonArray("contents") {
        request.messages.filter { it.role != CloudMessageRole.SYSTEM }.forEach { message ->
          add(buildJsonObject {
            put("role", if (message.role == CloudMessageRole.ASSISTANT) "model" else "user")
            putJsonArray("parts") {
              if (message.role == CloudMessageRole.TOOL) {
                add(buildJsonObject {
                  put(
                    "functionResponse",
                    geminiFunctionResponsePayload(
                      name = message.toolName ?: message.toolCallId ?: "tool",
                      callId = message.toolCallId,
                      content = message.content,
                    ),
                  )
                })
              } else {
                if (message.content.isNotEmpty()) add(buildJsonObject { put("text", message.content) })
                message.attachments.forEach { attachment ->
                  add(buildJsonObject {
                    putJsonObject("inlineData") {
                      put("mimeType", attachment.mimeType)
                      put("data", java.util.Base64.getEncoder().encodeToString(attachment.bytes))
                    }
                  })
                }
                if (message.role == CloudMessageRole.ASSISTANT) message.toolCalls.forEach { call ->
                  add(buildJsonObject {
                    putJsonObject("functionCall") {
                      put("name", call.name)
                      put("id", call.id)
                      put("args", Json.parseToJsonElement(call.argumentsJson))
                    }
                  })
                }
              }
            }
          })
        }
      }
      request.messages.firstOrNull { it.role == CloudMessageRole.SYSTEM }?.let { system ->
        putJsonObject("systemInstruction") {
          putJsonArray("parts") { add(buildJsonObject { put("text", system.content) }) }
        }
      }
      if (request.maxOutputTokens != null || request.temperature != null) putJsonObject("generationConfig") {
        request.maxOutputTokens?.let { put("maxOutputTokens", it) }
        request.temperature?.let { put("temperature", it) }
      }
      if (request.tools.isNotEmpty()) putJsonArray("tools") {
        add(buildJsonObject {
          putJsonArray("functionDeclarations") {
            request.tools.forEach { tool ->
              add(buildJsonObject {
                put("name", tool.name); put("description", tool.description)
                put("parameters", Json.parseToJsonElement(tool.jsonSchema))
              })
            }
          }
        })
      }
    }
    val response = httpClient.post(
      "https://generativelanguage.googleapis.com/v1beta/models/${request.model.id}:streamGenerateContent?alt=sse"
    ) {
      contentType(ContentType.Application.Json)
      setBody(body.toString())
      header("x-goog-api-key", apiKey)
      header(HttpHeaders.Accept, "text/event-stream")
    }
    if (!response.status.isSuccess()) {

      throw CloudProviderException(
        provider = CloudProvider.GEMINI_DEVELOPER,
        statusCode = response.status.value,
        message = geminiInferenceHttpError(response.status.value),
        retryAfterSeconds = response.headers["Retry-After"]?.toLongOrNull(),
        providerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"],
      )
    }
    data class PartialGeminiCall(
      var name: String = "",
      var arguments: JsonObject = JsonObject(emptyMap()),
    )
    val text = StringBuilder()
    val toolCalls = linkedMapOf<Int, PartialGeminiCall>()
    var usage = CloudTokenUsage()
    var finishReason = CloudFinishReason.UNKNOWN
    var sawCandidate = false
    var blockedReason: String? = null
    val data = StringBuilder()
    suspend fun dispatchEvent() {
      if (data.isEmpty()) return
      val payload = data.toString().trim()
      data.clear()
      if (payload == "[DONE]") return
      val root = Json.parseToJsonElement(payload) as? JsonObject ?: return
      blockedReason =
        (root["promptFeedback"] as? JsonObject)?.string("blockReason") ?: blockedReason
      val candidate = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
      if (candidate != null) sawCandidate = true
      val parts = (candidate?.get("content") as? JsonObject)?.get("parts") as? JsonArray
      parts.orEmpty().forEachIndexed { index, part ->
        val item = part as? JsonObject ?: return@forEachIndexed
        item.string("text")?.takeIf { it.isNotEmpty() }?.let { delta ->
          text.append(delta)
          emit(CloudStreamEvent.TextDelta(delta))
        }
        (item["functionCall"] as? JsonObject)?.let { fn ->
          val name = fn.string("name") ?: return@let
          val partial = toolCalls.getOrPut(index) { PartialGeminiCall() }
          partial.name = name
          val argumentFragment = fn["args"] as? JsonObject ?: JsonObject(emptyMap())
          partial.arguments = mergeCloudJsonObjects(partial.arguments, argumentFragment)
        }
      }
      val metadata = root["usageMetadata"] as? JsonObject
      if (metadata != null) usage = CloudTokenUsage(
        metadata.long("promptTokenCount"), metadata.long("candidatesTokenCount"),
        metadata.long("totalTokenCount"),
      )
      finishReason = when (candidate?.string("finishReason")) {
        "STOP" -> if (toolCalls.isNotEmpty()) CloudFinishReason.TOOL_CALLS else CloudFinishReason.STOP
        "MAX_TOKENS" -> CloudFinishReason.LENGTH
        "SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY", "MODEL_ARMOR" ->
          CloudFinishReason.CONTENT_FILTER
        else -> finishReason
      }
    }
    val channel = response.bodyAsChannel()
    while (true) {
      val line = readCloudSseLine(channel) ?: break
      if (line.isEmpty()) dispatchEvent()
      else if (line.startsWith("data:")) {
        if (data.isNotEmpty()) data.append('\n')
        data.append(line.removePrefix("data:").trimStart())
      }
    }
    dispatchEvent()
    if (blockedReason != null) {
      throw CloudProviderException(
        provider = CloudProvider.GEMINI_DEVELOPER,
        statusCode = null,
        message = "Gemini safety/content block: $blockedReason",
        providerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"],
      )
    }
    if (!sawCandidate || finishReason == CloudFinishReason.UNKNOWN) {
      throw CloudProviderException(
        provider = CloudProvider.GEMINI_DEVELOPER,
        statusCode = null,
        message = "Gemini streaming ended before a terminal candidate was received.",
        providerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"],
      )
    }
    val completeCalls = toolCalls.map { (index, partial) ->
      require(partial.name.isNotBlank()) {
        "Gemini streamed function call at part $index has no function name."
      }
      CloudToolCall(
        id = "gemini-$index-${partial.name}",
        name = partial.name,
        argumentsJson = partial.arguments.toString(),
      )
    }
    completeCalls.forEach { emit(CloudStreamEvent.ToolCallDelta(it)) }
    emit(CloudStreamEvent.Completed(
      CloudInferenceResult(text.toString(), completeCalls, usage, finishReason,
        response.headers["x-request-id"] ?: response.headers["request-id"])
    ))
  }.normalizeCloudStreamTransportErrors(CloudProvider.GEMINI_DEVELOPER)

  override suspend fun generate(request: CloudInferenceRequest): CloudInferenceResult {
    require(request.model.provider == CloudProvider.GEMINI_DEVELOPER)
    require(!request.stream) { "Gemini streaming is not implemented in this adapter yet." }
    requirePricingAcknowledgement(request)
    val apiKey = credentials.getApiKey(CloudProvider.GEMINI_DEVELOPER)
      ?: throw CloudProviderException(CloudProvider.GEMINI_DEVELOPER, null, "Gemini API key is not configured.")
    val body = buildJsonObject {
      putJsonArray("contents") {
        request.messages.filter { it.role != CloudMessageRole.SYSTEM }.forEach { message ->
          add(buildJsonObject {
            put("role", if (message.role == CloudMessageRole.ASSISTANT) "model" else "user")
            putJsonArray("parts") {
              if (message.role == CloudMessageRole.TOOL) {
                add(buildJsonObject {
                  put(
                    "functionResponse",
                    geminiFunctionResponsePayload(
                      name = message.toolName ?: message.toolCallId ?: "tool",
                      callId = message.toolCallId,
                      content = message.content,
                    ),
                  )
                })
              } else {
                if (message.content.isNotEmpty()) {
                  add(buildJsonObject { put("text", message.content) })
                }
                message.attachments.forEach { attachment ->
                  add(buildJsonObject {
                    putJsonObject("inlineData") {
                      put("mimeType", attachment.mimeType)
                      put("data", java.util.Base64.getEncoder().encodeToString(attachment.bytes))
                    }
                  })
                }
                if (message.role == CloudMessageRole.ASSISTANT) {
                  message.toolCalls.forEach { call ->
                    add(buildJsonObject {
                      putJsonObject("functionCall") {
                        put("name", call.name)
                        put("id", call.id)
                        put("args", Json.parseToJsonElement(call.argumentsJson))
                      }
                    })
                  }
                }
              }
            }
          })
        }
      }
      request.messages.firstOrNull { it.role == CloudMessageRole.SYSTEM }?.let { system ->
        putJsonObject("systemInstruction") {
          putJsonArray("parts") { add(buildJsonObject { put("text", system.content) }) }
        }
      }
      if (request.maxOutputTokens != null || request.temperature != null) {
        putJsonObject("generationConfig") {
          request.maxOutputTokens?.let { put("maxOutputTokens", it) }
          request.temperature?.let { put("temperature", it) }
        }
      }
      if (request.tools.isNotEmpty()) {
        putJsonArray("tools") {
          add(buildJsonObject {
            putJsonArray("functionDeclarations") {
              request.tools.forEach { tool ->
                add(buildJsonObject {
                  put("name", tool.name)
                  put("description", tool.description)
                  put("parameters", Json.parseToJsonElement(tool.jsonSchema))
                })
              }
            }
          })
        }
      }
    }
    val response = httpClient.post(
      "https://generativelanguage.googleapis.com/v1beta/models/${request.model.id}:generateContent"
    ) {
      header("x-goog-api-key", apiKey)
      contentType(ContentType.Application.Json)
      setBody(body.toString())
    }
    val responseText = response.bodyAsText()
    if (!response.status.isSuccess()) {
      throw CloudProviderException(
        provider = CloudProvider.GEMINI_DEVELOPER,
        statusCode = response.status.value,
        message = geminiInferenceHttpError(response.status.value),
        retryAfterSeconds = response.headers["Retry-After"]?.toLongOrNull(),
        providerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"],
      )
    }
    val root = Json.parseToJsonElement(responseText) as JsonObject
    val candidate = root["candidates"]?.let { (it as JsonArray).firstOrNull() as? JsonObject }
    val parts = candidate?.get("content")?.let { it as? JsonObject }
      ?.get("parts")?.let { it as? JsonArray }.orEmpty()
    val text = parts.mapNotNull { (it as? JsonObject)?.string("text") }.joinToString("")
    val toolCalls = parts.mapIndexedNotNull { index, part ->
      val functionCall = (part as? JsonObject)?.get("functionCall") as? JsonObject ?: return@mapIndexedNotNull null
      CloudToolCall(
        id = "gemini-${index}-${functionCall.string("name") ?: "tool"}",
        name = functionCall.string("name") ?: return@mapIndexedNotNull null,
        argumentsJson = functionCall["args"]?.toString() ?: "{}",
      )
    }
    val usage = root["usageMetadata"] as? JsonObject
    return CloudInferenceResult(
      text = text,
      toolCalls = toolCalls,
      usage = CloudTokenUsage(
        inputTokens = usage?.long("promptTokenCount"),
        outputTokens = usage?.long("candidatesTokenCount"),
        totalTokens = usage?.long("totalTokenCount"),
      ),
      finishReason = when (candidate?.string("finishReason")) {
        "STOP" -> if (toolCalls.isNotEmpty()) CloudFinishReason.TOOL_CALLS else CloudFinishReason.STOP
        "MAX_TOKENS" -> CloudFinishReason.LENGTH
        "SAFETY" -> CloudFinishReason.CONTENT_FILTER
        else -> CloudFinishReason.UNKNOWN
      },
    )
  }
}

@Singleton
class OpenRouterInferenceSource @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) : CloudInferenceSource {
  override fun stream(request: CloudInferenceRequest): Flow<CloudStreamEvent> = flow {
    require(request.model.provider == CloudProvider.OPENROUTER)
    requirePricingAcknowledgement(request)
    val apiKey = credentials.getApiKey(CloudProvider.OPENROUTER)
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, null, "OpenRouter API key is not configured.")
    val body = buildJsonObject {
      put("model", request.model.id)
      put("stream", true)
      putJsonObject("stream_options") { put("include_usage", true) }
      request.temperature?.let { put("temperature", it) }
      request.maxOutputTokens?.let { put("max_tokens", it) }
      putJsonArray("messages") {
        request.messages.forEach { message ->
          add(buildJsonObject {
            put("role", when (message.role) {
              CloudMessageRole.SYSTEM -> "system"; CloudMessageRole.USER -> "user"
              CloudMessageRole.ASSISTANT -> "assistant"; CloudMessageRole.TOOL -> "tool"
            })
            if (message.attachments.isEmpty()) {
              if (message.content.isNotEmpty()) put("content", message.content)
            } else {
              require(message.role == CloudMessageRole.USER) {
                "Only user messages may contain cloud attachments."
              }
              putJsonArray("content") {
                if (message.content.isNotEmpty()) {
                  add(buildJsonObject { put("type", "text"); put("text", message.content) })
                }
                message.attachments.forEach { attachment ->
                  when {
                    attachment.mimeType.startsWith("image/") -> add(buildJsonObject {
                      put("type", "image_url")
                      putJsonObject("image_url") {
                        put("url", "data:${attachment.mimeType};base64,${java.util.Base64.getEncoder().encodeToString(attachment.bytes)}")
                      }
                    })
                    attachment.mimeType.startsWith("video/") -> add(buildJsonObject {
                      put("type", "video_url")
                      putJsonObject("video_url") {
                        put("url", "data:${attachment.mimeType};base64,${java.util.Base64.getEncoder().encodeToString(attachment.bytes)}")
                      }
                    })
                    attachment.mimeType.startsWith("audio/") -> add(buildJsonObject {
                      put("type", "input_audio")
                      putJsonObject("input_audio") {
                        put("data", java.util.Base64.getEncoder().encodeToString(attachment.bytes))
                        put(
                          "format",
                          when (attachment.mimeType.lowercase()) {
                            "audio/wav", "audio/x-wav" -> "wav"
                            "audio/mpeg", "audio/mp3" -> "mp3"
                            "audio/mp4", "audio/x-m4a" -> "m4a"
                            "audio/aac" -> "aac"
                            "audio/ogg" -> "ogg"
                            "audio/flac" -> "flac"
                            "audio/aiff", "audio/x-aiff" -> "aiff"
                            else -> error("Unsupported OpenRouter audio MIME type: ${attachment.mimeType}")
                          },
                        )
                      }
                    })
                    attachment.mimeType.equals("application/pdf", ignoreCase = true) -> add(openRouterPdfPart(attachment))
                    else -> error("OpenRouter cloud input does not support attachment type ${attachment.mimeType} in this adapter.")
                  }
                }
              }
            }
            message.toolCallId?.let { put("tool_call_id", it) }
            message.toolName?.let { put("name", it) }
            if (message.role == CloudMessageRole.ASSISTANT && message.toolCalls.isNotEmpty()) putJsonArray("tool_calls") {
              message.toolCalls.forEach { call -> add(buildJsonObject {
                put("id", call.id); put("type", "function")
                putJsonObject("function") {
                  put("name", call.name); put("arguments", call.argumentsJson)
                }
              }) }
            }
          })
        }
      }
      if (request.tools.isNotEmpty()) putJsonArray("tools") {
        request.tools.forEach { tool -> add(buildJsonObject {
          put("type", "function")
          putJsonObject("function") {
            put("name", tool.name); put("description", tool.description)
            put("parameters", Json.parseToJsonElement(tool.jsonSchema))
          }
        }) }
      }
    }
    val response = httpClient.post("https://openrouter.ai/api/v1/chat/completions") {
      header(HttpHeaders.Authorization, "Bearer $apiKey")
      header("HTTP-Referer", "https://github.com/bv9522/gallery")
      header("X-Title", "Google AI Edge Gallery")
      header(HttpHeaders.Accept, "text/event-stream")
      contentType(ContentType.Application.Json)
      setBody(body.toString())
    }
    if (!response.status.isSuccess()) {

      throw CloudProviderException(
        provider = CloudProvider.OPENROUTER,
        statusCode = response.status.value,
        message = "OpenRouter streaming failed (HTTP ${response.status.value}).",
        retryAfterSeconds = response.headers["Retry-After"]?.toLongOrNull(),
        providerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"],
      )
    }
    data class PartialCall(var id: String = "", var name: String = "", val arguments: StringBuilder = StringBuilder())
    val partialCalls = sortedMapOf<Int, PartialCall>()
    val text = StringBuilder()
    var usage = CloudTokenUsage()
    var finishReason = CloudFinishReason.UNKNOWN
    var requestId: String? = response.headers["x-request-id"] ?: response.headers["request-id"]
    var sawDone = false
    val data = StringBuilder()
    suspend fun dispatchEvent() {
      if (data.isEmpty()) return
      val payload = data.toString().trim()
      data.clear()
      if (payload == "[DONE]") { sawDone = true; return }
      val root = Json.parseToJsonElement(payload) as? JsonObject ?: return
      requestId = root.string("id") ?: requestId
      (root["error"] as? JsonObject)?.let { providerError ->
        val status = providerError["code"]?.let { (it as? JsonPrimitive)?.content?.toIntOrNull() }
        throw CloudProviderException(
          provider = CloudProvider.OPENROUTER,
          statusCode = status,
          message = providerError.string("message") ?: "OpenRouter returned a streaming error event.",
          retryAfterSeconds = response.headers["Retry-After"]?.toLongOrNull(),
          providerRequestId = requestId,
        )
      }
      val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
      val delta = choice?.get("delta") as? JsonObject
      delta?.string("content")?.takeIf { it.isNotEmpty() }?.let {
        text.append(it)
        emit(CloudStreamEvent.TextDelta(it))
      }
      val fragments = delta?.get("tool_calls") as? JsonArray
      fragments.orEmpty().forEach { element ->
        val fragment = element as? JsonObject ?: return@forEach
        val index = fragment.long("index")?.toInt() ?: return@forEach
        val partial = partialCalls.getOrPut(index) { PartialCall() }
        fragment.string("id")?.let { if (partial.id.isBlank()) partial.id = it }
        val function = fragment["function"] as? JsonObject
        function?.string("name")?.let { partial.name += it }
        function?.string("arguments")?.let { partial.arguments.append(it) }
      }
      finishReason = when (choice?.string("finish_reason")) {
        "stop" -> CloudFinishReason.STOP
        "length" -> CloudFinishReason.LENGTH
        "tool_calls" -> CloudFinishReason.TOOL_CALLS
        "content_filter" -> CloudFinishReason.CONTENT_FILTER
        else -> finishReason
      }
      val usageJson = root["usage"] as? JsonObject
      if (usageJson != null) usage = CloudTokenUsage(
        usageJson.long("prompt_tokens"), usageJson.long("completion_tokens"),
        usageJson.long("total_tokens"),
      )
    }
    val channel = response.bodyAsChannel()
    while (true) {
      val line = readCloudSseLine(channel) ?: break
      if (line.isEmpty()) dispatchEvent()
      else if (line.startsWith("data:")) {
        if (data.isNotEmpty()) data.append('\n')
        data.append(line.removePrefix("data:").trimStart())
      }
    }
    dispatchEvent()
    if (!sawDone) {
      throw CloudProviderException(
        provider = CloudProvider.OPENROUTER,
        statusCode = null,
        message = "OpenRouter streaming connection ended before its [DONE] marker.",
        providerRequestId = requestId,
      )
    }
    val calls = partialCalls.map { (index, partial) ->
      require(partial.name.isNotBlank()) { "OpenRouter streamed tool call $index has no function name." }
      val arguments = partial.arguments.toString().ifBlank { "{}" }
      val parsed = Json.parseToJsonElement(arguments)
      require(parsed is JsonObject) { "OpenRouter streamed tool arguments must be a JSON object." }
      CloudToolCall(partial.id.ifBlank { "openrouter-$index" }, partial.name, parsed.toString())
    }
    if (calls.isNotEmpty() && finishReason == CloudFinishReason.UNKNOWN) {
      // Some OpenAI-compatible upstreams omit finish_reason while still sending a complete,
      // validated tool-call batch followed by [DONE]. The structured batch is unambiguous.
      finishReason = CloudFinishReason.TOOL_CALLS
    }
    if (finishReason == CloudFinishReason.UNKNOWN) {
      throw CloudProviderException(
        provider = CloudProvider.OPENROUTER,
        statusCode = null,
        message = "OpenRouter stream completed without a terminal finish reason.",
        providerRequestId = requestId,
      )
    }
    calls.forEach { emit(CloudStreamEvent.ToolCallDelta(it)) }
    if (calls.isNotEmpty() && finishReason == CloudFinishReason.STOP) finishReason = CloudFinishReason.TOOL_CALLS
    emit(CloudStreamEvent.Completed(
      CloudInferenceResult(text.toString(), calls, usage, finishReason, requestId)
    ))
  }.normalizeCloudStreamTransportErrors(CloudProvider.OPENROUTER)

  override suspend fun generate(request: CloudInferenceRequest): CloudInferenceResult {
    require(request.model.provider == CloudProvider.OPENROUTER)
    require(!request.stream) { "OpenRouter streaming is not implemented in this adapter yet." }
    requirePricingAcknowledgement(request)
    val apiKey = credentials.getApiKey(CloudProvider.OPENROUTER)
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, null, "OpenRouter API key is not configured.")
    val body = buildJsonObject {
      put("model", request.model.id)
      put("stream", false)
      request.temperature?.let { put("temperature", it) }
      request.maxOutputTokens?.let { put("max_tokens", it) }
      putJsonArray("messages") {
        request.messages.forEach { message ->
          add(buildJsonObject {
            put("role", when (message.role) {
              CloudMessageRole.SYSTEM -> "system"
              CloudMessageRole.USER -> "user"
              CloudMessageRole.ASSISTANT -> "assistant"
              CloudMessageRole.TOOL -> "tool"
            })
            if (message.attachments.isEmpty()) {
              if (message.content.isNotEmpty()) put("content", message.content)
            } else {
              require(message.role == CloudMessageRole.USER) {
                "Only user messages may contain cloud attachments."
              }
              putJsonArray("content") {
                if (message.content.isNotEmpty()) {
                  add(buildJsonObject { put("type", "text"); put("text", message.content) })
                }
                message.attachments.forEach { attachment ->
                  when {
                    attachment.mimeType.startsWith("image/") -> add(buildJsonObject {
                      put("type", "image_url")
                      putJsonObject("image_url") {
                        put("url", "data:${attachment.mimeType};base64,${java.util.Base64.getEncoder().encodeToString(attachment.bytes)}")
                      }
                    })
                    attachment.mimeType.startsWith("video/") -> add(buildJsonObject {
                      put("type", "video_url")
                      putJsonObject("video_url") {
                        put("url", "data:${attachment.mimeType};base64,${java.util.Base64.getEncoder().encodeToString(attachment.bytes)}")
                      }
                    })
                    attachment.mimeType.startsWith("audio/") -> add(buildJsonObject {
                      put("type", "input_audio")
                      putJsonObject("input_audio") {
                        put("data", java.util.Base64.getEncoder().encodeToString(attachment.bytes))
                        put(
                          "format",
                          when (attachment.mimeType.lowercase()) {
                            "audio/wav", "audio/x-wav" -> "wav"
                            "audio/mpeg", "audio/mp3" -> "mp3"
                            "audio/mp4", "audio/x-m4a" -> "m4a"
                            "audio/aac" -> "aac"
                            "audio/ogg" -> "ogg"
                            "audio/flac" -> "flac"
                            "audio/aiff", "audio/x-aiff" -> "aiff"
                            else -> error("Unsupported OpenRouter audio MIME type: ${attachment.mimeType}")
                          },
                        )
                      }
                    })
                    attachment.mimeType.equals("application/pdf", ignoreCase = true) -> add(openRouterPdfPart(attachment))
                    else -> error("OpenRouter cloud input does not support attachment type ${attachment.mimeType} in this adapter.")
                  }
                }
              }
            }
            message.toolCallId?.let { put("tool_call_id", it) }
            message.toolName?.let { put("name", it) }
            if (message.role == CloudMessageRole.ASSISTANT && message.toolCalls.isNotEmpty()) {
              putJsonArray("tool_calls") {
                message.toolCalls.forEach { call ->
                  add(buildJsonObject {
                    put("id", call.id)
                    put("type", "function")
                    putJsonObject("function") {
                      put("name", call.name)
                      put("arguments", call.argumentsJson)
                    }
                  })
                }
              }
            }
          })
        }
      }
      if (request.tools.isNotEmpty()) {
        putJsonArray("tools") {
          request.tools.forEach { tool ->
            add(buildJsonObject {
              put("type", "function")
              putJsonObject("function") {
                put("name", tool.name)
                put("description", tool.description)
                put("parameters", Json.parseToJsonElement(tool.jsonSchema))
              }
            })
          }
        }
      }
    }
    val response = httpClient.post("https://openrouter.ai/api/v1/chat/completions") {
      header(HttpHeaders.Authorization, "Bearer $apiKey")
      header("HTTP-Referer", "https://github.com/bv9522/gallery")
      header("X-Title", "Google AI Edge Gallery")
      contentType(ContentType.Application.Json)
      setBody(body.toString())
    }
    val responseText = response.bodyAsText()
    if (!response.status.isSuccess()) {
      throw CloudProviderException(
        provider = CloudProvider.OPENROUTER,
        statusCode = response.status.value,
        message = "OpenRouter inference failed (HTTP ${response.status.value}).",
        retryAfterSeconds = response.headers["Retry-After"]?.toLongOrNull(),
        providerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"],
      )
    }
    val root = Json.parseToJsonElement(responseText) as JsonObject
    val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
    val message = choice?.get("message") as? JsonObject
    val toolCalls = (message?.get("tool_calls") as? JsonArray).orEmpty().mapNotNull { element ->
      val call = element as? JsonObject ?: return@mapNotNull null
      val function = call["function"] as? JsonObject ?: return@mapNotNull null
      val name = function.string("name") ?: return@mapNotNull null
      CloudToolCall(
        id = call.string("id") ?: name,
        name = name,
        argumentsJson = function.string("arguments") ?: "{}",
      )
    }
    val usage = root["usage"] as? JsonObject
    return CloudInferenceResult(
      text = message?.string("content").orEmpty(),
      toolCalls = toolCalls,
      usage = CloudTokenUsage(
        inputTokens = usage?.long("prompt_tokens"),
        outputTokens = usage?.long("completion_tokens"),
        totalTokens = usage?.long("total_tokens"),
      ),
      finishReason = when (choice?.string("finish_reason")) {
        "stop" -> CloudFinishReason.STOP
        "length" -> CloudFinishReason.LENGTH
        "tool_calls" -> CloudFinishReason.TOOL_CALLS
        "content_filter" -> CloudFinishReason.CONTENT_FILTER
        else -> CloudFinishReason.UNKNOWN
      },
      providerRequestId = root.string("id"),
    )
  }
}

private fun openRouterPdfPart(attachment: CloudChatAttachment): JsonObject = buildJsonObject {
  put("type", "file")
  putJsonObject("file") {
    put("filename", attachment.displayName)
    put(
      "file_data",
      "data:application/pdf;base64,${java.util.Base64.getEncoder().encodeToString(attachment.bytes)}",
    )
  }
}

internal fun requirePricingAcknowledgement(request: CloudInferenceRequest) {
  if (request.model.pricing.classification != PricingClass.FREE &&
    !request.paidOrUnknownAcknowledged
  ) {
    throw IllegalStateException(
      "First-use cost acknowledgement is required for ${request.model.pricing.classification} models."
    )
  }
}

private fun JsonObject.string(name: String): String? =
  (this[name] as? JsonPrimitive)?.content

private fun JsonObject.long(name: String): Long? =
  (this[name] as? JsonPrimitive)?.content?.toLongOrNull()


private fun geminiInferenceHttpError(status: Int): String =
  if (status == 503) {
    "Gemini is temporarily unavailable (HTTP 503). Try again in a moment or select another model."
  } else {
    "Gemini inference failed (HTTP $status)."
  }

private fun Flow<CloudStreamEvent>.normalizeCloudStreamTransportErrors(
  provider: CloudProvider,
): Flow<CloudStreamEvent> = catch { failure ->
  when {
    failure is CancellationException -> throw failure
    failure is CloudProviderException -> throw failure
    failure.isCloudStreamTransportFailure() -> {
      throw CloudProviderException(
        provider = provider,
        statusCode = null,
        message = "Cloud streaming network transport failed: ${failure.message ?: failure.javaClass.simpleName}",
      )
    }
    else -> throw failure
  }
}

private fun Throwable.isCloudStreamTransportFailure(): Boolean {
  var current: Throwable? = this
  while (current != null) {
    if (current is IOException) return true
    val typeName = current.javaClass.simpleName
    if (typeName.contains("timeout", ignoreCase = true) ||
      typeName.contains("connect", ignoreCase = true) ||
      typeName == "UnresolvedAddressException"
    ) return true
    current = current.cause
  }
  return false
}


private fun mergeCloudJsonObjects(
  existing: JsonObject,
  fragment: JsonObject,
): JsonObject {
  val merged = existing.toMutableMap()
  fragment.forEach { (key, value) ->
    val oldObject = merged[key] as? JsonObject
    val newObject = value as? JsonObject
    merged[key] = if (oldObject != null && newObject != null) {
      mergeCloudJsonObjects(oldObject, newObject)
    } else {
      value
    }
  }
  return JsonObject(merged)
}


/** Gemini functionResponse.response is a JSON object; wrap scalar, array, or plain-text tool output. */
internal fun geminiFunctionResponsePayload(
  name: String,
  callId: String?,
  content: String,
): JsonObject = buildJsonObject {
  put("name", name)
  callId?.let { put("id", it) }
  put("response", geminiToolResponsePayload(content))
}

internal fun geminiToolResponsePayload(content: String): JsonObject {
  val parsed = runCatching { Json.parseToJsonElement(content) }.getOrNull()
  return parsed as? JsonObject ?: buildJsonObject {
    put("result", parsed ?: JsonPrimitive(content))
  }
}

internal const val CLOUD_STREAM_IDLE_TIMEOUT_MILLIS = 120_000L

internal suspend fun readCloudSseLine(
  channel: ByteReadChannel,
  idleTimeoutMillis: Long = CLOUD_STREAM_IDLE_TIMEOUT_MILLIS,
): String? =
  try {
    withTimeout(idleTimeoutMillis) {
      channel.readUTF8Line()
    }
  } catch (timeout: TimeoutCancellationException) {
    throw IOException("Cloud provider stream was idle for too long.", timeout)
  }

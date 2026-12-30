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
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.HttpResponse
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

internal fun parseProviderResetDurationMillis(value: String?): Long? {
  val raw = value?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
  raw.toLongOrNull()?.let { return it.coerceAtLeast(0L) * 1_000L }
  val matcher = Regex("(\\d+(?:\\.\\d+)?)(ms|s|m|h)").findAll(raw)
  val matches = matcher.toList()
  if (matches.isEmpty() || matches.joinToString("") { it.value } != raw) return null
  return matches.sumOf { match ->
    val amount = match.groupValues[1].toDoubleOrNull() ?: return null
    val multiplier = when (match.groupValues[2]) {
      "ms" -> 1.0
      "s" -> 1_000.0
      "m" -> 60_000.0
      "h" -> 3_600_000.0
      else -> return null
    }
    (amount * multiplier).toLong().coerceAtLeast(0L)
  }
}

internal fun parseOpenRouterRateLimitMetadata(
  headers: Headers,
  errorBody: String? = null,
): CloudRateLimitMetadata? {
  fun headerLong(name: String) = headers[name]?.trim()?.toLongOrNull()?.coerceAtLeast(0L)
  fun bucket(suffix: String): CloudRateLimitBucket? {
    val prefix = "X-Ratelimit-"
    val limit = headerLong("${prefix}Limit-$suffix")
    val remaining = headerLong("${prefix}Remaining-$suffix")
    val reset = parseProviderResetDurationMillis(headers["${prefix}Reset-$suffix"])
    return if (limit == null && remaining == null && reset == null) null
    else CloudRateLimitBucket(limit, remaining, reset)
  }
  val tokenBucket = bucket("Tokens")
  val requestBucket = bucket("Requests") ?: run {
    val limit = headerLong("X-RateLimit-Limit")
    val remaining = headerLong("X-RateLimit-Remaining")
    val resetEpochMillis = headerLong("X-RateLimit-Reset")
    val resetAfter = resetEpochMillis?.let { (it - System.currentTimeMillis()).coerceAtLeast(0L) }
    if (limit == null && remaining == null && resetAfter == null) null
    else CloudRateLimitBucket(limit, remaining, resetAfter)
  }
  val retryAfter = parseCloudRetryAfterSeconds(headers["Retry-After"])
  val shouldRetry = headers["X-Should-Retry"]?.trim()?.toBooleanStrictOrNull()
  val limitSource = errorBody?.let { body ->
    runCatching {
      val root = Json.parseToJsonElement(body) as? JsonObject
      val error = root?.get("error") as? JsonObject
      (error?.get("metadata") as? JsonObject)?.string("limit_source")
    }.getOrNull()
  }
  val metadata = CloudRateLimitMetadata(
    requests = requestBucket,
    tokens = tokenBucket,
    retryAfterSeconds = retryAfter,
    shouldRetry = shouldRetry,
    limitSource = limitSource,
  )
  return metadata.takeIf {
    it.requests != null || it.tokens != null || it.retryAfterSeconds != null ||
      it.shouldRetry != null || it.limitSource != null
  }
}

private val GEMINI_CONTENT_FILTER_FINISH_REASONS = setOf(
  "SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY", "MODEL_ARMOR",
  "RECITATION", "LANGUAGE", "IMAGE_PROHIBITED_CONTENT", "IMAGE_RECITATION", "ESCALATION",
)

internal fun openRouterProviderErrorMessage(body: String): String? {
  val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
    ?: return null
  val error = root["error"] as? JsonObject ?: root
  return sanitizedOpenRouterProviderMessage(error.string("message"))
}

internal fun sanitizedOpenRouterProviderMessage(message: String?): String? =
  message?.replace(Regex("[\\r\\n\\t]+"), " ")
    ?.replace(Regex("(?i)Bearer\\s+[^\\s,;]+"), "Bearer [redacted]")
    ?.replace(Regex("\\b(?:sk-or-v1-|AIza)[A-Za-z0-9_-]{8,}\\b"), "[redacted]")
    ?.trim()?.take(240)?.takeIf { it.isNotBlank() }

internal fun openRouterProviderErrorKind(
  statusCode: Int?,
  providerMessage: String?,
  providerErrorType: String? = null,
): CloudProviderErrorKind? {
  val normalizedMessage = providerMessage.orEmpty().lowercase(Locale.ROOT)
  if (statusCode == 429 && listOf(
      "daily limit", "daily quota", "quota exhausted",
      "free-models-per-day", "free model request limit", "billing limit",
    ).any { phrase -> normalizedMessage.contains(phrase) }
  ) return CloudProviderErrorKind.QUOTA_EXHAUSTED
  when (providerErrorType.orEmpty().lowercase()) {
    "authentication" -> return CloudProviderErrorKind.AUTHENTICATION
    "permission_denied" -> return CloudProviderErrorKind.PERMISSION
    "payment_required" -> return CloudProviderErrorKind.QUOTA_EXHAUSTED
    "rate_limit_exceeded" -> return CloudProviderErrorKind.RATE_LIMIT
    "timeout" -> return CloudProviderErrorKind.NETWORK
    "provider_overloaded", "provider_unavailable", "server", "unmapped" ->
      return CloudProviderErrorKind.SERVER
    "not_found", "image_not_found" -> return CloudProviderErrorKind.MODEL_UNAVAILABLE
    "content_policy_violation", "refusal" -> return CloudProviderErrorKind.CONTENT_POLICY
    "context_length_exceeded", "max_tokens_exceeded", "token_limit_exceeded", "string_too_long",
    "invalid_request", "invalid_prompt", "precondition_failed", "payload_too_large", "unprocessable",
    "invalid_image", "image_too_large", "image_too_small", "unsupported_image_format",
    "image_download_failed" -> return CloudProviderErrorKind.INVALID_REQUEST
  }
  if (statusCode == 402 && providerErrorType.isNullOrBlank()) {
    return CloudProviderErrorKind.QUOTA_EXHAUSTED
  }
  return null
}

private fun openRouterProviderErrorType(error: JsonObject): String? =
  (error["metadata"] as? JsonObject)?.string("error_type")

@Singleton
class GeminiDeveloperInferenceSource @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
  private val accountEligibilityChecker: CloudRuntimeAccountEligibilityChecker,
) : CloudInferenceSource {
  override fun stream(request: CloudInferenceRequest): Flow<CloudStreamEvent> = flow {
    require(
      request.operation != CloudOperation.IMAGE_EDITING &&
        request.operation != CloudOperation.IMAGE_GENERATION
    ) {
      "Gemini image generation and editing use the non-streaming Interactions API."
    }
    val apiKey = preflightCloudRequest(request, CloudProvider.GEMINI_DEVELOPER, credentials, accountEligibilityChecker)
    requirePricingAcknowledgement(request)
    val body = buildJsonObject {
      put("contents", geminiContents(request.messages, request.model.id))
      request.messages.firstOrNull { it.role == CloudMessageRole.SYSTEM }?.let { system ->
        putJsonObject("systemInstruction") {
          putJsonArray("parts") { add(buildJsonObject { put("text", system.content) }) }
        }
      }
      if (request.maxOutputTokens != null || request.temperature != null || request.thinkingLevel != null) {
        putJsonObject("generationConfig") {
          request.maxOutputTokens?.let { put("maxOutputTokens", it) }
          request.temperature?.let { put("temperature", it) }
          request.thinkingLevel?.let { level ->
            putJsonObject("thinkingConfig") { put("thinkingLevel", level.name) }
          }
        }
      }
      if (request.tools.isNotEmpty()) putJsonArray("tools") {
        add(buildJsonObject {
          putJsonArray("functionDeclarations") {
            request.tools.forEach { tool ->
              add(buildJsonObject {
                put("name", tool.name); put("description", tool.description)
                put("parameters", geminiFunctionParametersSchema(tool.jsonSchema))
              })
            }
          }
        })
      }
    }
    val endpoint = cloudOperationEndpoint(
      CloudProvider.GEMINI_DEVELOPER, request.operation, request.model.id, streaming = true,
    ) ?: throw unsupportedCloudOperation(request, CloudProvider.GEMINI_DEVELOPER)
    val requestStartedAtNanos = System.nanoTime()
    val response = httpClient.post(endpoint) {
      contentType(ContentType.Application.Json)
      setBody(body.toString())
      header("x-goog-api-key", apiKey)
      header(HttpHeaders.Accept, "text/event-stream")
    }
    if (!response.status.isSuccess()) {
      val providerBody = response.readCloudBodyBounded(CloudProvider.GEMINI_DEVELOPER)
      throw CloudProviderException(
        provider = CloudProvider.GEMINI_DEVELOPER,
        statusCode = response.status.value,
        message = geminiInferenceHttpError(response.status.value, providerBody),
        retryAfterSeconds = parseCloudRetryAfterSeconds(response.headers["Retry-After"]),
        providerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"],
        requestDurationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L),
      )
    }
    data class PartialGeminiCall(
      var name: String = "",
      var arguments: JsonObject = JsonObject(emptyMap()),
      var originalPart: JsonObject = JsonObject(emptyMap()),
    )
    val text = StringBuilder()
    val toolCalls = linkedMapOf<Int, PartialGeminiCall>()
    var usage = CloudTokenUsage()
    var finishReason = CloudFinishReason.UNKNOWN
    var sawCandidate = false
    var blockedReason: String? = null
    var providerRequestId: String? = response.headers["x-request-id"] ?: response.headers["request-id"]
    val data = StringBuilder()
    suspend fun dispatchEvent() {
      if (data.isEmpty()) return
      val payload = data.toString().trim()
      data.clear()
      if (payload == "[DONE]") return
      val root = Json.parseToJsonElement(payload) as? JsonObject
        ?: throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER, "Gemini streamed a non-object event payload.", providerRequestId,
        )
      providerRequestId = providerRequestId ?: root.string("responseId")
      blockedReason =
        (root["promptFeedback"] as? JsonObject)?.string("blockReason") ?: blockedReason
      val rawCandidates = root["candidates"]
      val candidates = rawCandidates as? JsonArray
        ?: if (rawCandidates == null) null else throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER, "Gemini streamed a malformed candidates field.",
          providerRequestId,
        )
      val rawCandidate = candidates?.firstOrNull()
      val candidate = rawCandidate as? JsonObject
        ?: if (rawCandidate == null) null else throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER, "Gemini streamed a malformed candidate.",
          providerRequestId,
        )
      if (candidate != null) sawCandidate = true
      val rawContent = candidate?.get("content")
      val candidateFinishReason = candidate?.string("finishReason")
      val candidateIsBlocked = candidateFinishReason != null &&
        candidateFinishReason in GEMINI_CONTENT_FILTER_FINISH_REASONS
      if (candidateFinishReason == "PUP_LIMITED_DISABLED") {
        geminiFinishReason(candidateFinishReason, hasToolCalls = false, requestId = providerRequestId)
      }
      val content = rawContent as? JsonObject ?: when {
        rawContent != null -> throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER, "Gemini streamed malformed candidate content.",
          providerRequestId,
        )
        candidate == null || candidateIsBlocked -> null
        else -> throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER, "Gemini streamed a candidate without content.",
          providerRequestId,
        )
      }
      val rawParts = content?.get("parts")
      val parts = rawParts as? JsonArray ?: when {
        rawParts != null -> throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER, "Gemini streamed malformed content parts.",
          providerRequestId,
        )
        content == null -> null
        else -> throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER, "Gemini streamed candidate content without a parts array.",
          providerRequestId,
        )
      }
      parts.orEmpty().forEachIndexed { index, part ->
        val item = part as? JsonObject ?: throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER, "Gemini streamed a malformed content part.",
          providerRequestId,
        )
        val rawText = item["text"]
        if (rawText != null && (rawText !is JsonPrimitive || !rawText.isString)) {
          throw invalidCloudProviderResponse(
            CloudProvider.GEMINI_DEVELOPER, "Gemini streamed a non-text text field.",
            providerRequestId,
          )
        }
        item.string("text")?.takeIf { it.isNotEmpty() }?.let { delta ->
          if (text.length.toLong() + delta.length > MAX_CLOUD_STREAM_TEXT_CHARS) throw invalidCloudProviderResponse(CloudProvider.GEMINI_DEVELOPER, "Gemini streamed output exceeded Gallery's 8 MiB text limit.", providerRequestId)
          text.append(delta)
          emit(CloudStreamEvent.TextDelta(delta))
        }
        if (item["functionCall"] != null) {
          val fn = item["functionCall"] as? JsonObject
            ?: throw invalidCloudProviderResponse(CloudProvider.GEMINI_DEVELOPER, "Gemini streamed a malformed function call.", providerRequestId)
          val name = fn.string("name")?.takeIf { it.isNotBlank() }
            ?: throw invalidCloudProviderResponse(CloudProvider.GEMINI_DEVELOPER, "Gemini streamed a function call without a name.", providerRequestId)
          val partial = toolCalls.getOrPut(index) { PartialGeminiCall() }
          partial.name = name
          val argumentFragment = fn["args"] as? JsonObject
            ?: throw invalidCloudProviderResponse(CloudProvider.GEMINI_DEVELOPER, "Gemini streamed malformed function-call arguments.", providerRequestId)
          partial.arguments = mergeCloudJsonObjects(partial.arguments, argumentFragment)
          partial.originalPart = mergeGeminiStreamCallParts(partial.originalPart, item)
        }
      }
      val metadata = root["usageMetadata"] as? JsonObject
      if (metadata != null) usage = CloudTokenUsage(
        inputTokens = metadata.long("promptTokenCount"),
        outputTokens = metadata.long("candidatesTokenCount"),
        totalTokens = metadata.long("totalTokenCount"),
        cachedInputTokens = metadata.long("cachedContentTokenCount"),
        thoughtTokens = metadata.long("thoughtsTokenCount"),
        toolUsePromptTokens = metadata.long("toolUsePromptTokenCount"),
      )
      candidate?.string("finishReason")?.let { reason ->
        finishReason = geminiFinishReason(reason, toolCalls.isNotEmpty(), providerRequestId)
      }
    }
    val channel = response.bodyAsChannel()
    var streamBytes = 0L
    while (true) {
      val line = readCloudSseLine(channel) ?: break
      streamBytes += line.toByteArray(Charsets.UTF_8).size.toLong() + 1L
      if (streamBytes > MAX_CLOUD_STREAM_RESPONSE_BYTES) throw invalidCloudProviderResponse(CloudProvider.GEMINI_DEVELOPER, "Cloud provider stream exceeded Gallery's 16 MiB response limit.", providerRequestId)
      if (line.isEmpty()) dispatchEvent()
      else if (line.startsWith("data:")) {
        appendCloudSseEventData(data, line.removePrefix("data:").trimStart(), CloudProvider.GEMINI_DEVELOPER)
      }
    }
    dispatchEvent()
    if (blockedReason != null) {
      throw CloudProviderException(
        provider = CloudProvider.GEMINI_DEVELOPER,
        statusCode = null,
        message = "Gemini safety/content block: $blockedReason",
        providerRequestId = providerRequestId,
        errorKindOverride = CloudProviderErrorKind.CONTENT_POLICY,
      )
    }
    if (!sawCandidate || finishReason == CloudFinishReason.UNKNOWN) {
      throw CloudProviderException(
        provider = CloudProvider.GEMINI_DEVELOPER,
        statusCode = null,
        message = "Gemini streaming ended before a terminal candidate was received.",
        providerRequestId = providerRequestId,
      )
    }
    val completeCalls = toolCalls.map { (index, partial) ->
      if (partial.name.isBlank()) throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER, "Gemini streamed a function call without a name.",
        providerRequestId,
      )
      val part = partial.originalPart
      val functionCall = part["functionCall"] as? JsonObject
        ?: throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER, "Gemini streamed a function call without its original function-call part.",
          providerRequestId,
        )
      if (functionCall.string("name") != partial.name) throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER, "Gemini streamed a function call whose name changed during assembly.",
        providerRequestId,
      )
      CloudToolCall(
        id = functionCall.string("id") ?: "gemini-$index-${partial.name}",
        name = partial.name,
        argumentsJson = partial.arguments.toString(),
        providerToolCallId = functionCall.string("id"),
        providerCallPartJson = part.toString(),
      )
    }
    try {
      validateGeminiFunctionCallSignatureBatch(request.model.id, completeCalls)
    } catch (failure: IllegalArgumentException) {
      throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER,
        failure.message ?: "Gemini streamed an invalid function-call signature batch.",
        providerRequestId,
      )
    }
    completeCalls.forEach { emit(CloudStreamEvent.ToolCallDelta(it)) }
    emit(CloudStreamEvent.Completed(
      CloudInferenceResult(
        text.toString(), completeCalls, usage, finishReason, providerRequestId,
        requestDurationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L),
      )
    ))
  }.normalizeCloudStreamTransportErrors(CloudProvider.GEMINI_DEVELOPER)

  override suspend fun generate(request: CloudInferenceRequest): CloudInferenceResult {
    require(!request.stream) { "Use the Gemini streaming adapter for a streaming request." }
    val apiKey = preflightCloudRequest(request, CloudProvider.GEMINI_DEVELOPER, credentials, accountEligibilityChecker)
    requirePricingAcknowledgement(request)
    if (request.operation == CloudOperation.IMAGE_EDITING ||
      request.operation == CloudOperation.IMAGE_GENERATION
    ) {
      require(request.model.id in CloudCapabilityDiscoveryEngine.GEMINI_IMAGE_OUTPUT_MODEL_IDS) {
        "The exact Gemini model is not documented for Gallery's Interactions image adapter."
      }
      return generateGeminiImageInteraction(request, apiKey)
    }
    val body = buildJsonObject {
      put("contents", geminiContents(request.messages, request.model.id))
      request.messages.firstOrNull { it.role == CloudMessageRole.SYSTEM }?.let { system ->
        putJsonObject("systemInstruction") {
          putJsonArray("parts") { add(buildJsonObject { put("text", system.content) }) }
        }
      }
      if (request.maxOutputTokens != null || request.temperature != null || request.thinkingLevel != null) {
        putJsonObject("generationConfig") {
          request.maxOutputTokens?.let { put("maxOutputTokens", it) }
          request.temperature?.let { put("temperature", it) }
          request.thinkingLevel?.let { level ->
            putJsonObject("thinkingConfig") { put("thinkingLevel", level.name) }
          }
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
                  put("parameters", geminiFunctionParametersSchema(tool.jsonSchema))
                })
              }
            }
          })
        }
      }
    }
    val endpoint = cloudOperationEndpoint(
      CloudProvider.GEMINI_DEVELOPER, request.operation, request.model.id, streaming = false,
    ) ?: throw unsupportedCloudOperation(request, CloudProvider.GEMINI_DEVELOPER)
    val requestStartedAtNanos = System.nanoTime()
    val response = httpClient.post(endpoint) {
      header("x-goog-api-key", apiKey)
      contentType(ContentType.Application.Json)
      setBody(body.toString())
    }
    val responseText = response.readCloudBodyBounded(CloudProvider.GEMINI_DEVELOPER)
    if (!response.status.isSuccess()) {
      throw CloudProviderException(
        provider = CloudProvider.GEMINI_DEVELOPER,
        statusCode = response.status.value,
        message = geminiInferenceHttpError(response.status.value, responseText),
        retryAfterSeconds = parseCloudRetryAfterSeconds(response.headers["Retry-After"]),
        providerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"],
        requestDurationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L),
      )
    }
    val headerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"]
    val root = parseCloudProviderResponseObject(CloudProvider.GEMINI_DEVELOPER, responseText, headerRequestId, "Gemini")
    val requestId = headerRequestId ?: root.string("responseId")
    val blockReason = (root["promptFeedback"] as? JsonObject)?.string("blockReason")
    if (!blockReason.isNullOrBlank()) throw CloudProviderException(
      provider = CloudProvider.GEMINI_DEVELOPER, statusCode = null,
      message = "Gemini safety/content block: $blockReason", providerRequestId = requestId,
      errorKindOverride = CloudProviderErrorKind.CONTENT_POLICY,
    )
    val candidate = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
      ?: throw invalidCloudProviderResponse(CloudProvider.GEMINI_DEVELOPER, "Gemini returned no candidate.", requestId)
    val candidateFinishReason = candidate.string("finishReason")
    if (candidateFinishReason == "PUP_LIMITED_DISABLED") {
      geminiFinishReason(candidateFinishReason, hasToolCalls = false, requestId = requestId)
    }
    val rawContent = candidate["content"]
    val content = rawContent as? JsonObject
    if (rawContent != null && content == null) {
      throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER, "Gemini candidate contained malformed content.", requestId,
      )
    }
    val rawParts = content?.get("parts")
    val parts = rawParts as? JsonArray ?: when {
      rawParts != null -> throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER, "Gemini candidate contained malformed content parts.", requestId,
      )
      candidateFinishReason != null && candidateFinishReason in GEMINI_CONTENT_FILTER_FINISH_REASONS ->
        JsonArray(emptyList())
      else -> throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER, "Gemini candidate contained no valid parts array.", requestId,
      )
    }
    val text = StringBuilder()
    val toolCalls = mutableListOf<CloudToolCall>()
    parts.forEachIndexed { index, element ->
      val part = element as? JsonObject ?: throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER, "Gemini returned a malformed content part.", requestId,
      )
      val rawText = part["text"]
      if (rawText != null && (rawText !is JsonPrimitive || !rawText.isString)) {
        throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER, "Gemini returned a non-text text field.", requestId,
        )
      }
      part.string("text")?.let { value ->
        if (text.length.toLong() + value.length > MAX_CLOUD_STREAM_TEXT_CHARS) throw invalidCloudProviderResponse(CloudProvider.GEMINI_DEVELOPER, "Gemini response exceeded Gallery's 8 MiB text limit.", requestId)
        text.append(value)
      }
      val rawFunctionCall = part["functionCall"]
      val functionCall = rawFunctionCall as? JsonObject
        ?: if (rawFunctionCall == null) null else throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER, "Gemini returned a malformed function call.", requestId,
        )
      if (functionCall == null) return@forEachIndexed
      val name = functionCall.string("name")?.takeIf { it.isNotBlank() }
        ?: throw invalidCloudProviderResponse(CloudProvider.GEMINI_DEVELOPER, "Gemini returned a function call without a name.", requestId)
      val args = functionCall["args"] as? JsonObject
        ?: throw invalidCloudProviderResponse(CloudProvider.GEMINI_DEVELOPER, "Gemini returned malformed function-call arguments.", requestId)
      toolCalls += CloudToolCall(
        id = functionCall.string("id") ?: "gemini-$index-$name", name = name,
        argumentsJson = args.toString(), providerToolCallId = functionCall.string("id"),
        providerCallPartJson = part.toString(),
      )
    }
    try {
      validateGeminiFunctionCallSignatureBatch(request.model.id, toolCalls)
    } catch (_: IllegalArgumentException) {
      throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER, "Gemini returned an invalid function-call signature batch.", requestId,
      )
    }
    val finishReason = geminiFinishReason(candidate.string("finishReason"), toolCalls.isNotEmpty(), requestId)
    val usage = root["usageMetadata"] as? JsonObject
    return CloudInferenceResult(
      text = text.toString(), toolCalls = toolCalls,
      usage = CloudTokenUsage(
        inputTokens = usage?.long("promptTokenCount"), outputTokens = usage?.long("candidatesTokenCount"),
        totalTokens = usage?.long("totalTokenCount"), cachedInputTokens = usage?.long("cachedContentTokenCount"),
        thoughtTokens = usage?.long("thoughtsTokenCount"), toolUsePromptTokens = usage?.long("toolUsePromptTokenCount"),
      ),
      finishReason = finishReason, providerRequestId = requestId,
      requestDurationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L),
    )

  }

  /**
   * Gemini's current image-generation/editing API is the Interactions endpoint, not
   * GenerateContent. Gallery sends a single stateless user input, explicitly disables storage,
   * and parses model_output image blocks from the completed interaction.
   */
  private suspend fun generateGeminiImageInteraction(
    request: CloudInferenceRequest,
    apiKey: String,
  ): CloudInferenceResult {
    require(request.tools.isEmpty()) {
      "Gemini image generation/editing does not dispatch Gallery agent tools."
    }
    val userIndex = request.messages.indexOfLast { it.role == CloudMessageRole.USER }
    require(userIndex >= 0) { "Gemini image operation requires a user input message." }
    val userMessage = request.messages[userIndex]
    require(userMessage.remoteFileReferences.isEmpty()) {
      "Gemini image operations require inline Gallery image attachments, not remote file handles."
    }
    val attachments = userMessage.attachments
    if (request.operation == CloudOperation.IMAGE_EDITING) {
      require(attachments.isNotEmpty()) { "Gemini image editing requires at least one source image." }
    } else {
      require(attachments.isEmpty()) { "Reference-image operations must use the image-editing capability." }
      require(userMessage.content.isNotBlank()) {
        "Gemini image generation requires a non-empty text prompt."
      }
    }
    require(attachments.size <= MAX_CLOUD_IMAGE_INPUT_COUNT) {
      "Gemini image editing supports at most $MAX_CLOUD_IMAGE_INPUT_COUNT Gallery image inputs."
    }
    require(attachments.all { attachmentModalityForMimeType(it.mimeType) == ModelModality.IMAGE }) {
      "Gemini image editing accepts image attachments only."
    }
    require(attachments.sumOf { it.bytes.size.toLong() } <= MAX_CLOUD_REQUEST_ATTACHMENT_BYTES) {
      "Gemini image input exceeds Gallery's aggregate inline attachment limit."
    }

    val historyText = request.messages.take(userIndex).mapNotNull { message ->
      message.content.takeIf(String::isNotBlank)?.let { content ->
        val role = when (message.role) {
          CloudMessageRole.SYSTEM -> "System"
          CloudMessageRole.USER -> "User"
          CloudMessageRole.ASSISTANT -> "Assistant"
          CloudMessageRole.TOOL -> "Tool result"
        }
        "$role: $content"
      }
    }.joinToString("\n\n")
    val body = buildJsonObject {
      put("model", request.model.id)
      putJsonArray("input") {
        if (historyText.isNotBlank()) {
          add(buildJsonObject {
            put("type", "text")
            put("text", historyText)
          })
        }
        attachments.forEach { attachment ->
          add(buildJsonObject {
            put("type", "image")
            put("mime_type", normalizedCloudMimeType(attachment.mimeType))
            put("data", Base64.getEncoder().encodeToString(attachment.bytes))
          })
        }
        if (userMessage.content.isNotBlank()) {
          add(buildJsonObject {
            put("type", "text")
            put("text", userMessage.content)
          })
        }
      }
      putJsonObject("response_format") {
        put("type", "image")
      }
      // Interactions are intentionally stateless: Gallery owns the conversation history and
      // does not ask Google to retain this image request or its attachments.
      put("store", false)
    }
    val requestBody = body.toString()
    require(requestBody.toByteArray(Charsets.UTF_8).size.toLong() <= MAX_GEMINI_INTERACTIONS_REQUEST_BYTES) {
      "Gemini Interactions request exceeds the documented 20 MiB inline request limit."
    }
    val requestStartedAtNanos = System.nanoTime()
    val response = httpClient.post(GEMINI_INTERACTIONS_ENDPOINT) {
      header("x-goog-api-key", apiKey)
      header("Api-Revision", GEMINI_INTERACTIONS_API_REVISION)
      contentType(ContentType.Application.Json)
      setBody(requestBody)
    }
    val responseText = response.readCloudBodyBounded(
      CloudProvider.GEMINI_DEVELOPER,
      maxBytes = if (response.status.isSuccess()) {
        MAX_CLOUD_IMAGE_RESPONSE_BODY_BYTES
      } else {
        MAX_CLOUD_RESPONSE_BODY_BYTES
      },
    )
    val requestIdHeader = response.headers["x-goog-request-id"]
      ?: response.headers["x-request-id"]
      ?: response.headers["request-id"]
    val durationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
    if (!response.status.isSuccess()) {
      throw CloudProviderException(
        provider = CloudProvider.GEMINI_DEVELOPER,
        statusCode = response.status.value,
        message = geminiInferenceHttpError(response.status.value, responseText),
        retryAfterSeconds = parseCloudRetryAfterSeconds(response.headers["Retry-After"]),
        providerRequestId = requestIdHeader,
        requestDurationMillis = durationMillis,
      )
    }

    val root = parseCloudProviderResponseObject(
      CloudProvider.GEMINI_DEVELOPER,
      responseText,
      requestIdHeader,
      "Gemini Interactions",
    )
    val interaction = root["interaction"] as? JsonObject ?: root
    val requestId = requestIdHeader ?: interaction.string("id")
    val status = interaction.string("status")?.lowercase(Locale.ROOT)
    if (status != null && status != "completed") {
      throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER,
        "Gemini Interactions did not complete successfully.",
        requestId,
      )
    }

    val text = StringBuilder()
    val images = mutableListOf<CloudGeneratedImage>()
    try {
      val steps = interaction["steps"] as? JsonArray ?: JsonArray(emptyList())
      steps.forEach stepLoop@ { stepElement ->
        val step = stepElement as? JsonObject ?: throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER, "Gemini Interactions returned a malformed step.", requestId,
        )
        if (step.string("type") != "model_output") return@stepLoop
        val content = step["content"] as? JsonArray ?: return@stepLoop
        content.forEach blockLoop@ { blockElement ->
          val block = blockElement as? JsonObject ?: throw invalidCloudProviderResponse(
            CloudProvider.GEMINI_DEVELOPER, "Gemini Interactions returned a malformed output block.", requestId,
          )
          if (block["thought"]?.let { it is JsonPrimitive && it.content == "true" } == true) {
            return@blockLoop
          }
          when (block.string("type")) {
            "text" -> block.string("text")?.let { value ->
              if (text.length.toLong() + value.length > MAX_CLOUD_STREAM_TEXT_CHARS) {
                throw invalidCloudProviderResponse(
                  CloudProvider.GEMINI_DEVELOPER, "Gemini image response exceeded Gallery's text limit.", requestId,
                )
              }
              text.append(value)
            }
            "image" -> {
              val image = parseGeminiInteractionImage(block, requestId)
              val nextTotal = images.sumOf { it.sizeBytes.toLong() } + image.sizeBytes
              if (images.size >= MAX_CLOUD_GENERATED_IMAGE_COUNT ||
                nextTotal > MAX_CLOUD_GENERATED_IMAGE_TOTAL_BYTES
              ) {
                image.clear()
                throw invalidCloudProviderResponse(
                  CloudProvider.GEMINI_DEVELOPER, "Gemini image response exceeded Gallery's output limits.", requestId,
                )
              }
              images += image
            }
          }
        }
      }
      if (images.isEmpty()) {
        val outputImage = interaction["output_image"] as? JsonObject
        if (outputImage != null) images += parseGeminiInteractionImage(outputImage, requestId)
      }
      if (text.isEmpty()) {
        val outputText = interaction.string("output_text")
        if (outputText != null) {
          if (outputText.length.toLong() > MAX_CLOUD_STREAM_TEXT_CHARS) {
            throw invalidCloudProviderResponse(
              CloudProvider.GEMINI_DEVELOPER, "Gemini image response exceeded Gallery's text limit.", requestId,
            )
          }
          text.append(outputText)
        }
      }
      if (images.isEmpty()) {
        throw invalidCloudProviderResponse(
          CloudProvider.GEMINI_DEVELOPER,
          "Gemini Interactions completed without returning an image artifact.",
          requestId,
        )
      }
      require(images.size <= MAX_CLOUD_GENERATED_IMAGE_COUNT &&
        images.sumOf { it.sizeBytes.toLong() } <= MAX_CLOUD_GENERATED_IMAGE_TOTAL_BYTES
      ) {
        "Gemini Interactions output exceeded Gallery's image count or aggregate byte limit."
      }
    } catch (failure: Throwable) {
      images.forEach { it.clear() }
      throw failure
    }
    return CloudInferenceResult(
      text = text.toString(),
      images = images,
      finishReason = CloudFinishReason.STOP,
      providerRequestId = requestId,
      requestDurationMillis = durationMillis,
    )
  }

  private fun parseGeminiInteractionImage(
    block: JsonObject,
    requestId: String?,
  ): CloudGeneratedImage {
    val mimeType = block.string("mime_type") ?: block.string("mimeType")
      ?: throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER, "Gemini image output omitted its MIME type.", requestId,
      )
    val encoded = block.string("data")?.takeIf(String::isNotBlank)
      ?: throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER, "Gemini image output omitted its base64 data.", requestId,
      )
    val maxEncodedChars = ((MAX_CLOUD_GENERATED_IMAGE_BYTES.toLong() + 2L) / 3L) * 4L
    if (encoded.length.toLong() > maxEncodedChars) {
      throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER, "Gemini image output exceeded Gallery's per-image encoded limit.", requestId,
      )
    }
    val decoded = try {
      Base64.getDecoder().decode(encoded)
    } catch (_: IllegalArgumentException) {
      throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER, "Gemini returned malformed base64 image data.", requestId,
      )
    }
    return try {
      CloudGeneratedImage.create(decoded, mimeType)
    } catch (_: IllegalArgumentException) {
      throw invalidCloudProviderResponse(
        CloudProvider.GEMINI_DEVELOPER, "Gemini returned an unsupported or malformed image artifact.", requestId,
      )
    } finally {
      decoded.fill(0)
    }
  }
}

@Singleton
class OpenRouterInferenceSource @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
  private val accountEligibilityChecker: CloudRuntimeAccountEligibilityChecker,
) : CloudInferenceSource {
  override fun stream(request: CloudInferenceRequest): Flow<CloudStreamEvent> = flow {
    val apiKey = preflightCloudRequest(request, CloudProvider.OPENROUTER, credentials, accountEligibilityChecker)
    requirePricingAcknowledgement(request)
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
                message.attachments.forEach { attachment -> add(openRouterAttachmentPart(attachment)) }
              }
            }
            (message.providerToolCallId ?: message.toolCallId)?.let { put("tool_call_id", it) }
            message.toolName?.let { put("name", it) }
            if (message.role == CloudMessageRole.ASSISTANT && message.toolCalls.isNotEmpty()) putJsonArray("tool_calls") {
              message.toolCalls.forEach { call -> add(buildJsonObject {
                put("id", call.providerToolCallId ?: call.id); put("type", "function")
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
    val endpoint = cloudOperationEndpoint(
      CloudProvider.OPENROUTER, request.operation, request.model.id, streaming = true,
    ) ?: throw unsupportedCloudOperation(request, CloudProvider.OPENROUTER)
    val requestStartedAtNanos = System.nanoTime()
    val response = httpClient.post(endpoint) {
      header(HttpHeaders.Authorization, "Bearer $apiKey")
      header("HTTP-Referer", "https://github.com/bv9522/gallery")
      header("X-Title", "Google AI Edge Gallery")
      header(HttpHeaders.Accept, "text/event-stream")
      contentType(ContentType.Application.Json)
      setBody(body.toString())
    }
    if (!response.status.isSuccess()) {
      val providerBody = response.readCloudBodyBounded(CloudProvider.OPENROUTER)
      val providerMessage = openRouterProviderErrorMessage(providerBody)
      val providerErrorType = runCatching {
        Json.parseToJsonElement(providerBody) as? JsonObject
      }.getOrNull()?.let { (it["error"] as? JsonObject) ?: it }?.let(::openRouterProviderErrorType)
      throw CloudProviderException(
        provider = CloudProvider.OPENROUTER,
        statusCode = response.status.value,
        message = buildString {
          append("OpenRouter streaming failed (HTTP ${response.status.value}).")
          providerMessage?.let { append(" ").append(it) }
        },
        retryAfterSeconds = parseCloudRetryAfterSeconds(response.headers["Retry-After"]),
        providerRequestId = response.headers["X-Generation-Id"]
          ?: response.headers["x-request-id"] ?: response.headers["request-id"],
        errorKindOverride = openRouterProviderErrorKind(
          response.status.value, providerMessage, providerErrorType,
        ),
        rateLimit = parseOpenRouterRateLimitMetadata(response.headers, providerBody),
        requestDurationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L),
      )
    }
    data class PartialCall(var id: String = "", var name: String = "", val arguments: StringBuilder = StringBuilder())
    val partialCalls = sortedMapOf<Int, PartialCall>()
    val text = StringBuilder()
    var usage = CloudTokenUsage()
    var finishReason = CloudFinishReason.UNKNOWN
    var requestId: String? = response.headers["X-Generation-Id"]
      ?: response.headers["x-request-id"] ?: response.headers["request-id"]
    var sawDone = false
    val data = StringBuilder()
    suspend fun dispatchEvent() {
      if (data.isEmpty()) return
      val payload = data.toString().trim()
      data.clear()
      if (payload == "[DONE]") { sawDone = true; return }
      val root = Json.parseToJsonElement(payload) as? JsonObject
        ?: throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter streamed a non-object event payload.", requestId,
        )
      requestId = requestId ?: root.string("id")
      (root["error"] as? JsonObject)?.let { providerError ->
        val status = providerError["code"]?.let { (it as? JsonPrimitive)?.content?.toIntOrNull() }
        val providerMessage = sanitizedOpenRouterProviderMessage(providerError.string("message"))
        throw CloudProviderException(
          provider = CloudProvider.OPENROUTER,
          statusCode = status,
          message = providerMessage ?: "OpenRouter returned a streaming error event.",
          retryAfterSeconds = parseCloudRetryAfterSeconds(response.headers["Retry-After"]),
          providerRequestId = requestId,
          errorKindOverride = openRouterProviderErrorKind(status, providerMessage, openRouterProviderErrorType(providerError)),
          rateLimit = parseOpenRouterRateLimitMetadata(
            response.headers, buildJsonObject { put("error", providerError) }.toString(),
          ),
          requestDurationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L),
        )
      }
      val rawChoices = root["choices"]
      val choices = rawChoices as? JsonArray
        ?: if (rawChoices == null && root["usage"] != null) JsonArray(emptyList())
        else throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter streamed a malformed choices field.", requestId,
        )
      val rawChoice = choices.firstOrNull()
      val choice = rawChoice as? JsonObject
        ?: if (rawChoice == null) null else throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter streamed a malformed choice.", requestId,
        )
      val choiceError = choice?.get("error") as? JsonObject
      if (choiceError != null) {
        val message = sanitizedOpenRouterProviderMessage(choiceError.string("message"))
          ?: "OpenRouter returned a streaming completion error."
        val status = choiceError["code"]?.let { (it as? JsonPrimitive)?.content?.toIntOrNull() }
        throw CloudProviderException(
          provider = CloudProvider.OPENROUTER,
          statusCode = status,
          message = message,
          retryAfterSeconds = parseCloudRetryAfterSeconds(response.headers["Retry-After"]),
          providerRequestId = requestId,
          errorKindOverride = openRouterProviderErrorKind(status, message, openRouterProviderErrorType(choiceError)),
          rateLimit = parseOpenRouterRateLimitMetadata(
            response.headers, buildJsonObject { put("error", choiceError) }.toString(),
          ),
          requestDurationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L),
        )
      }
      val rawDelta = choice?.get("delta")
      val delta = rawDelta as? JsonObject
        ?: if (rawDelta == null) null else throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter streamed a malformed delta.", requestId,
        )
      val rawContent = delta?.get("content")
      if (rawContent != null && rawContent !is kotlinx.serialization.json.JsonNull &&
        (rawContent !is JsonPrimitive || !rawContent.isString)
      ) throw invalidCloudProviderResponse(
        CloudProvider.OPENROUTER, "OpenRouter streamed non-text content in a text response.", requestId,
      )
      delta?.string("content")?.takeIf { it.isNotEmpty() }?.let {
        if (text.length.toLong() + it.length > MAX_CLOUD_STREAM_TEXT_CHARS) throw invalidCloudProviderResponse(CloudProvider.OPENROUTER, "OpenRouter streamed output exceeded Gallery's 8 MiB text limit.", requestId)
        text.append(it)
        emit(CloudStreamEvent.TextDelta(it))
      }
      val rawFragments = delta?.get("tool_calls")
      val fragments = rawFragments as? JsonArray
        ?: if (rawFragments == null) null else throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter streamed a malformed tool-call list.", requestId,
        )
      fragments.orEmpty().forEach { element ->
        val fragment = element as? JsonObject ?: throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter streamed a malformed tool-call fragment.", requestId,
        )
        val index = fragment.long("index")?.toInt() ?: throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter streamed a tool-call fragment without an index.", requestId,
        )
        val partial = partialCalls.getOrPut(index) { PartialCall() }
        fragment.string("id")?.let { if (partial.id.isBlank()) partial.id = it }
        val rawFunction = fragment["function"]
        val function = rawFunction as? JsonObject
          ?: if (rawFunction == null) null else throw invalidCloudProviderResponse(
            CloudProvider.OPENROUTER, "OpenRouter streamed a malformed function fragment.", requestId,
          )
        function?.string("name")?.let { partial.name += it }
        function?.string("arguments")?.let { partial.arguments.append(it) }
      }
      val rawFinishReason = choice?.get("finish_reason")
      if (rawFinishReason != null && rawFinishReason !is kotlinx.serialization.json.JsonNull) {
        val providerFinishReason = (rawFinishReason as? JsonPrimitive)?.takeIf { it.isString }?.content
          ?: throw invalidCloudProviderResponse(
            CloudProvider.OPENROUTER, "OpenRouter streamed a malformed finish reason.", requestId,
          )
        finishReason = when (providerFinishReason) {
          "stop" -> CloudFinishReason.STOP
          "length" -> CloudFinishReason.LENGTH
          "tool_calls" -> CloudFinishReason.TOOL_CALLS
          "content_filter" -> CloudFinishReason.CONTENT_FILTER
          "error" -> throw invalidCloudProviderResponse(
            CloudProvider.OPENROUTER, "OpenRouter stream ended with an error finish reason but no error details.", requestId,
          )
          else -> throw invalidCloudProviderResponse(
            CloudProvider.OPENROUTER, "OpenRouter streamed an unsupported finish reason.", requestId,
          )
        }
      }
      val usageJson = root["usage"] as? JsonObject
      if (usageJson != null) usage = CloudTokenUsage(
        inputTokens = usageJson.long("prompt_tokens"),
        outputTokens = usageJson.long("completion_tokens"),
        totalTokens = usageJson.long("total_tokens"),
        cachedInputTokens = (usageJson["prompt_tokens_details"] as? JsonObject)
          ?.long("cached_tokens"),
        reasoningTokens = (usageJson["completion_tokens_details"] as? JsonObject)
          ?.long("reasoning_tokens"),
      )
    }
    val channel = response.bodyAsChannel()
    var streamBytes = 0L
    while (true) {
      val line = readCloudSseLine(channel) ?: break
      streamBytes += line.toByteArray(Charsets.UTF_8).size.toLong() + 1L
      if (streamBytes > MAX_CLOUD_STREAM_RESPONSE_BYTES) throw invalidCloudProviderResponse(CloudProvider.OPENROUTER, "Cloud provider stream exceeded Gallery's 16 MiB response limit.", requestId)
      if (line.isEmpty()) dispatchEvent()
      else if (line.startsWith("data:")) {
        appendCloudSseEventData(data, line.removePrefix("data:").trimStart(), CloudProvider.OPENROUTER)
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
      if (partial.name.isBlank()) throw invalidCloudProviderResponse(
        CloudProvider.OPENROUTER, "OpenRouter streamed a tool call without a function name.", requestId,
      )
      val arguments = partial.arguments.toString().ifBlank { "{}" }
      val parsed = runCatching { Json.parseToJsonElement(arguments) }.getOrNull() as? JsonObject
        ?: throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter streamed malformed tool-call arguments.", requestId,
        )
      CloudToolCall(
        id = partial.id.ifBlank { "openrouter-$index" },
        name = partial.name,
        argumentsJson = parsed.toString(),
        providerToolCallId = partial.id.takeIf { it.isNotBlank() },
      )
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
      CloudInferenceResult(
        text.toString(), calls, usage, finishReason, requestId,
        requestDurationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L),
        rateLimit = parseOpenRouterRateLimitMetadata(response.headers),
      )
    ))
  }.normalizeCloudStreamTransportErrors(CloudProvider.OPENROUTER)

  /**
   * OpenRouter's dedicated Images API is a separate transport from Chat Completions. It accepts
   * local references as base64 data URLs and returns bounded base64 image artifacts; Gallery never
   * uploads source images to a public host or downloads provider-generated media from expiring URLs.
   */
  private suspend fun generateOpenRouterImage(
    request: CloudInferenceRequest,
    apiKey: String,
  ): CloudInferenceResult {
    require(request.tools.isEmpty()) {
      "OpenRouter image operations do not dispatch Gallery agent tools."
    }
    val userMessage = request.messages.lastOrNull { it.role == CloudMessageRole.USER }
      ?: throw IllegalArgumentException("OpenRouter image operation requires a user prompt.")
    require(userMessage.remoteFileReferences.isEmpty()) {
      "OpenRouter image operations require inline Gallery image attachments."
    }
    val attachments = userMessage.attachments
    if (request.operation == CloudOperation.IMAGE_EDITING) {
      require(attachments.isNotEmpty()) {
        "OpenRouter image editing requires at least one source image."
      }
    } else {
      require(attachments.isEmpty()) {
        "Reference-image requests must use the image-editing operation."
      }
    }
    val imageApi = runCatching {
      Json.parseToJsonElement(
        request.model.registryMetadata?.providerApiCapabilitiesJson.orEmpty(),
      ) as? JsonObject
    }.getOrNull()?.get("image_api") as? JsonObject
      ?: throw IllegalArgumentException("OpenRouter Images API exact-model endpoint evidence is missing.")
    val modelParameters = (imageApi["supported_parameters"] as? JsonArray)
      ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
      ?.toSet().orEmpty()
    val endpointRecords = (imageApi["provider_endpoints"] as? JsonArray).orEmpty()
    val eligibleProviderTags = endpointRecords.mapNotNull { element ->
      val endpoint = element as? JsonObject ?: return@mapNotNull null
      val inputs = (endpoint["input_modalities"] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
      val outputs = (endpoint["output_modalities"] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
      val parameters = (endpoint["supported_parameters"] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
      val maxReferenceImages = (endpoint["max_reference_images"] as? JsonPrimitive)
        ?.content?.toIntOrNull() ?: 0
      val minReferenceImages = (endpoint["min_reference_images"] as? JsonPrimitive)
        ?.content?.toIntOrNull() ?: 0
      val inputImageRole = (endpoint["input_image_role"] as? JsonPrimitive)
        ?.contentOrNull?.lowercase(Locale.ROOT)
      val inputConstraints = endpoint["image_input_constraints"] as? JsonObject
      val supportedImageFormats = (inputConstraints?.get("formats") as? JsonArray)
        .orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        .map { it.lowercase(Locale.ROOT) }.toSet()
      val maxImageContentBytes = (inputConstraints?.get("max_content_size_bytes") as? JsonPrimitive)
        ?.content?.toLongOrNull()
      val maxTotalImageContentBytes = (inputConstraints?.get("max_total_content_size_bytes") as? JsonPrimitive)
        ?.content?.toLongOrNull()
      val minImageSideLength = (inputConstraints?.get("min_side_length") as? JsonPrimitive)
        ?.content?.toIntOrNull()
      val maxImageSideLength = (inputConstraints?.get("max_side_length") as? JsonPrimitive)
        ?.content?.toIntOrNull()
      val maxImagePixels = (inputConstraints?.get("max_pixels") as? JsonPrimitive)
        ?.content?.toLongOrNull()
      val inputLimitsMatch = request.operation != CloudOperation.IMAGE_EDITING ||
        attachments.all { attachment ->
          val mime = normalizedCloudMimeType(attachment.mimeType)
          val width = attachment.imageWidth
          val height = attachment.imageHeight
          val dimensionsRequired = minImageSideLength != null ||
            maxImageSideLength != null || maxImagePixels != null
          val dimensionsMatch = if (!dimensionsRequired) true else {
            width != null && height != null && width > 0 && height > 0 &&
              (minImageSideLength == null || minOf(width, height) >= minImageSideLength) &&
              (maxImageSideLength == null || maxOf(width, height) <= maxImageSideLength) &&
              (maxImagePixels == null || width.toLong() * height.toLong() <= maxImagePixels)
          }
          (supportedImageFormats.isEmpty() || mime in supportedImageFormats) &&
            (maxImageContentBytes == null || attachment.bytes.size.toLong() <= maxImageContentBytes) &&
            dimensionsMatch
        } && (maxTotalImageContentBytes == null ||
          attachments.sumOf { it.bytes.size.toLong() } <= maxTotalImageContentBytes)
      val supportsOperation = "image" in outputs && inputLimitsMatch && when (request.operation) {
        CloudOperation.IMAGE_EDITING ->
          "image" in inputs && "input_references" in parameters &&
            inputImageRole == "edit" &&
            attachments.size >= minReferenceImages &&
            attachments.size <= maxReferenceImages
        CloudOperation.IMAGE_GENERATION -> "text" in inputs
        else -> false
      }
      if (supportsOperation) {
        (endpoint["provider_tag"] as? JsonPrimitive)?.contentOrNull
          ?.takeIf(String::isNotBlank)
      } else null
    }.distinct()
    require(eligibleProviderTags.isNotEmpty()) {
      "OpenRouter has no provider endpoint with a routable provider_tag for this exact image operation."
    }
    if (request.operation == CloudOperation.IMAGE_EDITING) {
      require("input_references" in modelParameters) {
        "OpenRouter image editing requires exact catalog evidence for input_references."
      }
    }
    require(userMessage.content.isNotBlank()) {
      "OpenRouter image operations require a non-empty text prompt."
    }
    require(attachments.size <= MAX_CLOUD_IMAGE_INPUT_COUNT) {
      "OpenRouter image editing supports at most $MAX_CLOUD_IMAGE_INPUT_COUNT Gallery image inputs."
    }
    require(attachments.all { attachmentModalityForMimeType(it.mimeType) == ModelModality.IMAGE }) {
      "OpenRouter image editing accepts image attachments only."
    }
    require(attachments.sumOf { it.bytes.size.toLong() } <= MAX_CLOUD_REQUEST_ATTACHMENT_BYTES) {
      "OpenRouter image input exceeds Gallery's aggregate inline attachment limit."
    }
    val historyText = request.messages.dropLast(1).mapNotNull { message ->
      message.content.takeIf(String::isNotBlank)?.let { content ->
        val role = when (message.role) {
          CloudMessageRole.SYSTEM -> "System"
          CloudMessageRole.USER -> "User"
          CloudMessageRole.ASSISTANT -> "Assistant"
          CloudMessageRole.TOOL -> "Tool result"
        }
        "$role: $content"
      }
    }.joinToString("\n\n")
    val body = buildJsonObject {
      put("model", request.model.id)
      put("prompt", listOf(historyText, userMessage.content).filter(String::isNotBlank).joinToString("\n\n"))
      put("response_format", "b64_json")
      putJsonObject("provider") {
        putJsonArray("only") {
          eligibleProviderTags.forEach { add(JsonPrimitive(it)) }
        }
      }
      if (attachments.isNotEmpty()) {
        putJsonArray("input_references") {
          attachments.forEach { attachment ->
            val mime = normalizedCloudMimeType(attachment.mimeType)
            val encoded = Base64.getEncoder().encodeToString(attachment.bytes)
            add(buildJsonObject {
              put("type", "image_url")
              putJsonObject("image_url") {
                put("url", "data:$mime;base64,$encoded")
              }
            })
          }
        }
      }
    }
    requirePricingAcknowledgement(request)
    val requestStartedAtNanos = System.nanoTime()
    val response = httpClient.post(OPENROUTER_IMAGES_URL) {
      header(HttpHeaders.Authorization, "Bearer $apiKey")
      header("HTTP-Referer", "https://github.com/bv9522/gallery")
      header("X-Title", "Google AI Edge Gallery")
      contentType(ContentType.Application.Json)
      setBody(body.toString())
    }
    val responseText = response.readCloudBodyBounded(
      CloudProvider.OPENROUTER,
      maxBytes = if (response.status.isSuccess()) {
        MAX_CLOUD_IMAGE_RESPONSE_BODY_BYTES
      } else {
        MAX_CLOUD_RESPONSE_BODY_BYTES
      },
    )
    val requestId = response.headers["X-Generation-Id"]
      ?: response.headers["x-request-id"] ?: response.headers["request-id"]
    val durationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
    if (!response.status.isSuccess()) {
      val providerMessage = openRouterProviderErrorMessage(responseText)
      throw CloudProviderException(
        provider = CloudProvider.OPENROUTER,
        statusCode = response.status.value,
        message = buildString {
          append("OpenRouter Images API failed (HTTP ${response.status.value}).")
          providerMessage?.let { append(" ").append(it) }
        },
        retryAfterSeconds = parseCloudRetryAfterSeconds(response.headers["Retry-After"]),
        providerRequestId = requestId,
        errorKindOverride = openRouterProviderErrorKind(
          response.status.value,
          providerMessage,
          runCatching { Json.parseToJsonElement(responseText) as? JsonObject }
            .getOrNull()?.let { (it["error"] as? JsonObject) ?: it }
            ?.let(::openRouterProviderErrorType),
        ),
        rateLimit = parseOpenRouterRateLimitMetadata(response.headers, responseText),
        requestDurationMillis = durationMillis,
      )
    }
    val root = parseCloudProviderResponseObject(
      CloudProvider.OPENROUTER, responseText, requestId, "OpenRouter Images API",
    )
    val imagesData = root["data"] as? JsonArray
      ?: throw invalidCloudProviderResponse(
        CloudProvider.OPENROUTER, "OpenRouter Images API response omitted its data array.", requestId,
      )
    if (imagesData.isEmpty() || imagesData.size > MAX_CLOUD_GENERATED_IMAGE_COUNT) {
      throw invalidCloudProviderResponse(
        CloudProvider.OPENROUTER, "OpenRouter Images API returned an invalid image count.", requestId,
      )
    }
    val images = mutableListOf<CloudGeneratedImage>()
    try {
      imagesData.forEach { element ->
        val item = element as? JsonObject ?: throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter Images API returned a malformed image entry.", requestId,
        )
        val encoded = item.string("b64_json")?.takeIf(String::isNotBlank)
          ?: throw invalidCloudProviderResponse(
            CloudProvider.OPENROUTER, "OpenRouter Images API did not return inline base64 image data.", requestId,
          )
        val maxEncodedChars = ((MAX_CLOUD_GENERATED_IMAGE_BYTES.toLong() + 2L) / 3L) * 4L
        if (encoded.length.toLong() > maxEncodedChars) {
          throw invalidCloudProviderResponse(
            CloudProvider.OPENROUTER, "OpenRouter image output exceeded Gallery's per-image limit.", requestId,
          )
        }
        val decoded = try {
          Base64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
          throw invalidCloudProviderResponse(
            CloudProvider.OPENROUTER, "OpenRouter returned malformed base64 image data.", requestId,
          )
        }
        val image = try {
          val mimeType = item.string("media_type") ?: item.string("mime_type")
            ?: throw IllegalArgumentException("OpenRouter image output omitted its media type.")
          CloudGeneratedImage.create(decoded, mimeType)
        } catch (_: IllegalArgumentException) {
          throw invalidCloudProviderResponse(
            CloudProvider.OPENROUTER, "OpenRouter returned an unsupported or malformed image artifact.", requestId,
          )
        } finally {
          decoded.fill(0)
        }
        val nextTotal = images.sumOf { it.sizeBytes.toLong() } + image.sizeBytes
        if (nextTotal > MAX_CLOUD_GENERATED_IMAGE_TOTAL_BYTES) {
          image.clear()
          throw invalidCloudProviderResponse(
            CloudProvider.OPENROUTER, "OpenRouter image output exceeded Gallery's aggregate byte limit.", requestId,
          )
        }
        images += image
      }
      val usage = root["usage"] as? JsonObject
      return CloudInferenceResult(
        text = "",
        usage = CloudTokenUsage(
          inputTokens = usage?.long("prompt_tokens"),
          outputTokens = usage?.long("completion_tokens"),
          totalTokens = usage?.long("total_tokens"),
        ),
        finishReason = CloudFinishReason.STOP,
        providerRequestId = requestId ?: root.string("id"),
        requestDurationMillis = durationMillis,
        rateLimit = parseOpenRouterRateLimitMetadata(response.headers),
        images = images,
      )
    } catch (failure: Throwable) {
      images.forEach { it.clear() }
      throw failure
    }
  }

  override suspend fun generate(request: CloudInferenceRequest): CloudInferenceResult {
    require(!request.stream) { "Use the OpenRouter non-streaming adapter for a generation request." }
    val apiKey = preflightCloudRequest(request, CloudProvider.OPENROUTER, credentials, accountEligibilityChecker)
    if (request.operation == CloudOperation.IMAGE_GENERATION ||
      request.operation == CloudOperation.IMAGE_EDITING
    ) {
      return generateOpenRouterImage(request, apiKey)
    }
    requirePricingAcknowledgement(request)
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
                message.attachments.forEach { attachment -> add(openRouterAttachmentPart(attachment)) }
              }
            }
            (message.providerToolCallId ?: message.toolCallId)?.let { put("tool_call_id", it) }
            message.toolName?.let { put("name", it) }
            if (message.role == CloudMessageRole.ASSISTANT && message.toolCalls.isNotEmpty()) {
              putJsonArray("tool_calls") {
                message.toolCalls.forEach { call ->
                  add(buildJsonObject {
                    put("id", call.providerToolCallId ?: call.id)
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
    val endpoint = cloudOperationEndpoint(
      CloudProvider.OPENROUTER, request.operation, request.model.id, streaming = false,
    ) ?: throw unsupportedCloudOperation(request, CloudProvider.OPENROUTER)
    val requestStartedAtNanos = System.nanoTime()
    val response = httpClient.post(endpoint) {
      header(HttpHeaders.Authorization, "Bearer $apiKey")
      header("HTTP-Referer", "https://github.com/bv9522/gallery")
      header("X-Title", "Google AI Edge Gallery")
      contentType(ContentType.Application.Json)
      setBody(body.toString())
    }
    val responseText = response.readCloudBodyBounded(CloudProvider.OPENROUTER)
    if (!response.status.isSuccess()) {
      val providerMessage = openRouterProviderErrorMessage(responseText)
      throw CloudProviderException(
        provider = CloudProvider.OPENROUTER,
        statusCode = response.status.value,
        message = buildString {
          append("OpenRouter inference failed (HTTP ${response.status.value}).")
          providerMessage?.let { append(" ").append(it) }
        },
        retryAfterSeconds = parseCloudRetryAfterSeconds(response.headers["Retry-After"]),
        providerRequestId = response.headers["X-Generation-Id"]
          ?: response.headers["x-request-id"] ?: response.headers["request-id"],
        errorKindOverride = openRouterProviderErrorKind(
          response.status.value, providerMessage,
          runCatching { Json.parseToJsonElement(responseText) as? JsonObject }.getOrNull()
            ?.let { (it["error"] as? JsonObject) ?: it }?.let(::openRouterProviderErrorType),
        ),
        rateLimit = parseOpenRouterRateLimitMetadata(response.headers, responseText),
        requestDurationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L),
      )
    }
    val headerRequestId = response.headers["X-Generation-Id"]
      ?: response.headers["x-request-id"] ?: response.headers["request-id"]
    val root = parseCloudProviderResponseObject(
      CloudProvider.OPENROUTER, responseText, headerRequestId, "OpenRouter",
    )
    val requestId = headerRequestId ?: root.string("id")
    val providerError = root["error"] as? JsonObject
    if (providerError != null) {
      val message = sanitizedOpenRouterProviderMessage(providerError.string("message"))
        ?: "OpenRouter returned a provider error."
      val status = providerError["code"]?.let { (it as? JsonPrimitive)?.content?.toIntOrNull() }
      throw CloudProviderException(
        provider = CloudProvider.OPENROUTER, statusCode = status, message = message,
        providerRequestId = requestId ?: root.string("id"),
        errorKindOverride = openRouterProviderErrorKind(status, message, openRouterProviderErrorType(providerError)),
        rateLimit = parseOpenRouterRateLimitMetadata(
          response.headers, buildJsonObject { put("error", providerError) }.toString(),
        ),
        requestDurationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L),
      )
    }
    val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
      ?: throw invalidCloudProviderResponse(CloudProvider.OPENROUTER, "OpenRouter returned no completion choice.", requestId)
    val choiceError = choice["error"] as? JsonObject
    if (choiceError != null || choice.string("finish_reason") == "error") {
      val error = choiceError ?: JsonObject(emptyMap())
      val errorMessage = sanitizedOpenRouterProviderMessage(error.string("message"))
        ?: "OpenRouter reported a completion error."
      val status = error["code"]?.let { (it as? JsonPrimitive)?.content?.toIntOrNull() }
      throw CloudProviderException(
        provider = CloudProvider.OPENROUTER, statusCode = status, message = errorMessage,
        providerRequestId = requestId ?: root.string("id"),
        errorKindOverride = openRouterProviderErrorKind(status, errorMessage, openRouterProviderErrorType(error)),
        rateLimit = parseOpenRouterRateLimitMetadata(
          response.headers, buildJsonObject { put("error", error) }.toString(),
        ),
        requestDurationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L),
      )
    }
    val message = choice["message"] as? JsonObject
      ?: throw invalidCloudProviderResponse(CloudProvider.OPENROUTER, "OpenRouter completion contained no message object.", requestId)
    val toolCalls = mutableListOf<CloudToolCall>()
    val rawCalls = message["tool_calls"]
    if (rawCalls != null) {
      val calls = rawCalls as? JsonArray ?: throw invalidCloudProviderResponse(
        CloudProvider.OPENROUTER, "OpenRouter returned a malformed tool-call list.", requestId,
      )
      calls.forEach { element ->
        val call = element as? JsonObject ?: throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter returned a malformed tool call.", requestId,
        )
        val function = call["function"] as? JsonObject ?: throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter returned a tool call without a function object.", requestId,
        )
        val name = function.string("name")?.takeIf { it.isNotBlank() }
          ?: throw invalidCloudProviderResponse(CloudProvider.OPENROUTER, "OpenRouter returned a tool call without a function name.", requestId)
        val argsText = function.string("arguments")
          ?: throw invalidCloudProviderResponse(CloudProvider.OPENROUTER, "OpenRouter returned a tool call without arguments.", requestId)
        val args = runCatching { Json.parseToJsonElement(argsText) }.getOrNull() as? JsonObject
          ?: throw invalidCloudProviderResponse(CloudProvider.OPENROUTER, "OpenRouter returned malformed tool-call arguments.", requestId)
        toolCalls += CloudToolCall(
          id = call.string("id") ?: name, name = name, argumentsJson = args.toString(),
          providerToolCallId = call.string("id"),
        )
      }
    }
    val finishReason = when (choice.string("finish_reason")) {
      "stop" -> CloudFinishReason.STOP
      "length" -> CloudFinishReason.LENGTH
      "tool_calls", "function_call" -> CloudFinishReason.TOOL_CALLS
      "content_filter" -> CloudFinishReason.CONTENT_FILTER
      else -> throw invalidCloudProviderResponse(CloudProvider.OPENROUTER, "OpenRouter returned no recognized terminal finish reason.", requestId)
    }
    if (toolCalls.isNotEmpty() && finishReason == CloudFinishReason.STOP) throw invalidCloudProviderResponse(
      CloudProvider.OPENROUTER, "OpenRouter returned tool calls with a non-tool terminal reason.", requestId,
    )
    val usage = root["usage"] as? JsonObject
    return CloudInferenceResult(
      text = openRouterMessageText(message, requestId),
      toolCalls = toolCalls,
      usage = CloudTokenUsage(
        inputTokens = usage?.long("prompt_tokens"), outputTokens = usage?.long("completion_tokens"),
        totalTokens = usage?.long("total_tokens"),
        cachedInputTokens = (usage?.get("prompt_tokens_details") as? JsonObject)?.long("cached_tokens"),
        reasoningTokens = (usage?.get("completion_tokens_details") as? JsonObject)?.long("reasoning_tokens"),
      ),
      finishReason = if (toolCalls.isNotEmpty()) CloudFinishReason.TOOL_CALLS else finishReason,
      providerRequestId = requestId ?: root.string("id"),
      requestDurationMillis = ((System.nanoTime() - requestStartedAtNanos) / 1_000_000L).coerceAtLeast(0L),
      rateLimit = parseOpenRouterRateLimitMetadata(response.headers),
    )
  }
}

private fun openRouterMessageText(message: JsonObject, requestId: String?): String {
  val content = message["content"] ?: return ""
  if (content is kotlinx.serialization.json.JsonNull) return ""
  if (content is JsonPrimitive) {
    if (!content.isString) throw invalidCloudProviderResponse(
      CloudProvider.OPENROUTER, "OpenRouter returned non-text message content.", requestId,
    )
    if (content.content.length > MAX_CLOUD_STREAM_TEXT_CHARS) throw invalidCloudProviderResponse(
      CloudProvider.OPENROUTER, "OpenRouter response exceeded Gallery's 8 MiB text limit.", requestId,
    )
    return content.content
  }
  if (content is JsonArray) {
    return buildString {
      content.forEach { element ->
        val part = element as? JsonObject ?: throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter returned a malformed message content block.", requestId,
        )
        val type = part.string("type")
        if (type != "text") throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter returned an unsupported non-text output block '$type'.", requestId,
        )
        val text = part["text"] as? JsonPrimitive
        if (text == null || !text.isString) throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter returned a text block without string text.", requestId,
        )
        if (length.toLong() + text.content.length > MAX_CLOUD_STREAM_TEXT_CHARS) throw invalidCloudProviderResponse(
          CloudProvider.OPENROUTER, "OpenRouter response exceeded Gallery's 8 MiB text limit.", requestId,
        )
        append(text.content)
      }
    }
  }
  throw invalidCloudProviderResponse(
    CloudProvider.OPENROUTER, "OpenRouter returned an unsupported message content shape.", requestId,
  )
}

private fun openRouterAudioFormat(mimeType: String): String? =
  when (normalizedCloudMimeType(mimeType)) {
    "audio/wav", "audio/x-wav" -> "wav"
    "audio/mpeg", "audio/mp3" -> "mp3"
    "audio/mp4", "audio/x-m4a" -> "m4a"
    "audio/aac" -> "aac"
    "audio/ogg" -> "ogg"
    "audio/flac" -> "flac"
    "audio/aiff", "audio/x-aiff" -> "aiff"
    else -> null
  }

private fun openRouterSupportsAttachmentMime(mimeType: String): Boolean {
  val normalized = normalizedCloudMimeType(mimeType)
  return when {
    normalized.startsWith("image/") -> OPENROUTER_FILE_CONSTRAINTS.acceptsMimeType(normalized)
    // OpenRouter documents native video input on its Responses API (input_video). Gallery's
    // current OpenRouter transport is Chat Completions, so video is rejected until that adapter
    // and its distinct event/response lifecycle are implemented.
    normalized.startsWith("video/") -> false
    normalized.startsWith("audio/") -> openRouterAudioFormat(normalized) != null
    normalized == "application/pdf" -> true
    else -> false
  }
}

private fun openRouterAttachmentPart(attachment: CloudChatAttachment): JsonObject {
  val mimeType = normalizedCloudMimeType(attachment.mimeType)
  return when {
    mimeType.startsWith("image/") -> {
      val encoded = java.util.Base64.getEncoder().encodeToString(attachment.bytes)
      buildJsonObject {
        put("type", "image_url")
        putJsonObject("image_url") {
          put("url", "data:$mimeType;base64,$encoded")
        }
      }
    }
    mimeType.startsWith("audio/") -> {
      val encoded = java.util.Base64.getEncoder().encodeToString(attachment.bytes)
      buildJsonObject {
        put("type", "input_audio")
        putJsonObject("input_audio") {
          put("data", encoded)
          put("format", openRouterAudioFormat(mimeType)
            ?: error("OpenRouter audio MIME type passed preflight without a format mapping."))
        }
      }
    }
    mimeType == "application/pdf" -> openRouterPdfPart(attachment)
    else -> error("OpenRouter attachment MIME type passed preflight without a serializer.")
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

private fun cloudOperationRejection(
  provider: CloudProvider,
  explanation: String,
): CloudProviderException = CloudProviderException(
  provider = provider,
  statusCode = null,
  message = explanation,
  errorKindOverride = when {
    explanation.startsWith("Configure a valid") -> CloudProviderErrorKind.AUTHENTICATION
    explanation.startsWith("Account access") -> CloudProviderErrorKind.PERMISSION
    else -> CloudProviderErrorKind.INVALID_REQUEST
  },
)

private const val MAX_CLOUD_IMAGE_INPUT_COUNT = 10
private val SUPPORTED_CLOUD_IMAGE_MIME_TYPES = setOf(
  "image/jpeg",
  "image/png",
  "image/webp",
  "image/gif",
)

private fun supportsCloudImageMimeType(mimeType: String): Boolean =
  normalizedCloudMimeType(mimeType) in SUPPORTED_CLOUD_IMAGE_MIME_TYPES

private suspend fun preflightCloudRequest(
  request: CloudInferenceRequest,
  adapterProvider: CloudProvider,
  credentials: CloudCredentialStore,
  accountEligibilityChecker: CloudRuntimeAccountEligibilityChecker,
): String {
  val misplacedAttachment = request.messages.firstOrNull { message ->
    (message.attachments.isNotEmpty() || message.remoteFileReferences.isNotEmpty()) &&
      message.role != CloudMessageRole.USER
  }
  if (misplacedAttachment != null) {
    throw CloudProviderException(
      provider = adapterProvider,
      statusCode = null,
      message = "Cloud attachments and remote file references must be supplied in user messages. No request was sent.",
      errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
    )
  }
  val attachments = request.messages.flatMap { it.attachments }
  val remoteFiles = request.messages.flatMap { it.remoteFileReferences }
  if (request.operation == CloudOperation.IMAGE_UNDERSTANDING) {
    val imageInputCount = attachments.count {
      attachmentModalityForMimeType(it.mimeType) == ModelModality.IMAGE
    } + remoteFiles.count {
      attachmentModalityForMimeType(it.mimeType) == ModelModality.IMAGE
    }
    if (imageInputCount !in 1..MAX_CLOUD_IMAGE_INPUT_COUNT) {
      throw CloudProviderException(
        provider = adapterProvider,
        statusCode = null,
        message = "Image understanding requires between 1 and $MAX_CLOUD_IMAGE_INPUT_COUNT image inputs. No request was sent.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
      )
    }
  }
  val fileConstraints = when (adapterProvider) {
    CloudProvider.GEMINI_DEVELOPER -> GEMINI_FILE_CONSTRAINTS
    CloudProvider.OPENROUTER -> OPENROUTER_FILE_CONSTRAINTS
  }
  remoteFiles.forEach { file ->
    if (request.operation == CloudOperation.IMAGE_UNDERSTANDING &&
      attachmentModalityForMimeType(file.mimeType) == ModelModality.IMAGE &&
      !supportsCloudImageMimeType(file.mimeType)
    ) {
      throw CloudProviderException(
        provider = adapterProvider, statusCode = null,
        message = "Ask Image supports JPEG, PNG, WebP, and GIF image files; received '${normalizedCloudMimeType(file.mimeType)}'. No request was sent.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
      )
    }
    if (file.provider != adapterProvider || !fileConstraints.capabilities.directModelInputReference) {
      throw CloudProviderException(
        provider = adapterProvider, statusCode = null,
        message = "This provider's stored file handle cannot be attached directly to this model inference API. No request was sent.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
      )
    }
    if (file.state != CloudRemoteFileState.ACTIVE || file.uri.isNullOrBlank()) {
      throw CloudProviderException(
        provider = adapterProvider, statusCode = null,
        message = "The remote file is not active or does not expose a model-input URI. No request was sent.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
      )
    }
    val parsedFileUri = file.uri?.let { runCatching { URI(it) }.getOrNull() }
    if (adapterProvider == CloudProvider.GEMINI_DEVELOPER &&
      (!Regex("^files/[A-Za-z0-9_-]{1,128}$").matches(file.id) ||
        parsedFileUri?.scheme != "https" ||
        parsedFileUri?.host != "generativelanguage.googleapis.com" ||
        (parsedFileUri?.port != -1 && parsedFileUri?.port != 443) ||
        parsedFileUri?.path != "/v1beta/${file.id}" ||
        parsedFileUri?.userInfo != null ||
        parsedFileUri?.query != null ||
        parsedFileUri?.fragment != null)
    ) {
      throw CloudProviderException(
        provider = adapterProvider, statusCode = null,
        message = "The Gemini remote file URI does not match its provider file resource. No request was sent.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
      )
    }
    if (file.expiresAtEpochMillis?.let { it <= System.currentTimeMillis() } == true) {
      throw CloudProviderException(
        provider = adapterProvider, statusCode = null,
        message = "The remote file has expired. Upload the local source again before inference. No request was sent.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
      )
    }
    if (file.sizeBytes > fileConstraints.maxFileBytes ||
      !fileConstraints.acceptsMimeType(file.mimeType) ||
      attachmentModalityForMimeType(file.mimeType) == null
    ) {
      throw CloudProviderException(
        provider = adapterProvider, statusCode = null,
        message = "The remote file's size or MIME type is not accepted by this provider Files API. No request was sent.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
      )
    }
  }
  attachments.forEach { attachment ->
    if (request.operation == CloudOperation.IMAGE_UNDERSTANDING &&
      !supportsCloudImageMimeType(attachment.mimeType)
    ) {
      throw CloudProviderException(
        provider = adapterProvider, statusCode = null,
        message = "Ask Image supports JPEG, PNG, WebP, and GIF image attachments; received '${normalizedCloudMimeType(attachment.mimeType)}'. No request was sent.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
      )
    }
    if (attachmentModalityForMimeType(attachment.mimeType) == null) {
      throw CloudProviderException(
        provider = adapterProvider, statusCode = null,
        message = "Unsupported cloud attachment MIME type '${attachment.mimeType}'. No request was sent.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
      )
    }
    if (adapterProvider == CloudProvider.OPENROUTER && !openRouterSupportsAttachmentMime(attachment.mimeType)) {
      throw CloudProviderException(
        provider = adapterProvider, statusCode = null,
        message = "OpenRouter Chat Completions does not support attachment MIME type '${normalizedCloudMimeType(attachment.mimeType)}' in this adapter. No request was sent.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
      )
    }
  }
  // The 24 MiB cap protects inline request bodies only. Provider-hosted file references
  // are URI handles, not bytes in this request; enforce their separate provider file limits above.
  val aggregateAttachmentBytes = attachments.sumOf { it.bytes.size.toLong() }
  if (aggregateAttachmentBytes > MAX_CLOUD_REQUEST_ATTACHMENT_BYTES) {
    throw CloudProviderException(adapterProvider, 413, "Combined cloud attachments exceed Gallery's 24 MiB per-request limit.", errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST)
  }
  val actualInputs = (
    attachments.mapNotNull { attachmentModalityForMimeType(it.mimeType) } +
      remoteFiles.mapNotNull { attachmentModalityForMimeType(it.mimeType) }
    ).toSet()
  val expectedInput = request.operation.inputModality
  if (actualInputs.any { it != expectedInput } ||
    (expectedInput != null && expectedInput !in actualInputs)
  ) {
    val supplied = actualInputs.joinToString { it.name.lowercase() }.ifEmpty { "no" }
    throw CloudProviderException(
      provider = adapterProvider, statusCode = null,
      message = "${request.operation.label()} requires matching ${expectedInput?.name?.lowercase() ?: "text-only"} input; received $supplied attachment modality. Select a matching verified operation and attachment. No request was sent.",
      errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
    )
  }
  val apiKey = credentials.getApiKey(adapterProvider)
  val credentialCurrent = apiKey != null &&
    isCloudCatalogCredentialCurrent(apiKey, credentials.getApiKey(adapterProvider))
  val preAccountAccess = CloudOperationAccess(
    credential = if (credentialCurrent) CapabilitySupport.SUPPORTED else CapabilitySupport.UNKNOWN,
    // Resolve all technical, adapter, credential, consent, and cost checks before a live lookup.
    accountEligibility = CapabilitySupport.SUPPORTED,
    consent = if (request.consentGranted) CapabilitySupport.SUPPORTED else CapabilitySupport.UNKNOWN,
  )
  val preAccountDecision = CloudOperationResolver.resolve(
    model = request.model,
    operation = request.operation,
    adapterProvider = adapterProvider,
    access = preAccountAccess,
    paidOrUnknownAcknowledged = request.paidOrUnknownAcknowledged,
  )
  if (preAccountDecision is CloudOperationResolution.Rejected) {
    throw cloudOperationRejection(adapterProvider, preAccountDecision.explanation)
  }
  val accountEligibility = if (!credentialCurrent) {
    CapabilitySupport.UNKNOWN
  } else {
    accountEligibilityChecker.check(adapterProvider, request.model.id, apiKey!!, request.operation)
  }
  val credentialStillCurrent = apiKey != null &&
    isCloudCatalogCredentialCurrent(apiKey, credentials.getApiKey(adapterProvider))
  val decision = CloudOperationResolver.resolve(
    model = request.model,
    operation = request.operation,
    adapterProvider = adapterProvider,
    access = CloudOperationAccess(
      credential = if (credentialStillCurrent) CapabilitySupport.SUPPORTED else CapabilitySupport.UNKNOWN,
      accountEligibility = accountEligibility,
      consent = if (request.consentGranted) CapabilitySupport.SUPPORTED else CapabilitySupport.UNKNOWN,
    ),
    paidOrUnknownAcknowledged = request.paidOrUnknownAcknowledged,
  )
  if (decision is CloudOperationResolution.Rejected) {
    throw cloudOperationRejection(adapterProvider, decision.explanation)
  }
  return apiKey ?: throw CloudProviderException(
    provider = adapterProvider,
    statusCode = null,
    message = "Configure a valid ${adapterProvider.name} credential before sending this request.",
    errorKindOverride = CloudProviderErrorKind.AUTHENTICATION,
  )
}

private fun unsupportedCloudOperation(
  request: CloudInferenceRequest,
  provider: CloudProvider,
): CloudProviderException = CloudProviderException(
  provider = provider,
  statusCode = null,
  message = "Gallery has no executable ${provider.name} adapter for ${request.operation.label()} on '${request.model.id}'. No request was sent.",
  errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
)

internal fun requirePricingAcknowledgement(
  request: CloudInferenceRequest,
  nowEpochMillis: Long = System.currentTimeMillis(),
) {
  val currentPricing = request.model.currentAt(nowEpochMillis).pricing
  if (currentPricing.classification != PricingClass.FREE &&
    !request.paidOrUnknownAcknowledged
  ) {
    throw IllegalStateException(
      "First-use cost acknowledgement is required for ${currentPricing.classification} models."
    )
  }
}

private fun geminiFinishReason(
  reason: String?,
  hasToolCalls: Boolean,
  requestId: String?,
): CloudFinishReason = when {
  reason == "STOP" -> if (hasToolCalls) CloudFinishReason.TOOL_CALLS else CloudFinishReason.STOP
  reason == "MAX_TOKENS" -> CloudFinishReason.LENGTH
  reason != null && reason in GEMINI_CONTENT_FILTER_FINISH_REASONS -> CloudFinishReason.CONTENT_FILTER
  reason == "PUP_LIMITED_DISABLED" -> throw CloudProviderException(
    provider = CloudProvider.GEMINI_DEVELOPER,
    statusCode = null,
    message = "Gemini rejected the request because the account is limited or disabled.",
    providerRequestId = requestId,
    errorKindOverride = CloudProviderErrorKind.PERMISSION,
  )
  else -> throw invalidCloudProviderResponse(
    CloudProvider.GEMINI_DEVELOPER, "Gemini returned an unrecognized or incomplete terminal finish reason.", requestId,
  )
}

private fun parseCloudProviderResponseObject(provider: CloudProvider, body: String, requestId: String?, providerLabel: String): JsonObject =
  runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
    ?: throw invalidCloudProviderResponse(provider, "$providerLabel returned malformed JSON.", requestId)

private fun invalidCloudProviderResponse(provider: CloudProvider, message: String, requestId: String?): CloudProviderException =
  CloudProviderException(
    provider = provider, statusCode = null, message = message, providerRequestId = requestId,
    errorKindOverride = CloudProviderErrorKind.UNKNOWN,
  )

private fun JsonObject.string(name: String): String? =
  (this[name] as? JsonPrimitive)?.content

private fun JsonObject.long(name: String): Long? =
  (this[name] as? JsonPrimitive)?.content?.toLongOrNull()


private fun geminiInferenceHttpError(status: Int, providerBody: String): String {
  if (status == 503) {
    return "Gemini is temporarily unavailable (HTTP 503). Try again in a moment or select another model."
  }
  val safeDiagnostic = sanitizedGemini400Diagnostic(providerBody)
  return buildString {
    append("Gemini inference failed (HTTP $status).")
    if (safeDiagnostic != null) append(" ").append(safeDiagnostic)
    else if (status == 400) append(" Provider details were omitted to protect request data.")
  }
}

/** Only translate a known schema-field diagnostic into a constant, non-sensitive message. */
internal fun sanitizedGemini400Diagnostic(providerBody: String): String? {
  val message = runCatching {
    val root = Json.parseToJsonElement(providerBody) as? JsonObject
    val error = root?.get("error") as? JsonObject
    (error?.get("message") as? JsonPrimitive)?.content
  }.getOrNull() ?: return null
  val unsupportedField = Regex(
    "Unknown name\\s+[\\\"']additionalProperties[\\\"']\\s+at\\s+[\\\"'][A-Za-z0-9_.\\[\\]]+[\\\"']:\\s*Cannot find field\\.?",
  )
  return if (unsupportedField.containsMatchIn(message)) {
    "Gemini rejected the additionalProperties field in a tool parameter schema; the constraint is omitted from provider declarations."
  } else null
}

/** Gemini's FunctionDeclaration Schema is narrower than Gallery's local execution schema. */
internal fun geminiFunctionParametersSchema(jsonSchema: String): JsonElement =
  stripGeminiUnsupportedSchemaFields(Json.parseToJsonElement(jsonSchema))

private fun stripGeminiUnsupportedSchemaFields(schema: JsonElement): JsonElement {
  fun sanitizeSchema(element: JsonElement): JsonElement = when (element) {
    is JsonObject -> buildJsonObject {
      element.forEach { (key, value) ->
        if (key == "additionalProperties") return@forEach
        val projected = when (key) {
          "properties", "patternProperties", "definitions", "\$defs", "dependentSchemas" ->
            (value as? JsonObject)?.let { schemas ->
              buildJsonObject { schemas.forEach { (name, nested) -> put(name, sanitizeSchema(nested)) } }
            } ?: value
          "items", "additionalItems", "contains", "propertyNames", "not", "if", "then", "else",
          "contentSchema" -> when (value) {
            is JsonObject -> sanitizeSchema(value)
            is JsonArray -> JsonArray(value.map(::sanitizeSchema))
            else -> value
          }
          "prefixItems", "allOf", "anyOf", "oneOf" ->
            (value as? JsonArray)?.let { JsonArray(it.map(::sanitizeSchema)) } ?: value
          "dependencies" -> (value as? JsonObject)?.let { dependencies ->
            buildJsonObject {
              dependencies.forEach { (name, dependency) ->
                put(name, if (dependency is JsonObject) sanitizeSchema(dependency) else dependency)
              }
            }
          } ?: value
          else -> value
        }
        put(key, projected)
      }
    }
    else -> element
  }
  return sanitizeSchema(schema)
}

private fun Flow<CloudStreamEvent>.normalizeCloudStreamTransportErrors(
  provider: CloudProvider,
): Flow<CloudStreamEvent> = catch { failure ->
  when {
    failure is CancellationException -> throw failure
    failure is CloudProviderException -> throw failure
    failure.isCloudStreamTransportFailure() -> {
      throw CloudProviderException(
        provider = provider, statusCode = null,
        // Exception messages may contain request URLs or implementation details. Keep the
        // user-facing diagnostic categorical; never surface request content or transport internals.
        message = "Cloud streaming network transport failed. Check connectivity and retry.",
        errorKindOverride = CloudProviderErrorKind.NETWORK,
      )
    }
    failure is kotlinx.serialization.SerializationException -> {
      throw invalidCloudProviderResponse(provider, "Cloud provider returned a malformed streaming response.", null)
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


private fun mergeGeminiStreamCallParts(
  existing: JsonObject,
  fragment: JsonObject,
): JsonObject {
  val existingCall = existing["functionCall"] as? JsonObject
  val fragmentCall = fragment["functionCall"] as? JsonObject
  if (existingCall == null) return fragment
  if (fragmentCall == null) return existing
  val merged = existing.toMutableMap()
  val mergedCall = existingCall.toMutableMap()
  fragmentCall.forEach { (key, value) ->
    if (key == "args") {
      val priorArgs = mergedCall[key] as? JsonObject
      val nextArgs = value as? JsonObject
      mergedCall[key] = if (priorArgs != null && nextArgs != null) {
        mergeCloudJsonObjects(priorArgs, nextArgs)
      } else value
    } else {
      val prior = mergedCall[key]
      require(prior == null || prior == value) {
        "Gemini stream changed function-call metadata while assembling a response."
      }
      mergedCall[key] = value
    }
  }
  merged["functionCall"] = JsonObject(mergedCall)
  fragment.forEach { (key, value) ->
    if (key == "thoughtSignature") {
      val priorSignature = (merged[key] as? JsonPrimitive)?.content
      val nextSignature = (value as? JsonPrimitive)?.content
      require(priorSignature == null || nextSignature == null || priorSignature == nextSignature) {
        "Gemini stream returned conflicting thought signatures for one function-call part."
      }
      if (priorSignature == null) merged[key] = value
    } else if (key != "functionCall") {
      val prior = merged[key]
      require(prior == null || prior == value) {
        "Gemini stream changed part metadata while assembling a response."
      }
      merged[key] = value
    }
  }
  return JsonObject(merged)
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



/**
 * Gemini requires every parallel function response from one model step to be returned together
 * in a single user Content object, in the same order as the corresponding function calls.
 * Keep adjacent tool results grouped; do not interleave them with assistant call parts.
 */
internal fun geminiContents(messages: List<CloudChatMessage>, modelId: String): JsonArray {
  val conversation = messages.filter { it.role != CloudMessageRole.SYSTEM }
  return buildJsonArray {
    var index = 0
    while (index < conversation.size) {
      val message = conversation[index]
      if (message.role == CloudMessageRole.TOOL) {
        add(buildJsonObject {
          put("role", "user")
          putJsonArray("parts") {
            while (index < conversation.size && conversation[index].role == CloudMessageRole.TOOL) {
              val toolResult = conversation[index++]
              add(buildJsonObject {
                put(
                  "functionResponse",
                  geminiFunctionResponsePayload(
                    name = toolResult.toolName ?: "tool",
                    callId = toolResult.providerToolCallId,
                    content = toolResult.content,
                  ),
                )
              })
            }
          }
        })
      } else {
        add(buildJsonObject {
          put("role", if (message.role == CloudMessageRole.ASSISTANT) "model" else "user")
          putJsonArray("parts") {
            if (message.content.isNotEmpty()) add(buildJsonObject { put("text", message.content) })
            message.attachments.forEach { attachment ->
              add(buildJsonObject {
                putJsonObject("inlineData") {
                  put("mimeType", normalizedCloudMimeType(attachment.mimeType))
                  put("data", java.util.Base64.getEncoder().encodeToString(attachment.bytes))
                }
              })
            }
            message.remoteFileReferences.forEach { file ->
              add(buildJsonObject {
                putJsonObject("fileData") {
                  put("mimeType", normalizedCloudMimeType(file.mimeType))
                  put("fileUri", requireNotNull(file.uri))
                }
              })
            }
            if (message.role == CloudMessageRole.ASSISTANT) {
              validateGeminiFunctionCallSignatureBatch(modelId, message.toolCalls)
              message.toolCalls.forEach { call ->
                add(geminiAssistantFunctionCallPart(call, modelId))
              }
            }
          }
        })
        index++
      }
    }
  }
}

/**
 * Replays the provider's original function-call part where available. Legacy history can be
 * reconstructed only for models that do not require a signature; signatures are never invented.
 */
internal fun geminiAssistantFunctionCallPart(call: CloudToolCall, modelId: String): JsonObject {
  val original = call.providerCallPartJson?.let { encoded ->
    runCatching { Json.parseToJsonElement(encoded) as? JsonObject }.getOrNull()
      ?: error("Saved Gemini function-call part is malformed; refusing to fabricate a replacement.")
  }
  if (original != null) {
    val functionCall = original["functionCall"] as? JsonObject
      ?: error("Saved Gemini part does not contain a functionCall.")
    require(functionCall.string("name") == call.name) {
      "Saved Gemini function-call name does not match the retained call."
    }
    val rawArguments = functionCall["args"]
      ?: error("Saved Gemini function-call part is missing arguments.")
    require(runCatching { Json.parseToJsonElement(call.argumentsJson) }.getOrNull() == rawArguments) {
      "Saved Gemini function-call arguments do not match the retained call."
    }
    require(functionCall.string("id") == call.providerToolCallId) {
      "Saved Gemini function-call ID does not match the retained provider ID."
    }
    return original
  }
  require(!geminiRequiresFunctionCallSignature(modelId)) {
    "Gemini $modelId requires the original thought-signed function-call part; it cannot be reconstructed."
  }
  val arguments = runCatching { Json.parseToJsonElement(call.argumentsJson) }.getOrNull()
    ?: error("Saved Gemini function-call arguments are malformed.")
  return buildJsonObject {
    putJsonObject("functionCall") {
      put("name", call.name)
      call.providerToolCallId?.let { put("id", it) }
      put("args", arguments)
    }
  }
}

internal fun validateGeminiFunctionCallSignatureBatch(modelId: String, calls: List<CloudToolCall>) {
  if (calls.isEmpty() || !geminiRequiresFunctionCallSignature(modelId)) return
  val firstPart = calls.first().providerCallPartJson?.let { encoded ->
    runCatching { Json.parseToJsonElement(encoded) as? JsonObject }.getOrNull()
  }
  require(firstPart?.get("functionCall") is JsonObject) {
    "Gemini $modelId returned a malformed function-call part; no tool was dispatched."
  }
  require(!firstPart.string("thoughtSignature").isNullOrBlank()) {
    "Gemini $modelId returned a function call without its required thought signature; no tool was dispatched."
  }
}

private fun geminiRequiresFunctionCallSignature(modelId: String): Boolean =
  modelId.startsWith("gemini-3", ignoreCase = true)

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

private const val MAX_CLOUD_RESPONSE_BODY_BYTES = 16L * 1024L * 1024L
private const val MAX_CLOUD_IMAGE_RESPONSE_BODY_BYTES = 36L * 1024L * 1024L
private const val MAX_GEMINI_INTERACTIONS_REQUEST_BYTES = 20L * 1024L * 1024L
private const val GEMINI_INTERACTIONS_API_REVISION = "2026-05-20"
private const val GEMINI_INTERACTIONS_ENDPOINT =
  "https://generativelanguage.googleapis.com/v1beta/interactions"

internal suspend fun HttpResponse.readCloudBodyBounded(
  provider: CloudProvider,
  maxBytes: Long = MAX_CLOUD_RESPONSE_BODY_BYTES,
): String {
  val channel = bodyAsChannel(); val output = ByteArrayOutputStream(); val buffer = ByteArray(8192); var total = 0L
  while (true) { val count = channel.readAvailable(buffer, 0, buffer.size); if (count < 0) break; if (count == 0) continue
    total += count
    if (total > maxBytes) throw CloudProviderException(provider, 413, "Cloud provider response exceeded Gallery's ${maxBytes / (1024L * 1024L)} MiB response limit.", errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST)
    output.write(buffer, 0, count)
  }
  return output.toByteArray().toString(Charsets.UTF_8)
}
internal fun appendCloudSseEventData(data: StringBuilder, fragment: String, provider: CloudProvider) {
  val currentBytes = data.toString().toByteArray(Charsets.UTF_8).size.toLong()
  val fragmentBytes = fragment.toByteArray(Charsets.UTF_8).size.toLong()
  val separatorBytes = if (data.isEmpty()) 0L else 1L
  if (currentBytes + separatorBytes + fragmentBytes > MAX_CLOUD_SSE_EVENT_BYTES) {
    throw CloudProviderException(
      provider, 413, "Cloud provider SSE event exceeded Gallery's 1 MiB event limit.",
      errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
    )
  }
  if (data.isNotEmpty()) data.append('\n')
  data.append(fragment)
}
internal const val CLOUD_STREAM_IDLE_TIMEOUT_MILLIS = 120_000L
internal const val MAX_CLOUD_REQUEST_ATTACHMENT_BYTES = 24L * 1024L * 1024L
internal const val MAX_CLOUD_SSE_LINE_BYTES = 64 * 1024
internal const val MAX_CLOUD_SSE_EVENT_BYTES = 1024 * 1024
internal const val MAX_CLOUD_STREAM_TEXT_CHARS = 8 * 1024 * 1024
internal const val MAX_CLOUD_STREAM_RESPONSE_BYTES = 16L * 1024L * 1024L

internal suspend fun readCloudSseLine(
  channel: ByteReadChannel,
  idleTimeoutMillis: Long = CLOUD_STREAM_IDLE_TIMEOUT_MILLIS,
): String? =
  try {
    withTimeout(idleTimeoutMillis) {
      channel.readUTF8Line(MAX_CLOUD_SSE_LINE_BYTES)
    }
  } catch (timeout: TimeoutCancellationException) {
    throw IOException("Cloud provider stream was idle for too long.", timeout)
  }

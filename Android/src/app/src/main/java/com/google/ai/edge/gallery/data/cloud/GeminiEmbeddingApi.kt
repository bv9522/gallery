/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingCapabilities
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingItem
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingNormalization
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingProvider
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingRequest
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingResult
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingSpaceIdentity
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingVector
import com.google.ai.edge.gallery.services.semanticretrieval.EmbedPart
import java.io.IOException
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody

import io.ktor.http.ContentType
import io.ktor.http.isSuccess
import io.ktor.http.contentType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

const val GEMINI_EMBEDDING_2_MODEL_ID = "gemini-embedding-2"
const val GEMINI_EMBEDDING_2_OUTPUT_DIMENSIONS = 768

/**
 * Gemini Embedding 2 uses the existing Gemini model catalog. Exact model identity and the
 * provider-reported embedContent method are required before Gallery can create this adapter.
 */
@Singleton
class GeminiEmbeddingProviderFactory @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) {
  fun create(model: CloudModel): EmbeddingProvider {
    require(model.provider == CloudProvider.GEMINI_DEVELOPER) {
      "Gemini embeddings require a Gemini Developer API model."
    }
    require(model.id == GEMINI_EMBEDDING_2_MODEL_ID) {
      "Gallery currently implements the stable Gemini Embedding 2 model only."
    }
    require(model.generationMethodsReported &&
      "embedContent" in model.supportedGenerationMethods
    ) {
      "The selected Gemini model does not have exact catalog evidence for embedContent."
    }
    return GeminiEmbeddingProvider(httpClient, credentials, model.id)
  }
}

private class GeminiEmbeddingProvider(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
  private val modelId: String,
) : EmbeddingProvider {
  override val space = EmbeddingSpaceIdentity(
    providerId = "gemini",
    modelId = modelId,
    modelVersion = null,
    dimensions = GEMINI_EMBEDDING_2_OUTPUT_DIMENSIONS,
    taskType = "semantic_retrieval",
    normalization = EmbeddingNormalization.L2,
    preprocessingVersion = "gemini-embedding-2-multimodal-v1",
    configurationFingerprint = "gemini-embedding-2-default-output-dimensions",
    modalityProfile = "text-image-audio-video-mixed-v1",
  )

  override val capabilities = EmbeddingCapabilities(
    inputModalities = setOf(
      EmbeddingModality.TEXT,
      EmbeddingModality.IMAGE,
      EmbeddingModality.AUDIO,
      EmbeddingModality.VIDEO,
    ),
    supportsMixedModalities = true,
    supportsBatchRequests = true,
    maxImagesPerItem = 6,
    maxAudioDurationSecondsPerItem = 180,
    maxVideoDurationSecondsPerItem = 120,
    maxInlineRequestBytes = GEMINI_EMBEDDING_2_MAX_INLINE_REQUEST_BYTES.toLong(),
  )

  override suspend fun embed(request: EmbeddingRequest): EmbeddingResult {
    currentCoroutineContext().ensureActive()
    require(request.items.size in 1..MAX_CLOUD_EMBEDDING_BATCH_ITEMS) { "Gallery limits Gemini embedding batches to 32 items per request." }
    val apiKey = credentials.getApiKey(CloudProvider.GEMINI_DEVELOPER)
      ?: throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 401, "Gemini API key is not configured.",
      )
    val rawMediaBytes = request.items.sumOf { item ->
      item.parts.sumOf { part ->
        when (part) {
          is EmbedPart.Text -> 0L
          is EmbedPart.Image -> part.imageData.size.toLong()
          is EmbedPart.RemoteImageUrl -> 0L
          is EmbedPart.Audio -> part.pcm.size.toLong() * 2L + 44L
          is EmbedPart.Video -> part.videoData.size.toLong()
        }
      }
    }
    require(rawMediaBytes <= GEMINI_EMBEDDING_2_MAX_INLINE_REQUEST_BYTES.toLong()) {
      "Gemini inline embedding media cannot exceed 20 MB before encoding; larger media requires the deferred Files API embedding handoff."
    }
    val body = buildRequestBody(request)
    val bodyText = body.toString()
    require(bodyText.toByteArray(StandardCharsets.UTF_8).size <= GEMINI_EMBEDDING_2_MAX_INLINE_REQUEST_BYTES) {
      "Gemini inline embedding requests cannot exceed 20 MB; larger media requires the deferred Files API embedding handoff."
    }
    val startedAt = System.nanoTime()
    var responseBody: String? = null
    var responseRequestId: String? = null
    var attempt = 0
    while (responseBody == null) {
      attempt++
      currentCoroutineContext().ensureActive()
      val response = try {
        httpClient.post(
          "https://generativelanguage.googleapis.com/v1beta/models/$modelId:batchEmbedContents",
        ) {
          contentType(ContentType.Application.Json)
          header("x-goog-api-key", apiKey)
          setBody(bodyText)
        }
      } catch (failure: CancellationException) {
        throw failure
      } catch (failure: Throwable) {
        if (attempt < GEMINI_EMBEDDING_MAX_ATTEMPTS && failure.isRetryableGeminiEmbeddingNetworkFailure()) {
          delay(GEMINI_EMBEDDING_RETRY_DELAY_MILLIS)
          continue
        }
        throw CloudProviderException(
          CloudProvider.GEMINI_DEVELOPER,
          null,
          "Gemini embedding request failed before a response was received.",
          errorKindOverride = CloudProviderErrorKind.NETWORK,
          requestDurationMillis = elapsedMillis(startedAt),
        )
      }

      responseRequestId = response.headers["x-goog-request-id"] ?: response.headers["x-request-id"]
      val body = try {
        response.readBoundedCloudResponseText(CloudProvider.GEMINI_DEVELOPER)
      } catch (failure: CancellationException) {
        throw failure
      } catch (failure: Throwable) {
        if (attempt < GEMINI_EMBEDDING_MAX_ATTEMPTS && failure.isRetryableGeminiEmbeddingNetworkFailure()) {
          delay(GEMINI_EMBEDDING_RETRY_DELAY_MILLIS)
          continue
        }
        throw CloudProviderException(
          CloudProvider.GEMINI_DEVELOPER,
          null,
          "Gemini embedding response could not be read completely.",
          errorKindOverride = CloudProviderErrorKind.NETWORK,
          providerRequestId = responseRequestId,
          requestDurationMillis = elapsedMillis(startedAt),
        )
      }
      if (!response.status.isSuccess()) {
        val retryAfterHeader = response.headers["Retry-After"]
        val retryAfter = retryAfterHeader?.toLongOrNull()
        val retryableServerFailure = response.status.value in 500..599
        val retryDelayAllowed = when {
          retryAfterHeader == null -> true
          retryAfter == null -> false
          else -> retryAfter <= GEMINI_EMBEDDING_MAX_RETRY_AFTER_SECONDS
        }
        if (attempt < GEMINI_EMBEDDING_MAX_ATTEMPTS && retryableServerFailure && retryDelayAllowed) {
          delay((retryAfter ?: GEMINI_EMBEDDING_RETRY_DELAY_SECONDS)
            .coerceIn(0L, GEMINI_EMBEDDING_MAX_RETRY_AFTER_SECONDS) * 1_000L)
          continue
        }
        throw CloudProviderException(
          CloudProvider.GEMINI_DEVELOPER,
          response.status.value,
          "Gemini embedding request returned HTTP ${response.status.value}.",
          retryAfterSeconds = retryAfter,
          providerRequestId = responseRequestId,
          requestDurationMillis = elapsedMillis(startedAt),
        )
      }
      responseBody = body
    }
    val duration = elapsedMillis(startedAt)
    currentCoroutineContext().ensureActive()
    val root = try {
      Json.parseToJsonElement(checkNotNull(responseBody)) as? JsonObject
    } catch (failure: Throwable) {
      null
    } ?: throw malformedGeminiEmbeddingResponse(duration)
    val embeddings = root["embeddings"] as? JsonArray
      ?: throw malformedGeminiEmbeddingResponse(duration)
    if (embeddings.size != request.items.size) {
      throw malformedGeminiEmbeddingResponse(duration)
    }
    val vectors = embeddings.mapIndexed { index, element ->
      val values = (element as? JsonObject)?.get("values") as? JsonArray
        ?: throw malformedGeminiEmbeddingResponse(duration)
      if (values.size != GEMINI_EMBEDDING_2_OUTPUT_DIMENSIONS) {
        throw malformedGeminiEmbeddingResponse(duration)
      }
      val floats = values.map { value ->
        val primitive = value as? JsonPrimitive
        if (primitive == null || primitive.isString) {
          throw malformedGeminiEmbeddingResponse(duration)
        }
        val number = primitive.contentOrNull?.toFloatOrNull()
          ?: throw malformedGeminiEmbeddingResponse(duration)
        if (!number.isFinite()) throw malformedGeminiEmbeddingResponse(duration)
        number
      }.toFloatArray()
      EmbeddingVector(index, floats)
    }
    currentCoroutineContext().ensureActive()
    return EmbeddingResult(space, vectors, duration)
  }

  private fun buildRequestBody(request: EmbeddingRequest): JsonObject = buildJsonObject {
    put("requests", buildJsonArray {
      request.items.forEach { item ->
        add(buildJsonObject {
          put("model", "models/$modelId")
          put("content", buildJsonObject {
            put("parts", buildJsonArray {
              require(item.parts.isNotEmpty()) { "Gemini embedding item must contain at least one part." }
              val imageCount = item.parts.count { it is EmbedPart.Image }
              val audioDurationSeconds = item.parts.filterIsInstance<EmbedPart.Audio>()
                .sumOf { it.pcm.size.toDouble() / it.sampleRateHz }
              val videoDurationMillis = item.parts.filterIsInstance<EmbedPart.Video>()
                .sumOf { it.durationMillis }
              require(videoDurationMillis <= GEMINI_EMBEDDING_2_MAX_VIDEO_MILLIS) {
                "Gemini Embedding 2 video input cannot exceed 120 seconds per item."
              }
              require(audioDurationSeconds <= GEMINI_EMBEDDING_2_MAX_AUDIO_SECONDS) {
                "Gemini Embedding 2 audio input cannot exceed 180 seconds per item."
              }
              require(imageCount <= GEMINI_EMBEDDING_2_MAX_IMAGES_PER_ITEM) {
                "Gemini Embedding 2 accepts at most six images in one embedding item."
              }
              item.parts.forEach { part ->
                when (part) {
                  is EmbedPart.Text -> {
                    require(part.text.isNotBlank()) { "Embedding text input cannot be blank." }
                    add(buildJsonObject { put("text", part.text) })
                  }
                  is EmbedPart.Image -> {
                    val mimeType = geminiImageMimeType(part.imageData)
                    add(buildJsonObject {
                      put("inlineData", buildJsonObject {
                        put("mimeType", mimeType)
                        put("data", Base64.getEncoder().encodeToString(part.imageData))
                      })
                    })
                  }
                  is EmbedPart.RemoteImageUrl ->
                    throw IllegalArgumentException(
                      "Gemini Embedding 2 Gallery adapter requires local image bytes, not remote image URLs.",
                    )
                  is EmbedPart.Audio -> {
                    require(part.pcm.isNotEmpty()) { "Gemini audio embedding input cannot be empty." }
                    require(part.sampleRateHz in 8_000..192_000) {
                      "Gemini PCM audio sample rate must be between 8 kHz and 192 kHz."
                    }
                    val wav = pcm16MonoToWav(part.pcm, part.sampleRateHz)
                    add(buildJsonObject {
                      put("inlineData", buildJsonObject {
                        put("mimeType", "audio/wav")
                        put("data", Base64.getEncoder().encodeToString(wav))
                      })
                    })
                  }
                  is EmbedPart.Video -> {
                    require(part.videoData.isNotEmpty()) { "Gemini video embedding input cannot be empty." }
                    require(part.durationMillis > 0L) { "Gemini video duration must be positive." }
                    val mimeType = part.mimeType.trim().lowercase()
                    require(mimeType == "video/mp4" || mimeType == "video/quicktime") {
                      "Gemini Embedding 2 video input supports MP4 and MOV only."
                    }
                    add(buildJsonObject {
                      put("inlineData", buildJsonObject {
                        put("mimeType", mimeType)
                        put("data", Base64.getEncoder().encodeToString(part.videoData))
                      })
                    })
                  }
                }
              }
            })
          })
          put("embedContentConfig", buildJsonObject {
            put("outputDimensionality", GEMINI_EMBEDDING_2_OUTPUT_DIMENSIONS)
            put("autoTruncate", false)
          })
        })
      }
    })
  }

  private fun malformedGeminiEmbeddingResponse(duration: Long) = CloudProviderException(
    CloudProvider.GEMINI_DEVELOPER,
    null,
    "Gemini embedding response was missing vectors or contained invalid dimensions/values.",
    errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
    requestDurationMillis = duration,
  )

  private fun elapsedMillis(startedAtNanos: Long): Long =
    ((System.nanoTime() - startedAtNanos) / 1_000_000L).coerceAtLeast(0L)
}

private const val GEMINI_EMBEDDING_MAX_ATTEMPTS = 2
private const val GEMINI_EMBEDDING_RETRY_DELAY_MILLIS = 1_000L
private const val GEMINI_EMBEDDING_RETRY_DELAY_SECONDS = 1L
private const val GEMINI_EMBEDDING_MAX_RETRY_AFTER_SECONDS = 60L
private const val GEMINI_EMBEDDING_2_MAX_IMAGES_PER_ITEM = 6
private const val GEMINI_EMBEDDING_2_MAX_AUDIO_SECONDS = 180.0
private const val GEMINI_EMBEDDING_2_MAX_VIDEO_MILLIS = 120_000L
private const val GEMINI_EMBEDDING_2_MAX_INLINE_REQUEST_BYTES = 20_000_000

private fun Throwable.isRetryableGeminiEmbeddingNetworkFailure(): Boolean {
  var current: Throwable? = this
  while (current != null) {
    if (current is IOException) return true
    if (current.javaClass.simpleName in setOf(
        "ConnectTimeoutException",
        "HttpRequestTimeoutException",
        "SocketTimeoutException",
      )
    ) return true
    current = current.cause
  }
  return false
}

private fun geminiImageMimeType(bytes: ByteArray): String {
  require(bytes.isNotEmpty()) { "Gemini image embedding input cannot be empty." }
  val isPng = bytes.size >= 8 &&
    bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
    bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
    bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
    bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
  if (isPng) return "image/png"
  val isJpeg = bytes.size >= 3 &&
    bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
  require(isJpeg) { "Gemini Embedding 2 image input supports PNG and JPEG only." }
  return "image/jpeg"
}

private fun pcm16MonoToWav(pcm: ShortArray, sampleRateHz: Int): ByteArray {
  require(pcm.isNotEmpty()) { "Gemini audio embedding input cannot be empty." }
  require(sampleRateHz in 8_000..192_000) {
    "Gemini PCM audio sample rate must be between 8 kHz and 192 kHz."
  }
  val dataSize = Math.multiplyExact(pcm.size, 2)
  val byteRate = sampleRateHz.toLong() * 2L
  require(byteRate <= 0xFFFF_FFFFL) { "Audio sample rate is outside the WAV format range." }
  val buffer = ByteBuffer.allocate(Math.addExact(44, dataSize)).order(ByteOrder.LITTLE_ENDIAN)
  buffer.put("RIFF".toByteArray(StandardCharsets.US_ASCII))
  buffer.putInt(36 + dataSize)
  buffer.put("WAVE".toByteArray(StandardCharsets.US_ASCII))
  buffer.put("fmt ".toByteArray(StandardCharsets.US_ASCII))
  buffer.putInt(16)
  buffer.putShort(1.toShort())
  buffer.putShort(1.toShort())
  buffer.putInt(sampleRateHz)
  buffer.putInt(byteRate.toInt())
  buffer.putShort(2.toShort())
  buffer.putShort(16.toShort())
  buffer.put("data".toByteArray(StandardCharsets.US_ASCII))
  buffer.putInt(dataSize)
  pcm.forEach(buffer::putShort)
  return buffer.array()
}

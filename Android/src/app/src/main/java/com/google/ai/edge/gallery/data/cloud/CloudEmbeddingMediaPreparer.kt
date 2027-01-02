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

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.WorkerThread
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Describes the local-to-provider conversion performed before a Gemini embedding request. */
data class CloudEmbeddingPreparedMedia(
  val input: CloudEmbeddingInputPart.InlineMedia,
  val sourceMimeType: String,
  val wasTranscoded: Boolean,
)

/**
 * Prepares Android content URIs for Gemini Embedding 2's documented inline media contract.
 *
 * This is deliberately separate from the provider serializer: Android knows how to decode local
 * media, while the provider adapter knows which normalized MIME types and metadata it accepts.
 * Callers must provide a request-size ceiling appropriate to their transport budget.
 */
class CloudEmbeddingMediaPreparer(private val context: Context) {
  private val resolver = context.contentResolver

  /**
   * Keeps JPEG/PNG bytes unchanged. HEIC/HEIF still images are decoded by Android and re-encoded
   * as JPEG; the source URI/file is never modified. Animated HEIF sequences are not supported by
   * this single-image embedding contract.
   */
  @WorkerThread
  fun prepareImage(uri: Uri, maxInlineBytes: Int): CloudEmbeddingPreparedMedia {
    require(maxInlineBytes > 0) { "The inline media byte limit must be positive." }
    val sourceMime = resolver.getType(uri)?.lowercase()
      ?: uri.lastPathSegment?.substringAfterLast('.', "")?.let { extension ->
        when (extension.lowercase()) {
          "heic" -> "image/heic"
          "heif" -> "image/heif"
          "jpg", "jpeg" -> "image/jpeg"
          "png" -> "image/png"
          else -> null
        }
      }
      ?: throw IllegalArgumentException("Gallery could not determine the image format.")

    val normalized = when (sourceMime) {
      "image/jpeg", "image/png" -> {
        val bytes = readBounded(uri, maxInlineBytes)
        CloudEmbeddingPreparedMedia(
          CloudEmbeddingInputPart.InlineMedia(sourceMime, bytes),
          sourceMime,
          wasTranscoded = false,
        )
      }
      "image/heic", "image/heif" -> {
        val source = ImageDecoder.createSource(resolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
          decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        try {
          val output = BoundedByteArrayOutputStream(maxInlineBytes)
          val compressed = bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output)
          if (!compressed) throw IOException("Android could not encode the HEIC image as JPEG.")
          val bytes = output.toByteArray()
          require(bytes.size <= maxInlineBytes) {
            "The converted image exceeds the configured inline media size limit."
          }
          CloudEmbeddingPreparedMedia(
            CloudEmbeddingInputPart.InlineMedia("image/jpeg", bytes),
            sourceMime,
            wasTranscoded = true,
          )
        } finally {
          bitmap.recycle()
        }
      }
      else -> throw IllegalArgumentException(
        "Gemini Embedding 2 accepts PNG/JPEG images; Gallery can transcode HEIC/HEIF to JPEG."
      )
    }
    return normalized
  }

  /**
   * Accepts MP4 containers only, reads duration and the actual video-track codec from Android's
   * media parsers, then packages the original MP4 bytes without re-encoding.
   */
  @WorkerThread
  fun prepareMp4Video(uri: Uri, maxInlineBytes: Int): CloudEmbeddingPreparedMedia {
    require(maxInlineBytes > 0) { "The inline media byte limit must be positive." }
    val declaredMime = resolver.getType(uri)?.lowercase()
    val extension = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase()
    require(declaredMime == "video/mp4" || (declaredMime == null && extension == "mp4")) {
      "This preparation path accepts MP4 files only."
    }

    val extractor = MediaExtractor()
    val trackMetadata = try {
      extractor.setDataSource(context, uri, null)
      (0 until extractor.trackCount).asSequence()
        .map { extractor.getTrackFormat(it) }
        .firstNotNullOfOrNull { format ->
          val mime = format.getString(MediaFormat.KEY_MIME) ?: return@firstNotNullOfOrNull null
          if (!mime.startsWith("video/")) return@firstNotNullOfOrNull null
          val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
            format.getLong(MediaFormat.KEY_DURATION)
          } else null
          mime to durationUs
        }
    } finally {
      extractor.release()
    } ?: throw IllegalArgumentException(
      "Gallery could not find a readable video track in this MP4."
    )

    val codec = normalizeGeminiEmbeddingVideoCodec(trackMetadata.first)
      ?: throw IllegalArgumentException(
        "Gemini Embedding 2 does not document support for this MP4 video codec."
      )
    val durationMillis = readDurationMillis(uri) ?: trackMetadata.second
      ?.takeIf { it > 0L }?.div(1_000L)
      ?: throw IllegalArgumentException("Gallery could not verify the MP4 video duration.")
    require(durationMillis <= 120_000L) {
      "Gemini Embedding 2 accepts video inputs up to 120 seconds."
    }

    val bytes = readBounded(uri, maxInlineBytes)
    return CloudEmbeddingPreparedMedia(
      input = CloudEmbeddingInputPart.InlineMedia(
        mimeType = "video/mp4",
        bytes = bytes,
        durationMillis = durationMillis,
        videoCodec = codec,
      ),
      sourceMimeType = declaredMime ?: "video/mp4",
      wasTranscoded = false,
    )
  }

  /**
   * Passes through a PDF after obtaining its page count from Android's PDF renderer.
   * Gemini Embedding 2 accepts one PDF with at most six pages.
   */
  @WorkerThread
  fun preparePdf(uri: Uri, maxInlineBytes: Int): CloudEmbeddingPreparedMedia {
    require(maxInlineBytes > 0) { "The inline media byte limit must be positive." }
    val mime = resolver.getType(uri)?.lowercase()
    val extension = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase()
    require(mime == "application/pdf" || (mime == null && extension == "pdf")) {
      "This preparation path accepts PDF files only."
    }
    val pageCount = resolver.openFileDescriptor(uri, "r")?.use { descriptor ->
      PdfRenderer(descriptor).use { renderer -> renderer.pageCount }
    } ?: throw IOException("Gallery could not open the selected PDF.")
    require(pageCount in 1..6) {
      "Gemini Embedding 2 accepts PDF inputs with one to six pages."
    }
    val bytes = readBounded(uri, maxInlineBytes)
    return CloudEmbeddingPreparedMedia(
      input = CloudEmbeddingInputPart.InlineMedia(
        mimeType = "application/pdf",
        bytes = bytes,
        pageCount = pageCount,
      ),
      sourceMimeType = mime ?: "application/pdf",
      wasTranscoded = false,
    )
  }

  /**
   * Passes through MP3/WAV audio and attaches duration read from Android's media metadata parser.
   */
  @WorkerThread
  fun prepareAudio(uri: Uri, maxInlineBytes: Int): CloudEmbeddingPreparedMedia {
    require(maxInlineBytes > 0) { "The inline media byte limit must be positive." }
    val sourceMime = resolver.getType(uri)?.lowercase()
    val extension = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase()
    val mime = normalizeGeminiEmbeddingAudioMime(sourceMime, extension)
      ?: throw IllegalArgumentException("Gemini Embedding 2 audio input supports MP3/WAV only.")
    val durationMillis = readDurationMillis(uri)
      ?: throw IllegalArgumentException("Gallery could not verify the audio duration.")
    require(durationMillis <= 180_000L) {
      "Gemini Embedding 2 accepts audio inputs up to 180 seconds."
    }
    val bytes = readBounded(uri, maxInlineBytes)
    return CloudEmbeddingPreparedMedia(
      input = CloudEmbeddingInputPart.InlineMedia(
        mimeType = mime,
        bytes = bytes,
        durationMillis = durationMillis,
      ),
      sourceMimeType = sourceMime ?: mime,
      wasTranscoded = false,
    )
  }

  private fun readDurationMillis(uri: Uri): Long? {
    val retriever = MediaMetadataRetriever()
    return try {
      retriever.setDataSource(context, uri)
      retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        ?.takeIf { it > 0L }
    } catch (_: Exception) {
      null
    } finally {
      retriever.release()
    }
  }

  private fun readBounded(uri: Uri, maxBytes: Int): ByteArray {
    val input = resolver.openInputStream(uri)
      ?: throw IOException("Gallery could not open the selected media.")
    input.use { stream ->
      val output = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
      val buffer = ByteArray(32 * 1024)
      var total = 0L
      while (true) {
        val count = stream.read(buffer)
        if (count < 0) break
        total += count.toLong()
        require(total <= maxBytes.toLong()) {
          "The selected media exceeds the configured inline media size limit."
        }
        output.write(buffer, 0, count)
      }
      return output.toByteArray()
    }
  }
}

/** Maps Android MediaExtractor MIME identifiers to Gemini's documented codec names. */
internal fun normalizeGeminiEmbeddingVideoCodec(trackMime: String): String? =
  when (trackMime.lowercase()) {
    "video/avc" -> "H264"
    "video/hevc" -> "H265"
    "video/av01" -> "AV1"
    "video/x-vnd.on2.vp9", "video/vp9" -> "VP9"
    else -> null
  }

/** Normalizes common Android MIME/extension variants to Gemini's documented audio containers. */
internal fun normalizeGeminiEmbeddingAudioMime(sourceMime: String?, extension: String?): String? {
  return when {
    sourceMime.equals("audio/mpeg", true) || sourceMime.equals("audio/mp3", true) ||
      extension.equals("mp3", true) -> "audio/mpeg"
    sourceMime.equals("audio/wav", true) || sourceMime.equals("audio/x-wav", true) ||
      extension.equals("wav", true) -> "audio/wav"
    else -> null
  }
}

/** Prevents a transcoded image from growing beyond the caller's inline payload budget. */
private class BoundedByteArrayOutputStream(private val maxBytes: Int) : ByteArrayOutputStream() {
  override fun write(value: Int) {
    if (size() >= maxBytes) {
      throw IOException("The converted image exceeds the configured inline media size limit.")
    }
    super.write(value)
  }

  override fun write(buffer: ByteArray, offset: Int, length: Int) {
    if (length < 0 || size().toLong() + length.toLong() > maxBytes.toLong()) {
      throw IOException("The converted image exceeds the configured inline media size limit.")
    }
    super.write(buffer, offset, length)
  }
}

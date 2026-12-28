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

package com.google.ai.edge.gallery.services.semanticretrieval

/**
 * Sample rate, in Hz, expected by the embedding model's mel spectrogram frontend.
 *
 * The frontend is fixed at 16 kHz mono with a 320 sample frame and a 160 sample hop, so audio from
 * any other source rate has to be downmixed and resampled before it is embedded.
 */
const val AUDIO_SAMPLE_RATE_HZ = 16_000

/**
 * One element of an ordered multimodal embedding request.
 *
 * Parts preserve source order. Provider adapters own modality serialization and any provider-
 * specific aggregation behavior; Local providers may reject modalities they do not implement.
 */
sealed interface EmbedPart {
  /** A text span, such as the `"00:03"` timestamp that precedes an interleaved frame. */
  data class Text(val text: String) : EmbedPart

  /** An encoded still image, in a format the embedder can decode (e.g. JPEG). */
  class Image(val imageData: ByteArray) : EmbedPart {
    override fun equals(other: Any?): Boolean =
      this === other || (other is Image && imageData.contentEquals(other.imageData))

    override fun hashCode(): Int = imageData.contentHashCode()

    override fun toString(): String = "Image(${imageData.size} bytes)"
  }

  /**
   * An already-hosted image reference for providers whose documented API accepts image URLs.
   * This is deliberately distinct from [Image]: Gallery must never upload or host local media
   * implicitly just to turn bytes into a URL. Host checks reject obvious local names and literal
   * IP addresses; they cannot prove where an arbitrary public hostname resolves.
   */
  class RemoteImageUrl(val url: String) : EmbedPart {
    init {
      val parsed = runCatching { java.net.URI(url) }.getOrElse {
        throw IllegalArgumentException("Remote embedding image URL is malformed.", it)
      }
      val host = parsed.host?.lowercase()
      val normalizedHost = host?.trimEnd('.')
      require(parsed.scheme.equals("https", ignoreCase = true) &&
        !normalizedHost.isNullOrBlank() && parsed.userInfo == null
      ) {
        "Remote embedding images require an HTTPS URL with a host and no embedded credentials."
      }
      val numericAddressHost = normalizedHost.matches(
        Regex("(?:0x[0-9a-f]+|[0-9]+)(?:\\.(?:0x[0-9a-f]+|[0-9]+))*", RegexOption.IGNORE_CASE),
      )
      require(normalizedHost != "localhost" && !normalizedHost.endsWith(".localhost") &&
        !normalizedHost.endsWith(".local") && !normalizedHost.endsWith(".internal") &&
        !numericAddressHost && ':' !in normalizedHost
      ) {
        "Remote embedding image URLs cannot use localhost, local/internal suffixes, or IP-literal hosts."
      }
      require(url.length <= 8_192) { "Remote embedding image URL is too long." }
    }

    override fun equals(other: Any?): Boolean =
      this === other || (other is RemoteImageUrl && url == other.url)

    override fun hashCode(): Int = url.hashCode()

    // Signed query parameters may contain access credentials; never echo them in logs.
    override fun toString(): String = "RemoteImageUrl(HTTPS URL)"
  }

  /** A short encoded video clip with its source MIME type and measured duration. */
  class Video(
    val videoData: ByteArray,
    val mimeType: String,
    val durationMillis: Long,
  ) : EmbedPart {
    init {
      require(videoData.isNotEmpty()) { "Video part requires encoded video bytes." }
      require(mimeType.isNotBlank()) { "Video part requires a MIME type." }
      require(durationMillis > 0L) { "Video duration must be positive." }
    }

    override fun equals(other: Any?): Boolean =
      this === other || (other is Video &&
        mimeType == other.mimeType &&
        durationMillis == other.durationMillis &&
        videoData.contentEquals(other.videoData))

    override fun hashCode(): Int =
      31 * (31 * videoData.contentHashCode() + mimeType.hashCode()) + durationMillis.hashCode()

    override fun toString(): String = "Video($mimeType, ${videoData.size} bytes, ${durationMillis}ms)"
  }

  /**
   * A mono PCM audio clip.
   *
   * [pcm] holds signed 16-bit samples at [sampleRateHz]. Empty clips are rejected because the
   * embedder's audio container cannot represent a zero length buffer; callers that may have no
   * audio for a moment should omit the part instead of passing an empty one.
   */
  class Audio(val pcm: ShortArray, val sampleRateHz: Int = AUDIO_SAMPLE_RATE_HZ) : EmbedPart {
    init {
      require(pcm.isNotEmpty()) { "Audio part requires at least one PCM sample" }
      require(sampleRateHz > 0) { "Audio sample rate must be positive, got $sampleRateHz" }
    }

    override fun equals(other: Any?): Boolean =
      this === other ||
        (other is Audio && sampleRateHz == other.sampleRateHz && pcm.contentEquals(other.pcm))

    override fun hashCode(): Int = 31 * pcm.contentHashCode() + sampleRateHz

    override fun toString(): String = "Audio(${pcm.size} samples @ ${sampleRateHz}Hz)"
  }
}

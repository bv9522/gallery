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

package com.google.ai.edge.gallery.agent

import android.graphics.Bitmap

/** Represents multimedia attachments associated with an [AgentRequest]. */
sealed interface Attachment {
  data class ImageBitmap(
    val bitmap: Bitmap,
    val displayName: String? = null,
  ) : Attachment

  data class ImageUri(
    val uri: String,
    val displayName: String? = null,
    val mimeType: String? = null,
  ) : Attachment

  data class AudioBytes(
    val audioBytes: ByteArray,
    val displayName: String? = null,
    val mimeType: String? = null,
    val durationMillis: Long? = null,
  ) : Attachment {
    override fun equals(other: Any?): Boolean {
      if (this === other) return true
      if (javaClass != other?.javaClass) return false

      other as AudioBytes

      return audioBytes.contentEquals(other.audioBytes) &&
        displayName == other.displayName &&
        mimeType == other.mimeType &&
        durationMillis == other.durationMillis
    }

    override fun hashCode(): Int {
      var result = audioBytes.contentHashCode()
      result = 31 * result + (displayName?.hashCode() ?: 0)
      result = 31 * result + (mimeType?.hashCode() ?: 0)
      result = 31 * result + (durationMillis?.hashCode() ?: 0)
      return result
    }
  }

  data class AudioUri(
    val uri: String,
    val displayName: String? = null,
    val mimeType: String? = null,
    val durationMillis: Long? = null,
  ) : Attachment

  data class File(
    val path: String,
    val mimeType: String,
    val displayName: String? = null,
  ) : Attachment
}

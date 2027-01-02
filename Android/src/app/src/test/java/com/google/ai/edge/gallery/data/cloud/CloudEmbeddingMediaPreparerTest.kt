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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudEmbeddingMediaPreparerTest {
  @Test
  fun mapsAndroidVideoMimeTypesToGeminiDocumentedCodecNames() {
    assertEquals("H264", normalizeGeminiEmbeddingVideoCodec("video/avc"))
    assertEquals("H265", normalizeGeminiEmbeddingVideoCodec("video/hevc"))
    assertEquals("AV1", normalizeGeminiEmbeddingVideoCodec("video/av01"))
    assertEquals("VP9", normalizeGeminiEmbeddingVideoCodec("video/x-vnd.on2.vp9"))
    assertEquals("VP9", normalizeGeminiEmbeddingVideoCodec("video/vp9"))
  }

  @Test
  fun normalizesDocumentedGeminiAudioContainers() {
    assertEquals("audio/mpeg", normalizeGeminiEmbeddingAudioMime("audio/mpeg", null))
    assertEquals("audio/mpeg", normalizeGeminiEmbeddingAudioMime(null, "mp3"))
    assertEquals("audio/wav", normalizeGeminiEmbeddingAudioMime("audio/x-wav", null))
    assertEquals("audio/wav", normalizeGeminiEmbeddingAudioMime(null, "wav"))
    assertNull(normalizeGeminiEmbeddingAudioMime("audio/aac", "aac"))
    assertNull(normalizeGeminiEmbeddingAudioMime("audio/ogg", "ogg"))
  }

  @Test
  fun rejectsVideoCodecsOutsideGeminiDocumentedSet() {
    assertNull(normalizeGeminiEmbeddingVideoCodec("video/mp4v-es"))
    assertNull(normalizeGeminiEmbeddingVideoCodec("video/mpeg2"))
    assertNull(normalizeGeminiEmbeddingVideoCodec("audio/mp4"))
  }
}

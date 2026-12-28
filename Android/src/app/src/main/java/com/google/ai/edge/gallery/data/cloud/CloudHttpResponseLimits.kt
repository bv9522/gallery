/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.data.cloud

import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream

internal const val MAX_CLOUD_EMBEDDING_BATCH_ITEMS = 32
internal const val MAX_CLOUD_EMBEDDING_REQUEST_BYTES = 16L * 1024L * 1024L
internal const val MAX_CLOUD_API_RESPONSE_BYTES = 16L * 1024L * 1024L

/** Reads provider JSON with a hard byte ceiling before allocating the complete response string. */
internal suspend fun HttpResponse.readBoundedCloudResponseText(provider: CloudProvider): String {
  val channel = bodyAsChannel()
  val output = ByteArrayOutputStream()
  val buffer = ByteArray(8 * 1024)
  var total = 0L
  while (true) {
    val count = channel.readAvailable(buffer, 0, buffer.size)
    if (count < 0) break
    if (count == 0) continue
    total += count
    if (total > MAX_CLOUD_API_RESPONSE_BYTES) {
      throw CloudProviderException(
        provider, 413, "Cloud provider response exceeded Gallery's 16 MiB API response limit.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
      )
    }
    output.write(buffer, 0, count)
  }
  return output.toByteArray().toString(Charsets.UTF_8)
}

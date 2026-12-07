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

import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class CloudSseTimeoutTest {
  @Test
  fun readsCompleteSseLines() = runBlocking {
    val channel = ByteChannel(autoFlush = true)
    channel.writeStringUtf8("data: payload\n")
    assertEquals("data: payload", readCloudSseLine(channel, idleTimeoutMillis = 100))
    channel.close()
  }

  @Test
  fun convertsIdleReadTimeoutIntoTransportFailure() = runBlocking {
    val channel = ByteChannel(autoFlush = true)
    try {
      readCloudSseLine(channel, idleTimeoutMillis = 10)
      fail("Expected an idle stream timeout.")
    } catch (error: IOException) {
      assertEquals("Cloud provider stream was idle for too long.", error.message)
    } finally {
      channel.cancel(IOException("Test channel cleanup."))
    }
  }
}

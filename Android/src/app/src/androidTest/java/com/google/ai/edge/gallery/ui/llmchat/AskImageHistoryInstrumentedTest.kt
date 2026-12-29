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

package com.google.ai.edge.gallery.ui.llmchat

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageImage
import com.google.ai.edge.gallery.ui.common.chat.ChatSide
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Role
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AskImageHistoryInstrumentedTest {
  @Test
  fun localAskImageHistoryEncodesBitmapWhenNoPersistedFileExists() {
    val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
    try {
      val chatMessage = ChatMessageImage(
        bitmaps = listOf(bitmap),
        imageBitMaps = emptyList(),
        side = ChatSide.USER,
      )

      val message = checkNotNull(chatMessage.toAskImageLitertMessage())

      assertEquals(Role.USER, message.role)
      assertEquals(1, message.contents.contents.size)
      assertTrue(message.contents.contents.single() is Content.ImageBytes)
    } finally {
      bitmap.recycle()
    }
  }

  @Test
  fun localAskImageHistoryReusesAnAppPrivatePersistedImageFile() {
    val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
    val persistedFile = File.createTempFile("ask-image-history", ".png")
    try {
      val chatMessage = ChatMessageImage(
        bitmaps = listOf(bitmap),
        imageBitMaps = emptyList(),
        side = ChatSide.USER,
        persistedPaths = listOf(persistedFile.absolutePath),
      )

      val message = checkNotNull(chatMessage.toAskImageLitertMessage())

      assertEquals(Role.USER, message.role)
      assertEquals(1, message.contents.contents.size)
      assertTrue(message.contents.contents.single() is Content.ImageFile)
    } finally {
      bitmap.recycle()
      persistedFile.delete()
    }
  }
}

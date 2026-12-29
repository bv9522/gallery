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

package com.google.ai.edge.gallery.customtasks.videomomentfinder

import com.google.ai.edge.gallery.proto.VideoMomentFinderData
import com.google.ai.edge.gallery.proto.VideoMomentProject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoMomentProjectProcessingStateTest {
  @Test
  fun markProjectUnprocessedClearsOnlyTheTargetProjectFlag() {
    val data =
      VideoMomentFinderData.newBuilder()
        .addProjects(
          VideoMomentProject.newBuilder().setId("reprocess").setIsProcessed(true).build(),
        )
        .addProjects(
          VideoMomentProject.newBuilder().setId("untouched").setIsProcessed(true).build(),
        )
        .build()

    val updated = data.markProjectUnprocessed("reprocess")

    assertFalse(updated.projectsList.single { it.id == "reprocess" }.isProcessed)
    assertTrue(updated.projectsList.single { it.id == "untouched" }.isProcessed)
    assertTrue(
      "The original immutable proto must remain unchanged.",
      data.projectsList.first().isProcessed,
    )
  }

  @Test
  fun markProjectUnprocessedIsNoOpForUnknownOrAlreadyUnprocessedProject() {
    val data =
      VideoMomentFinderData.newBuilder()
        .addProjects(
          VideoMomentProject.newBuilder().setId("pending").setIsProcessed(false).build(),
        )
        .build()

    assertSame(data, data.markProjectUnprocessed("missing"))
    assertSame(data, data.markProjectUnprocessed("pending"))
    assertEquals("pending", data.markProjectUnprocessed("pending").projectsList.single().id)
  }
}

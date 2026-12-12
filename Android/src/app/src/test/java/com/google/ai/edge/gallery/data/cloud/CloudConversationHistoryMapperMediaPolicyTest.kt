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

import com.google.ai.edge.gallery.proto.CloudAttachmentProto
import com.google.ai.edge.gallery.proto.CloudConversationMessageProto
import com.google.ai.edge.gallery.proto.CloudConversationRoleProto
import com.google.protobuf.ByteString
import org.junit.Assert.assertEquals
import org.junit.Test

class CloudConversationHistoryMapperMediaPolicyTest {
  @Test
  fun legacyPersistedMediaBytesAreDiscardedOnRestore() {
    val legacyMessage = CloudConversationMessageProto.newBuilder()
      .setRole(CloudConversationRoleProto.CLOUD_ROLE_USER)
      .addAttachments(
        CloudAttachmentProto.newBuilder()
          .setDisplayName("legacy-photo.jpg")
          .setMimeType("image/jpeg")
          .setData(ByteString.copyFrom(byteArrayOf(1, 2, 3, 4)))
          .build()
      )
      .build()

    assertEquals(
      emptyList<CloudChatAttachment>(),
      CloudConversationHistoryMapper.fromProto(listOf(legacyMessage)).single().attachments,
    )
  }

  @Test
  fun unknownTranscriptRolesAreNeverPromotedToSystem() {
    val message = CloudConversationMessageProto.newBuilder()
      .setRole(CloudConversationRoleProto.CLOUD_ROLE_UNSPECIFIED)
      .setContent("untrusted old transcript content")
      .build()

    assertEquals(
      CloudMessageRole.USER,
      CloudConversationHistoryMapper.fromProto(listOf(message)).single().role,
    )
  }

  @Test
  fun rawMediaBytesAreNotCopiedIntoPersistentChatHistory() {
    val transcript = listOf(
      CloudChatMessage(
        role = CloudMessageRole.USER,
        content = "Describe this image.",
        attachments = listOf(
          CloudChatAttachment(
            displayName = "private-photo.jpg",
            mimeType = "image/jpeg",
            bytes = byteArrayOf(1, 2, 3, 4),
          )
        ),
      )
    )

    val persisted = CloudConversationHistoryMapper.toProto(transcript)

    assertEquals(0, persisted.single().attachmentsCount)
    assertEquals(emptyList<CloudChatAttachment>(),
      CloudConversationHistoryMapper.fromProto(persisted).single().attachments)
  }
}

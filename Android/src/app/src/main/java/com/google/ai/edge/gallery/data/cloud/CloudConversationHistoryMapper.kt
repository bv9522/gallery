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

import com.google.ai.edge.gallery.proto.CloudConversationMessageProto
import com.google.ai.edge.gallery.proto.CloudConversationRoleProto
import com.google.ai.edge.gallery.proto.CloudToolCallProto
import com.google.ai.edge.gallery.proto.CloudAttachmentProto
import com.google.protobuf.ByteString

/** Lossless mapping for provider-neutral conversation history stored with a chat session. */
object CloudConversationHistoryMapper {
  fun toProto(messages: List<CloudChatMessage>): List<CloudConversationMessageProto> =
    messages.map { message ->
      CloudConversationMessageProto.newBuilder()
        .setRole(message.role.toProto())
        .setContent(message.content)
        .setToolCallId(message.toolCallId.orEmpty())
        .setToolName(message.toolName.orEmpty())
        .addAllToolCalls(
          message.toolCalls.map { call ->
            CloudToolCallProto.newBuilder()
              .setId(call.id)
              .setName(call.name)
              .setArgumentsJson(call.argumentsJson)
              .build()
          }
        )
        .addAllAttachments(
          message.attachments.map { attachment ->
            CloudAttachmentProto.newBuilder()
              .setDisplayName(attachment.displayName)
              .setMimeType(attachment.mimeType)
              .setData(ByteString.copyFrom(attachment.bytes))
              .build()
          }
        )
        .build()
    }

  fun fromProto(messages: List<CloudConversationMessageProto>): List<CloudChatMessage> =
    messages.map { message ->
      CloudChatMessage(
        role = message.role.toDomain(),
        content = message.content,
        toolCallId = message.toolCallId.takeIf { it.isNotEmpty() },
        toolName = message.toolName.takeIf { it.isNotEmpty() },
        toolCalls = message.toolCallsList.map { call ->
          CloudToolCall(
            id = call.id,
            name = call.name,
            argumentsJson = call.argumentsJson,
          )
        },
        attachments = message.attachmentsList.map { attachment ->
          CloudChatAttachment(
            displayName = attachment.displayName,
            mimeType = attachment.mimeType,
            bytes = attachment.data.toByteArray(),
          )
        },
      )
    }

  private fun CloudMessageRole.toProto(): CloudConversationRoleProto =
    when (this) {
      CloudMessageRole.SYSTEM -> CloudConversationRoleProto.CLOUD_ROLE_SYSTEM
      CloudMessageRole.USER -> CloudConversationRoleProto.CLOUD_ROLE_USER
      CloudMessageRole.ASSISTANT -> CloudConversationRoleProto.CLOUD_ROLE_ASSISTANT
      CloudMessageRole.TOOL -> CloudConversationRoleProto.CLOUD_ROLE_TOOL
    }

  private fun CloudConversationRoleProto.toDomain(): CloudMessageRole =
    when (this) {
      CloudConversationRoleProto.CLOUD_ROLE_SYSTEM -> CloudMessageRole.SYSTEM
      CloudConversationRoleProto.CLOUD_ROLE_USER -> CloudMessageRole.USER
      CloudConversationRoleProto.CLOUD_ROLE_ASSISTANT -> CloudMessageRole.ASSISTANT
      CloudConversationRoleProto.CLOUD_ROLE_TOOL -> CloudMessageRole.TOOL
      CloudConversationRoleProto.CLOUD_ROLE_UNSPECIFIED,
      CloudConversationRoleProto.UNRECOGNIZED -> CloudMessageRole.SYSTEM
    }
}

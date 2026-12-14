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
import org.junit.Test

class CloudConversationHistoryMapperTest {
  @Test
  fun roundTripPreservesRolesToolCallsAndToolResults() {
    val history = listOf(
      CloudChatMessage(CloudMessageRole.USER, "Find the current battery level."),
      CloudChatMessage(
        role = CloudMessageRole.ASSISTANT,
        content = "",
        toolCalls = listOf(
          CloudToolCall(
            id = "call-1",
            name = "get_battery_status",
            argumentsJson = """{"detail":"full"}""",
            providerToolCallId = "provider-call-1",
            providerCallPartJson = """{"functionCall":{"name":"get_battery_status","id":"provider-call-1","args":{"detail":"full"}},"thoughtSignature":"signature"}""",
          )
        ),
      ),
      CloudChatMessage(
        role = CloudMessageRole.TOOL,
        content = """{"level":82}""",
        toolCallId = "call-1",
        toolName = "get_battery_status",
        providerToolCallId = "provider-call-1",
        providerCallPartJson = """{"functionCall":{"name":"get_battery_status","id":"provider-call-1","args":{"detail":"full"}},"thoughtSignature":"signature"}""",
      ),
      CloudChatMessage(CloudMessageRole.ASSISTANT, "Your battery is at 82%."),
    )

    val restored = CloudConversationHistoryMapper.fromProto(
      CloudConversationHistoryMapper.toProto(history)
    )

    assertEquals(history, restored)
  }

  @Test
  fun emptyTranscriptRoundTripsAsEmpty() {
    assertEquals(emptyList<CloudChatMessage>(), CloudConversationHistoryMapper.fromProto(emptyList()))
  }
}

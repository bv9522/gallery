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

import com.google.ai.edge.gallery.proto.CloudAgentMcpToolSelectionProto
import com.google.ai.edge.gallery.proto.CloudAgentSessionConfigurationProto

import com.google.ai.edge.gallery.data.Model
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudThinkingLevel
import com.google.ai.edge.gallery.data.cloud.CloudChatMessage
import com.google.ai.edge.gallery.tools.ToolAction
import com.google.ai.edge.litertlm.Message
import kotlinx.coroutines.channels.SendChannel

/**
 * Configuration options for model runtime initialization and inference decoding behavior.
 *
 * @property model The optional local [Model] instance; null for cloud-backed sessions.
 * @property cloudModel The provider-native cloud model; null for local sessions.
 * @property taskId Unique identifier for the active task.
 * @property sessionId Unique identifier for the conversation session.
 * @property actionChannel Optional channel for sending tool invocation events and UI action
 *   updates.
 * @property supportImage Whether image input modality is supported for model prefill.
 * @property supportAudio Whether audio input modality is supported for model prefill.
 * @property enableConversationConstrainedDecoding Whether constrained decoding (e.g., tool call
 *   schema constraints) is active during output generation.
 * @property systemInstruction System instructions formatted as a prompt prefix for the conversation
 *   turn.
 * @property initialMessages Messages used to seed or reinitialize conversation history upon reset.
 */
/** Provider-neutral identity for one enabled MCP tool in a cloud Agent session snapshot. */
data class CloudAgentMcpToolSelection(
  val serverUrl: String,
  val toolName: String,
)

/**
 * Snapshot of cloud Agent capabilities at session initialization. Selection changes rebuild the
 * session rather than silently changing the model-visible tool surface of an active conversation.
 */
data class CloudAgentSessionConfiguration(
  val selectedSkillNames: Set<String> = emptySet(),
  val enabledMcpServerUrls: Set<String> = emptySet(),
  val enabledMcpTools: Set<CloudAgentMcpToolSelection> = emptySet(),
)

data class AgentRuntimeConfig(
  val model: Model? = null,
  val taskId: String,
  val sessionId: String = "",
  val actionChannel: SendChannel<ToolAction>? = null,
  val supportImage: Boolean = true,
  val supportAudio: Boolean = true,
  val enableConversationConstrainedDecoding: Boolean = false,
  val systemInstruction: String? = null,
  val initialMessages: List<Message> = listOf(),
  /** Size-only prompt diagnostics; never contains prompt or message text. */
  val promptComponentSizes: List<AgentPromptComponentSize> = emptyList(),
  /** Provider-native cloud selection; mutually exclusive with [model]. */
  val cloudModel: CloudModel? = null,
  /** Explicit first-use acknowledgement for a Paid or Unknown cloud model. */
  val paidOrUnknownCloudCostAcknowledged: Boolean = false,
  /** Provider-neutral transcript used to restore cloud conversations without LiteRT messages. */
  val initialCloudMessages: List<CloudChatMessage> = emptyList(),
  /** Frozen selected skills and enabled MCP inventory for a cloud Agent session. */
  val cloudAgentSessionConfiguration: CloudAgentSessionConfiguration? = null,
  /** Provider-neutral sampling temperature; null preserves the provider default. */
  val cloudTemperature: Double? = null,
  /** Requested cloud output-token ceiling, further bounded by provider catalog metadata. */
  val cloudMaxOutputTokens: Int? = null,
  /** Explicit provider/model-specific reasoning effort; null leaves provider defaults intact. */
  val cloudThinkingLevel: CloudThinkingLevel? = null,
) {
  init {
    require((model == null) xor (cloudModel == null)) {
      "Agent runtime configuration must select exactly one local or cloud model."
    }
    require(cloudAgentSessionConfiguration == null || cloudModel != null) {
      "Cloud Agent capability snapshots can only be used with a cloud model session."
    }
    require(initialCloudMessages.isEmpty() || cloudModel != null) {
      "Provider-neutral cloud history can only be restored into a cloud model session."
    }
    require(cloudTemperature == null || (cloudModel != null && cloudTemperature.isFinite() && cloudTemperature in 0.0..2.0)) {
      "Cloud temperature must be between 0 and 2 and is valid only for cloud sessions."
    }
    require(cloudMaxOutputTokens == null || (cloudModel != null && cloudMaxOutputTokens > 0)) {
      "Cloud output-token limits must be positive and are valid only for cloud sessions."
    }
    require(cloudThinkingLevel == null || cloudModel?.capabilities?.thinkingLevels?.contains(cloudThinkingLevel) == true) {
      "Cloud thinking levels must be explicitly supported by the selected provider model."
    }
  }
}


fun CloudAgentSessionConfiguration.toProto(): CloudAgentSessionConfigurationProto =
  CloudAgentSessionConfigurationProto.newBuilder()
    .addAllSelectedSkillNames(selectedSkillNames.sorted())
    .addAllEnabledMcpServerUrls(enabledMcpServerUrls.sorted())
    .addAllEnabledMcpTools(enabledMcpTools.sortedWith(compareBy({ it.serverUrl }, { it.toolName })).map {
      CloudAgentMcpToolSelectionProto.newBuilder()
        .setServerUrl(it.serverUrl)
        .setToolName(it.toolName)
        .build()
    })
    .build()

fun CloudAgentSessionConfigurationProto.toDomain(): CloudAgentSessionConfiguration =
  CloudAgentSessionConfiguration(
    selectedSkillNames = selectedSkillNamesList.filter { it.isNotBlank() }.toSet(),
    enabledMcpServerUrls = enabledMcpServerUrlsList.filter { it.isNotBlank() }.toSet(),
    enabledMcpTools = enabledMcpToolsList.mapNotNull { tool ->
      if (tool.serverUrl.isBlank() || tool.toolName.isBlank()) null
      else CloudAgentMcpToolSelection(tool.serverUrl, tool.toolName)
    }.toSet(),
  )

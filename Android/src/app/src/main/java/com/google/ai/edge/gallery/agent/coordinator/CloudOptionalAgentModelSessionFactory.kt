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

package com.google.ai.edge.gallery.agent.coordinator

import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.GeminiDeveloperInferenceSource
import com.google.ai.edge.gallery.data.cloud.OpenRouterInferenceSource
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Creates provider-backed agent sessions while keeping native tool execution in AgentCoordinator.
 *
 * The provider receives only the capability schemas projected for the active group. Group
 * activation changes that projection; it never changes Android permissions or approval policy.
 */
@Singleton
class CloudOptionalAgentModelSessionFactory @Inject constructor(
  private val gemini: GeminiDeveloperInferenceSource,
  private val openRouter: OpenRouterInferenceSource,
) : OptionalAgentModelSessionFactory {
  override fun create(
    request: OptionalAgentModelSessionRequest,
  ): OptionalAgentModelSession {
    val model = request.runtimeConfig.cloudModel
      ?: throw IllegalArgumentException("Cloud agent session requires a cloud model selection.")
    val source = when (model.provider) {
      CloudProvider.GEMINI_DEVELOPER -> gemini
      CloudProvider.OPENROUTER -> openRouter
    }
    val selectedGroups = request.initialGroupIds.toMutableSet()
    val legacyDispatcher = LegacyGalleryToolDispatcher(request.additionalToolProviders)
    val sessionCapabilities = request.runtimeConfig.cloudAgentSessionConfiguration
    val skillToolNames = setOf("discover_skills", "load_skill", "run_js")
    val mcpToolNames = setOf("discover_mcp_tools", "get_mcp_tool_schema", "run_mcp_tool")
    val allowedLegacyToolNames = buildSet {
      if (sessionCapabilities == null || sessionCapabilities.selectedSkillNames.isNotEmpty()) {
        addAll(skillToolNames)
      }
      if (
        sessionCapabilities == null ||
          sessionCapabilities.enabledMcpTools.isNotEmpty()
      ) {
        addAll(mcpToolNames)
      }
    }
    return CloudAgentModelAdapter(
      model = model,
      inferenceSource = source,
      visibleTools = {
        // Standard Cloud Chat supplies an empty registry and has no capability groups.
        val projectedNative = if (request.nativeTools.names().isEmpty()) request.nativeTools
          else AgentCapabilityGroups.project(request.nativeTools, selectedGroups)
        val legacyTools = legacyDispatcher.registry(projectedNative).all().filter { tool ->
          tool.name in allowedLegacyToolNames
        }
        AgentToolRegistry(projectedNative.all() + legacyTools)
      },
      paidOrUnknownAcknowledged = request.runtimeConfig.paidOrUnknownCloudCostAcknowledged,
      // The Cloud chat session is created only after the user explicitly opens the selected provider.
      cloudDataConsentGranted = true,
      systemInstruction = request.systemInstruction,
      initialCloudMessages = request.runtimeConfig.initialCloudMessages,
      maxOutputTokens = request.runtimeConfig.cloudMaxOutputTokens,
      temperature = request.runtimeConfig.cloudTemperature,
      thinkingLevel = request.runtimeConfig.cloudThinkingLevel,
      selectGroupHandler = { groupId ->
        val group = AgentCapabilityGroups.find(groupId)
        if (group == null || group.id == AgentCapabilityGroups.CORE) {
          false
        } else {
          selectedGroups += group.id
          true
        }
      },
    )
  }
}

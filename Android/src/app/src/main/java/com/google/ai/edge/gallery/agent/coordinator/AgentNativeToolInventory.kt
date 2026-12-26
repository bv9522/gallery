/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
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

/**
 * Guardrail inventory for the fixed native runtime tool surface.
 *
 * Legacy Gallery providers are deliberately dynamic and are reconciled separately by
 * [LegacyGalleryToolDispatcher]. This list is not a second executor registry: it is an explicit
 * completeness contract checked against the registry assembled by NativeAgentRuntimeExecutor.
 */
object AgentNativeToolInventory {
  val expectedNativeToolNames: Set<String> = setOf(
    "execute_shell",
    "discover_capability_groups",
    "activate_capability_group",
    "android_device_info",
    "android_device_inspection",
    "android_system_controls",
    "android_connectivity",
    "android_communications",
    "android_security",
    "android_media",
    "android_downloads",
    "media_sessions",
    "screen_inspect",
    "share_content",
    "document_tree",
    "termux_api",
    "artifact_create",
  )

  fun validateNativeRegistry(nativeTools: AgentToolRegistry) {
    val actual = nativeTools.names()
    val missing = expectedNativeToolNames - actual
    val unexpected = actual - expectedNativeToolNames
    require(missing.isEmpty() && unexpected.isEmpty()) {
      buildString {
        append("Native runtime tool inventory mismatch.")
        if (missing.isNotEmpty()) append(" Missing: ").append(missing.sorted().joinToString())
        if (unexpected.isNotEmpty()) append(" Unexpected: ").append(unexpected.sorted().joinToString())
      }
    }

    val coreTools = AgentCapabilityGroups.definitions.single { it.id == AgentCapabilityGroups.CORE }.toolNames
    val groupTools = AgentCapabilityGroups.definitions
      .filterNot { it.id == AgentCapabilityGroups.CORE }
      .flatMap { it.toolNames }
      .toSet()
    val expectedGrouped = expectedNativeToolNames - coreTools
    require(groupTools == expectedGrouped) {
      "Capability group tool inventory does not cover the expected native non-core tools."
    }
  }

  fun validateMergedRegistry(
    nativeTools: AgentToolRegistry,
    completeTools: AgentToolRegistry,
    legacyToolNames: Set<String>,
  ) {
    val expectedMerged = nativeTools.names() + (legacyToolNames - nativeTools.names())
    val actualMerged = completeTools.names()
    val missing = expectedMerged - actualMerged
    val unexpected = actualMerged - expectedMerged
    require(missing.isEmpty() && unexpected.isEmpty()) {
      buildString {
        append("Merged native/legacy tool inventory mismatch.")
        if (missing.isNotEmpty()) append(" Missing: ").append(missing.sorted().joinToString())
        if (unexpected.isNotEmpty()) append(" Unexpected: ").append(unexpected.sorted().joinToString())
      }
    }
  }
}

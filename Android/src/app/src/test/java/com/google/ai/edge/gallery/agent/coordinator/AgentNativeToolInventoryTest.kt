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

import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentNativeToolInventoryTest {
  @Test
  fun capabilityGroupsAndCoreAccountForEveryNativeRuntimeToolExactlyOnce() {
    val groupedNames = AgentCapabilityGroups.definitions.flatMap { it.toolNames }
    assertEquals(groupedNames.size, groupedNames.toSet().size)
    assertEquals(AgentNativeToolInventory.expectedNativeToolNames, groupedNames.toSet())
    assertEquals(
      setOf(
        AgentCapabilityGroups.CORE,
        AgentCapabilityGroups.ANDROID_DEVICE_INFO,
        AgentCapabilityGroups.ANDROID_SYSTEM_CONTROLS,
        AgentCapabilityGroups.ANDROID_CONNECTIVITY,
        AgentCapabilityGroups.ANDROID_COMMUNICATIONS,
        AgentCapabilityGroups.ANDROID_SECURITY,
        AgentCapabilityGroups.ANDROID_MEDIA,
        AgentCapabilityGroups.ANDROID_DOWNLOADS,
        AgentCapabilityGroups.SCREEN_MEDIA,
        AgentCapabilityGroups.STORAGE_ARTIFACTS,
        AgentCapabilityGroups.TERMUX_API,
      ),
      AgentCapabilityGroups.definitions.map { it.id }.toSet(),
    )
  }

  @Test
  fun nativeRegistryMustMatchTheExplicitRuntimeInventory() {
    val complete = AgentToolRegistry(
      AgentNativeToolInventory.expectedNativeToolNames.map(::testTool),
    )
    AgentNativeToolInventory.validateNativeRegistry(complete)

    val missing = AgentToolRegistry(
      AgentNativeToolInventory.expectedNativeToolNames.drop(1).map(::testTool),
    )
    assertFails { AgentNativeToolInventory.validateNativeRegistry(missing) }

    val unexpected = AgentToolRegistry(
      (AgentNativeToolInventory.expectedNativeToolNames + "unaccounted_tool").map(::testTool),
    )
    assertFails { AgentNativeToolInventory.validateNativeRegistry(unexpected) }
  }

  @Test
  fun dynamicLegacyInventoryIsMergedWithoutDroppingToolsAndNativeNamesWinCollisions() {
    val native = AgentToolRegistry(
      AgentNativeToolInventory.expectedNativeToolNames.map(::testTool),
    )
    val legacyNames = setOf("legacy_mcp", "legacy_skill", "legacy_js", "legacy_intent", "android_media")
    val mergedNames = native.names() + (legacyNames - native.names())
    val merged = AgentToolRegistry(mergedNames.map(::testTool))

    AgentNativeToolInventory.validateMergedRegistry(native, merged, legacyNames)
    assertTrue("legacy_mcp" in merged.names())
    assertTrue("legacy_skill" in merged.names())
    assertTrue("legacy_js" in merged.names())
    assertTrue("legacy_intent" in merged.names())
    // android_media is a native tool-name collision and remains represented once.
    assertEquals(mergedNames.size, merged.names().size)
  }

  @Test
  fun mergedInventoryRejectsDroppedLegacyProviders() {
    val native = AgentToolRegistry(
      AgentNativeToolInventory.expectedNativeToolNames.map(::testTool),
    )
    val legacyNames = setOf("legacy_mcp", "legacy_skill")
    val incomplete = AgentToolRegistry(native.all())

    assertFails {
      AgentNativeToolInventory.validateMergedRegistry(native, incomplete, legacyNames)
    }
  }

  private fun testTool(toolName: String) = object : AgentTool {
    override val name = toolName
    override val description = "Inventory test tool."
    override suspend fun execute(arguments: JsonObject) = AgentToolResult("ok")
  }

  private fun assertFails(block: () -> Unit) {
    try {
      block()
      throw AssertionError("Expected inventory validation to fail.")
    } catch (expected: IllegalArgumentException) {
      assertTrue(expected.message.orEmpty().contains("inventory"))
    }
  }
}

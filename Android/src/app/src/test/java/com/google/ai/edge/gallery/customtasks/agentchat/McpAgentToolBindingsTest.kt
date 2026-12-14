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

package com.google.ai.edge.gallery.customtasks.agentchat

import com.google.ai.edge.gallery.mcp.McpServersProvider
import com.google.ai.edge.gallery.skills.NoOpSkillsProvider
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class McpAgentToolBindingsTest {
  @Test
  fun toolsRequireAnAttachedMcpProvider() {
    val bindings = McpAgentToolBindings({ NoOpSkillsProvider() }, { "agent" })

    org.junit.Assert.assertThrows(IllegalStateException::class.java) {
      bindings.discoverMcpToolsTool
    }
  }

  @Test
  fun attachingNewDestinationRebuildsToolsAndStaleDisposeCannotClearIt() {
    var taskId = "agent"
    val bindings = McpAgentToolBindings({ NoOpSkillsProvider() }, { taskId })
    val first = EmptyMcpProvider()
    val second = EmptyMcpProvider()

    bindings.attach(first)
    val firstDiscovery = bindings.discoverMcpToolsTool
    val firstSchema = bindings.getMcpToolSchemaTool
    val firstRun = bindings.runMcpTool
    assertSame(firstDiscovery, bindings.discoverMcpToolsTool)
    assertSame(firstSchema, bindings.getMcpToolSchemaTool)
    assertSame(firstRun, bindings.runMcpTool)

    taskId = "chat"
    bindings.invalidateRunTool()
    assertNotSame(firstRun, bindings.runMcpTool)
    val secondRun = bindings.runMcpTool

    bindings.attach(second)
    assertNotSame(firstDiscovery, bindings.discoverMcpToolsTool)
    assertNotSame(firstSchema, bindings.getMcpToolSchemaTool)
    assertNotSame(secondRun, bindings.runMcpTool)
    val activeDiscovery = bindings.discoverMcpToolsTool

    bindings.clear(first)
    assertSame(activeDiscovery, bindings.discoverMcpToolsTool)

    bindings.clear(second)
    org.junit.Assert.assertThrows(IllegalStateException::class.java) {
      bindings.discoverMcpToolsTool
    }
  }

  private class EmptyMcpProvider : McpServersProvider {
    override val mcpServers = emptyList<com.google.ai.edge.gallery.mcp.McpServerState>()
  }
}

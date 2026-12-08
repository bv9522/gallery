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
import com.google.ai.edge.gallery.skills.SkillsProvider
import com.google.ai.edge.gallery.tools.DiscoverMcpToolsTool
import com.google.ai.edge.gallery.tools.GetMcpToolSchemaTool
import com.google.ai.edge.gallery.tools.RunMcpTool
import com.google.ai.edge.gallery.tools.ToolDefinition

/** Keeps MCP tool schemas bound to the currently active navigation-scoped MCP provider. */
internal class McpAgentToolBindings(
  private val skillsProvider: () -> SkillsProvider,
  private val taskId: () -> String,
) {
  @Volatile private var provider: McpServersProvider? = null
  internal val activeProvider = object : McpServersProvider {
    override val mcpServers
      get() = provider?.mcpServers.orEmpty()
  }
  private var discoverTool: ToolDefinition? = null
  private var schemaTool: ToolDefinition? = null
  private var runTool: ToolDefinition? = null

  val discoverMcpToolsTool: ToolDefinition
    get() = synchronized(this) {
      requireAttachedProvider()
      discoverTool ?: DiscoverMcpToolsTool(activeProvider).also { discoverTool = it }
    }

  val getMcpToolSchemaTool: ToolDefinition
    get() = synchronized(this) {
      requireAttachedProvider()
      schemaTool ?: GetMcpToolSchemaTool(activeProvider).also { schemaTool = it }
    }

  val runMcpTool: ToolDefinition
    get() = synchronized(this) {
      requireAttachedProvider()
      runTool ?: RunMcpTool(activeProvider, skillsProvider(), taskId()).also { runTool = it }
    }

  @Synchronized
  fun attach(provider: McpServersProvider) {
    if (this.provider !== provider) {
      this.provider = provider
      invalidateTools()
    }
  }

  @Synchronized
  fun clear(expected: McpServersProvider) {
    if (provider === expected) {
      provider = null
      invalidateTools()
    }
  }

  @Synchronized
  fun invalidateRunTool() {
    runTool = null
  }

  private fun requireAttachedProvider() {
    check(provider != null) { "MCP manager must be attached before Agent tools are initialized." }
  }

  private fun invalidateTools() {
    discoverTool = null
    schemaTool = null
    runTool = null
  }
}

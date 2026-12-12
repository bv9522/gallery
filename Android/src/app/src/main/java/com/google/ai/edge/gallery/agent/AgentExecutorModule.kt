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

import com.google.ai.edge.gallery.agent.sessions.LlmSessionManager
import com.google.ai.edge.gallery.agent.coordinator.CloudOptionalAgentModelSessionFactory
import com.google.ai.edge.gallery.customtasks.agentchat.AgentTools
import com.google.ai.edge.gallery.data.DownloadRepository
import com.google.ai.edge.gallery.skills.NoOpSkillsProvider
import com.google.ai.edge.gallery.skills.SkillManager
import com.google.ai.edge.gallery.tools.RuntimeToolDispatcher
import com.google.ai.edge.gallery.tools.RuntimeToolsProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class CloudChatExecutor

@Module
@InstallIn(SingletonComponent::class)
internal object AgentExecutorModule {
  @Provides
  @Singleton
  @AiChatExecutor
  fun provideAiChatExecutor(llmSessionManager: LlmSessionManager): AgentRuntimeExecutor =
    DefaultAgentRuntimeExecutor(
      skillsProvider = NoOpSkillsProvider(),
      toolsProvider = RuntimeToolsProvider(),
      toolDispatcher = RuntimeToolDispatcher(),
      llmSessionManager = llmSessionManager,
    )

  @Provides
  @CloudChatExecutor
  fun provideCloudChatExecutor(
    skillManager: SkillManager,
    agentTools: AgentTools,
    llmSessionManager: LlmSessionManager,
    downloadRepository: DownloadRepository,
    cloudOptionalModelSessionFactory: CloudOptionalAgentModelSessionFactory,
  ): AgentRuntimeExecutor {
    val fallbackExecutor = DefaultAgentRuntimeExecutor(
      skillsProvider = skillManager,
      toolsProvider = agentTools,
      toolDispatcher = RuntimeToolDispatcher(),
      llmSessionManager = llmSessionManager,
    )
    return NativeAgentRuntimeExecutor(
      agentTools = null,
      fallbackExecutor = fallbackExecutor,
      downloadRepository = downloadRepository,
      cloudOptionalModelSessionFactory = cloudOptionalModelSessionFactory,
    )
  }

  @Provides
  @Singleton
  fun provideDefaultExecutor(@AiChatExecutor executor: AgentRuntimeExecutor): AgentRuntimeExecutor {
    return executor
  }
}

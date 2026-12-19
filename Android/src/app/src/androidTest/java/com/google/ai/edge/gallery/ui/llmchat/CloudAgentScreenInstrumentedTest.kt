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

package com.google.ai.edge.gallery.ui.llmchat

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.google.ai.edge.gallery.agent.AgentEvent
import com.google.ai.edge.gallery.agent.AgentExecutionContext
import com.google.ai.edge.gallery.agent.AgentRequest
import com.google.ai.edge.gallery.agent.AgentResponse
import com.google.ai.edge.gallery.agent.AgentRuntimeConfig
import com.google.ai.edge.gallery.agent.AgentRuntimeExecutor
import com.google.ai.edge.gallery.agent.sessions.LlmSessionManager
import com.google.ai.edge.gallery.data.BuiltInTaskId
import com.google.ai.edge.gallery.data.Category
import com.google.ai.edge.gallery.data.DataStoreRepository
import com.google.ai.edge.gallery.data.Task
import com.google.ai.edge.gallery.data.cloud.CapabilitySupport
import com.google.ai.edge.gallery.data.cloud.ChatModelSelection
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelCapabilities
import com.google.ai.edge.gallery.data.cloud.CloudModelPricing
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.ModelModality
import com.google.ai.edge.gallery.data.cloud.PricingClass
import com.google.ai.edge.gallery.proto.ChatSessionProto
import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.ui.theme.GalleryTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicReference

/** Exercises the real Cloud Agent Compose screen while replacing inference and persistence. */
class CloudAgentScreenInstrumentedTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun cloudAgentInitializesIntoVisibleEmptyChatWithUsableComposer() {
    val task = Task(
      id = BuiltInTaskId.LLM_AGENT_CHAT,
      label = "Agent Chat",
      category = Category.LLM,
      description = "Synthetic Agent Chat task",
      models = mutableListOf(),
      textInputPlaceHolderRes = R.string.chat_textinput_placeholder,
    )
    val model = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "synthetic-agent-model",
      displayName = "Synthetic Agent Model",
      pricing = CloudModelPricing(PricingClass.FREE),
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT),
        functionCalling = CapabilitySupport.SUPPORTED,
        maxOutputTokens = 128,
      ),
    )
    val runtime = ReadyFakeRuntimeExecutor()
    val sessionManager = fakeSessionManager()
    val dataStore = fakeDataStoreRepository()
    val viewModel = LlmChatViewModelBaseForTest(runtime, sessionManager, dataStore)

    compose.setContent {
      GalleryTheme {
        CloudChatScreen(
          task = task,
          selection = ChatModelSelection.Cloud(model),
          viewModel = viewModel,
          paidOrUnknownCostAcknowledged = true,
          onBack = {},
        )
      }
    }

    compose.waitUntil(timeoutMillis = 10_000) {
      compose.onAllNodesWithText("Start a conversation").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithText("Agent Chat").assertIsDisplayed()
    compose.onNodeWithText("Start a conversation").assertIsDisplayed()
    compose.onNodeWithText("Send a message to begin chatting with Synthetic Agent Model.")
      .assertIsDisplayed()
    compose.onNodeWithText("Type message…").assertIsDisplayed()
    compose.onNodeWithContentDescription("Send prompt").assertIsDisplayed()
  }
}

private class LlmChatViewModelBaseForTest(
  runtime: AgentRuntimeExecutor,
  sessionManager: LlmSessionManager,
  dataStore: DataStoreRepository,
) : LlmChatViewModelBase(
  runtimeExecutor = runtime,
  llmSessionManager = sessionManager,
  dataStoreRepository = dataStore,
)

private class ReadyFakeRuntimeExecutor : AgentRuntimeExecutor {
  override suspend fun initialize(
    context: Context,
    config: AgentRuntimeConfig,
    onDone: (errorMsg: String) -> Unit,
  ) = onDone("")

  override fun executeStream(context: AgentExecutionContext, request: AgentRequest): Flow<AgentEvent> =
    emptyFlow()

  override suspend fun execute(context: AgentExecutionContext, request: AgentRequest) =
    AgentResponse(output = "")

  override fun interrupt() = Unit

  override suspend fun resetSession(config: AgentRuntimeConfig) = Unit

  override fun cleanUp(onDone: () -> Unit) = onDone()
}

private fun fakeSessionManager(): LlmSessionManager {
  val activeSessionId = AtomicReference<String?>(null)
  return Proxy.newProxyInstance(
    LlmSessionManager::class.java.classLoader,
    arrayOf(LlmSessionManager::class.java),
  ) { proxy, method, args ->
    when (method.name) {
      "getActiveSessionId" -> activeSessionId.get()
      "setActiveSessionId" -> activeSessionId.set(args?.firstOrNull() as? String)
      "getChatSessions" -> emptyFlow<List<ChatSessionProto>>()
      "toString" -> "FakeLlmSessionManager"
      "hashCode" -> System.identityHashCode(proxy)
      "equals" -> proxy === args?.firstOrNull()
      else -> defaultValue(method.returnType)
    }
  } as LlmSessionManager
}

private fun fakeDataStoreRepository(): DataStoreRepository =
  Proxy.newProxyInstance(
    DataStoreRepository::class.java.classLoader,
    arrayOf(DataStoreRepository::class.java),
  ) { proxy, method, args ->
    when (method.name) {
      "readCloudModelSettings", "readCloudMessageFeedback" -> null
      "toString" -> "FakeDataStoreRepository"
      "hashCode" -> System.identityHashCode(proxy)
      "equals" -> proxy === args?.firstOrNull()
      else -> defaultValue(method.returnType)
    }
  } as DataStoreRepository

private fun defaultValue(type: Class<*>): Any? = when (type) {
  java.lang.Boolean.TYPE -> false
  java.lang.Integer.TYPE -> 0
  java.lang.Long.TYPE -> 0L
  java.lang.Float.TYPE -> 0f
  java.lang.Double.TYPE -> 0.0
  java.lang.Void.TYPE -> null
  List::class.java -> emptyList<Any>()
  Set::class.java -> emptySet<Any>()
  Map::class.java -> emptyMap<Any, Any>()
  else -> null
}

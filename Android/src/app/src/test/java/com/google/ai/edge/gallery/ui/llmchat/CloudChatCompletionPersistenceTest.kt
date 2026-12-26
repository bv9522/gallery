/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package com.google.ai.edge.gallery.ui.llmchat

import android.graphics.Bitmap
import androidx.lifecycle.viewModelScope
import com.google.ai.edge.gallery.agent.AgentEvent
import com.google.ai.edge.gallery.agent.AgentExecutionContext
import com.google.ai.edge.gallery.agent.AgentRequest
import com.google.ai.edge.gallery.agent.AgentResponse
import com.google.ai.edge.gallery.agent.AgentRuntimeConfig
import com.google.ai.edge.gallery.agent.AgentRuntimeExecutor
import com.google.ai.edge.gallery.agent.sessions.LlmSessionManager
import com.google.ai.edge.gallery.agent.sessions.SessionConfig
import com.google.ai.edge.gallery.data.Model
import com.google.ai.edge.gallery.data.cloud.ChatModelIdentity
import com.google.ai.edge.gallery.data.cloud.ChatModelSelection
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelPricing
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.PricingClass
import com.google.ai.edge.gallery.data.cloud.identity
import com.google.ai.edge.gallery.proto.ChatMessageProto
import com.google.ai.edge.gallery.proto.ChatSessionProto
import com.google.ai.edge.gallery.proto.CloudAgentSessionConfigurationProto
import com.google.ai.edge.gallery.proto.CloudConversationMessageProto
import com.google.ai.edge.gallery.runtime.CleanUpListener
import com.google.ai.edge.gallery.runtime.ResultListener
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageText
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageType
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageWarning
import com.google.ai.edge.gallery.ui.common.chat.ChatSide
import com.google.ai.edge.litertlm.Message
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CloudChatCompletionPersistenceTest {
  private val model = CloudModel(
    provider = CloudProvider.OPENROUTER,
    id = "vendor/test-model",
    displayName = "Test Model",
    pricing = CloudModelPricing(PricingClass.FREE),
  )
  private val selection = ChatModelSelection.Cloud(model)
  private val identity = selection.identity

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun persistenceFalseRetainsResponseWarnsAndDoesNotResend() = runBlocking {
    val session = FakeLlmSessionManager()
    val executor = ControlledExecutor(
      events = listOf(
        AgentEvent.LoopInitiated(request()),
        AgentEvent.RequestSubmitted,
        AgentEvent.StreamToken("Final answer", done = true),
        AgentEvent.LoopTerminated("Final answer"),
        // Late terminal events must be ignored after the first terminal outcome.
        AgentEvent.LoopTerminated("Duplicate final answer"),
        AgentEvent.Error("Late failure", AgentEvent.FailureOutcome.FAILED),
      ),
    )
    val persistenceAttempts = AtomicInteger()
    val viewModel = TestLlmChatViewModel(executor, session, persistenceOverride = {
      persistenceAttempts.incrementAndGet()
      false
    })
    val callbacks = CompletionCallbacks()
    viewModel.addMessage(identity, ChatMessageText("Question", side = ChatSide.USER))

    try {
      viewModel.generateCloudResponse(
        selection = selection,
        input = "Question",
        onFirstToken = callbacks::firstToken,
        onSubmitted = callbacks::submitted,
        onDone = callbacks::done,
        onError = callbacks::error,
        onTerminal = callbacks::terminal,
      )
      withTimeout(5_000) { callbacks.doneSignal.await() }

      val messages = viewModel.getMessages(identity)
      assertTrue(messages.any { it is ChatMessageText && it.side == ChatSide.USER && it.content == "Question" })
      assertTrue(messages.any { it is ChatMessageText && it.side == ChatSide.AGENT && it.content == "Final answer" })
      assertTrue(messages.any { it is ChatMessageWarning && it.content.contains("do not resend", ignoreCase = true) })
      assertEquals(1, messages.count { it is ChatMessageWarning })
      assertFalse(messages.any { it.type == ChatMessageType.LOADING })
      assertFalse(viewModel.uiState.value.inProgress)
      assertFalse(viewModel.uiState.value.preparing)
      assertEquals(1, persistenceAttempts.get())
      assertEquals(1, executor.executeStreamCalls)
      assertEquals(1, callbacks.submittedCount.get())
      assertEquals(1, callbacks.firstTokenCount.get())
      assertEquals(1, callbacks.doneCount.get())
      assertEquals(0, callbacks.errorCount.get())
      assertEquals(listOf(CloudTurnOutcome.COMPLETED), callbacks.outcomes)
      assertEquals(0, session.saveCalls)
    } finally {
      viewModel.close()
    }
  }

  @Test
  fun persistenceExceptionDoesNotEscapeCompletionHandlerOrResend() = runBlocking {
    val session = FakeLlmSessionManager()
    val executor = ControlledExecutor(
      events = listOf(
        AgentEvent.RequestSubmitted,
        AgentEvent.StreamToken("Final answer", done = true),
        AgentEvent.LoopTerminated("Final answer"),
      ),
    )
    val persistenceAttempts = AtomicInteger()
    val viewModel = TestLlmChatViewModel(
      executor,
      session,
      persistenceOverride = {
        persistenceAttempts.incrementAndGet()
        throw IllegalStateException("disk unavailable")
      },
    )
    val callbacks = CompletionCallbacks()
    viewModel.addMessage(identity, ChatMessageText("Question", side = ChatSide.USER))

    try {
      viewModel.generateCloudResponse(
        selection = selection,
        input = "Question",
        onSubmitted = callbacks::submitted,
        onDone = callbacks::done,
        onError = callbacks::error,
        onTerminal = callbacks::terminal,
      )
      withTimeout(5_000) { callbacks.doneSignal.await() }

      val messages = viewModel.getMessages(identity)
      assertTrue(messages.any { it is ChatMessageText && it.side == ChatSide.AGENT && it.content == "Final answer" })
      assertTrue(messages.any { it is ChatMessageWarning && it.content.contains("do not resend", ignoreCase = true) })
      assertFalse(messages.any { it.type == ChatMessageType.LOADING })
      assertFalse(viewModel.uiState.value.inProgress)
      assertFalse(viewModel.uiState.value.preparing)
      assertEquals(1, persistenceAttempts.get())
      assertEquals(1, executor.executeStreamCalls)
      assertEquals(1, callbacks.submittedCount.get())
      assertEquals(1, callbacks.doneCount.get())
      assertEquals(0, callbacks.errorCount.get())
      assertEquals(listOf(CloudTurnOutcome.COMPLETED), callbacks.outcomes)
      assertEquals(0, session.saveCalls)
    } finally {
      viewModel.close()
    }
  }

  @Test
  fun successfulCompletionPersistsResponseAndPersistsOnce() = runBlocking {
    val session = FakeLlmSessionManager()
    val executor = ControlledExecutor(
      events = listOf(
        AgentEvent.RequestSubmitted,
        AgentEvent.StreamToken("Final answer", done = true),
        AgentEvent.LoopTerminated("Final answer"),
      ),
    )
    val viewModel = TestLlmChatViewModel(executor, session)
    val callbacks = CompletionCallbacks()
    viewModel.addMessage(identity, ChatMessageText("Question", side = ChatSide.USER))

    try {
      viewModel.generateCloudResponse(
        selection = selection,
        input = "Question",
        onSubmitted = callbacks::submitted,
        onDone = callbacks::done,
        onError = callbacks::error,
        onTerminal = callbacks::terminal,
      )
      withTimeout(5_000) { callbacks.doneSignal.await() }

      val messages = viewModel.getMessages(identity)
      assertTrue(messages.any { it is ChatMessageText && it.side == ChatSide.AGENT && it.content == "Final answer" })
      assertFalse(messages.any { it is ChatMessageWarning })
      assertFalse(messages.any { it.type == ChatMessageType.LOADING })
      assertEquals(1, session.saveCalls)
      assertTrue(session.lastSavedMessages.any { it.content == "Final answer" })
      assertEquals(1, executor.executeStreamCalls)
      assertEquals(1, callbacks.doneCount.get())
      assertEquals(0, callbacks.errorCount.get())
      assertEquals(listOf(CloudTurnOutcome.COMPLETED), callbacks.outcomes)
    } finally {
      viewModel.close()
    }
  }

  private fun request() = AgentRequest(query = "Question")
}

private class CompletionCallbacks {
  val doneSignal = CompletableDeferred<Unit>()
  val submittedCount = AtomicInteger()
  val firstTokenCount = AtomicInteger()
  val doneCount = AtomicInteger()
  val errorCount = AtomicInteger()
  val outcomes = CopyOnWriteArrayList<CloudTurnOutcome>()
  val errors = CopyOnWriteArrayList<String>()

  fun firstToken() {
    firstTokenCount.incrementAndGet()
  }

  fun submitted() {
    submittedCount.incrementAndGet()
  }

  fun done() {
    doneCount.incrementAndGet()
    doneSignal.complete(Unit)
  }

  fun error(message: String) {
    errorCount.incrementAndGet()
    errors.add(message)
  }

  fun terminal(outcome: CloudTurnOutcome) {
    outcomes.add(outcome)
  }
}

private class TestLlmChatViewModel(
  runtimeExecutor: AgentRuntimeExecutor,
  llmSessionManager: LlmSessionManager,
  private val persistenceOverride: (suspend () -> Boolean)? = null,
) : LlmChatViewModelBase(
  runtimeExecutor = runtimeExecutor,
  llmSessionManager = llmSessionManager,
) {
  override suspend fun persistCloudTurnSession(identity: ChatModelIdentity, taskId: String): Boolean =
    persistenceOverride?.invoke() ?: super.persistCloudTurnSession(identity, taskId)

  fun close() {
    viewModelScope.cancel()
  }
}

private class ControlledExecutor(private val events: List<AgentEvent>) : AgentRuntimeExecutor {
  var executeStreamCalls = 0

  override fun executeStream(context: AgentExecutionContext, request: AgentRequest): Flow<AgentEvent> = flow {
    executeStreamCalls++
    events.forEach { emit(it) }
  }

  override suspend fun initialize(
    context: android.content.Context,
    config: AgentRuntimeConfig,
    onDone: (errorMsg: String) -> Unit,
  ) {
    onDone("")
  }

  override suspend fun execute(context: AgentExecutionContext, request: AgentRequest): AgentResponse =
    AgentResponse(output = "")

  override fun interrupt() = Unit

  override suspend fun resetSession(config: AgentRuntimeConfig) = Unit

  override fun cleanUp(onDone: () -> Unit) {
    onDone()
  }
}

private class FakeLlmSessionManager : LlmSessionManager {
  override var activeSessionId: String? = "session-1"
  override val chatSessions: Flow<List<ChatSessionProto>> = flowOf(emptyList())
  var saveCalls = 0
  var lastSavedMessages: List<ChatMessageProto> = emptyList()

  override suspend fun createSession(config: SessionConfig): String = "session-1"

  override suspend fun loadSession(sessionId: String, config: SessionConfig): List<ChatMessageProto> = emptyList()

  override suspend fun resetSession(
    sessionId: String,
    config: SessionConfig,
    initialMessages: List<Message>,
    enableConversationConstrainedDecoding: Boolean,
  ) = Unit

  override fun setSessionConfig(sessionId: String, config: SessionConfig) = Unit

  override suspend fun listSessions(taskId: String?): List<ChatSessionProto> = emptyList()

  override suspend fun deleteSession(sessionId: String) = Unit

  override suspend fun clearAllSessions() = Unit

  override suspend fun saveSessionHistory(
    sessionId: String,
    messages: List<ChatMessageProto>,
    originalModel: String?,
    taskId: String?,
    modelProvider: String?,
    modelId: String?,
    cloudConversation: List<CloudConversationMessageProto>?,
    cloudAgentSessionConfiguration: CloudAgentSessionConfigurationProto?,
  ) {
    saveCalls++
    lastSavedMessages = messages
  }

  override suspend fun generateResponse(
    sessionId: String,
    model: Model,
    input: String,
    resultListener: ResultListener,
    cleanUpListener: CleanUpListener,
    onError: (message: String) -> Unit,
    images: List<Bitmap>,
    audioClips: List<ByteArray>,
    extraContext: Map<String, String>,
  ) = Unit

  override fun stopResponse(sessionId: String, model: Model) = Unit

  override suspend fun linkFeedbackToSession(sessionId: String, feedbackId: String, messageIndex: Int?) = Unit
}

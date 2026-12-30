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
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
import com.google.ai.edge.gallery.data.cloud.identity
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelCapabilities
import com.google.ai.edge.gallery.data.cloud.CloudModelPricing
import com.google.ai.edge.gallery.data.cloud.CloudModelAvailability
import com.google.ai.edge.gallery.data.cloud.CloudChatCompatibility
import com.google.ai.edge.gallery.data.cloud.CloudRegistryFieldEvidence
import com.google.ai.edge.gallery.data.cloud.CloudRegistryPickerMetadata
import com.google.ai.edge.gallery.data.cloud.CloudInferenceMetrics
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.ModelModality
import com.google.ai.edge.gallery.data.cloud.PricingClass
import com.google.ai.edge.gallery.proto.ChatSessionProto
import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.ui.theme.GalleryTheme
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageText
import com.google.ai.edge.gallery.ui.common.chat.ChatSide
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Exercises the real Cloud Agent Compose screen while replacing inference and persistence. */
class CloudAgentScreenInstrumentedTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun failedSendCanBeRetriedWithoutDuplicatingUserTranscriptEntry() {
    val task = Task(
      id = BuiltInTaskId.LLM_AGENT_CHAT,
      label = "Agent Chat",
      category = Category.LLM,
      description = "Synthetic Agent Chat task",
      models = mutableListOf(),
      textInputPlaceHolderRes = R.string.chat_textinput_placeholder,
    )
    val model = cloudAgentTestModel()
    val selection = ChatModelSelection.Cloud(model)
    val runtime = ReadyFakeRuntimeExecutor { call ->
      if (call == 1) {
        listOf(
          AgentEvent.Error("Temporary pre-submission failure."),
          AgentEvent.StreamToken(token = "Late completion must be ignored", done = true),
          AgentEvent.LoopTerminated(finalResponse = "Late completion must be ignored"),
        )
      } else {
        listOf(
          AgentEvent.RequestSubmitted,
          AgentEvent.StreamToken(token = "Recovered response", done = true),
          AgentEvent.LoopTerminated(finalResponse = "Recovered response"),
        )
      }
    }
    val viewModel = LlmChatViewModelBaseForTest(runtime, fakeSessionManager(), fakeDataStoreRepository())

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
      compose.onAllNodesWithText("Introducing").fetchSemanticsNodes().isNotEmpty()
    }

    compose.onNodeWithContentDescription("Prompt input").performTextInput("Recover this turn")
    compose.onNodeWithContentDescription("Send prompt").performClick()
    compose.waitUntil(timeoutMillis = 10_000) {
      compose.onAllNodesWithText("Temporary pre-submission failure.").fetchSemanticsNodes().isNotEmpty()
    }
    compose.waitUntil(timeoutMillis = 10_000) { !viewModel.uiState.value.inProgress }
    assertEquals(1, runtime.requestCount)
    val transcriptMatchesBeforeRetry = viewModel.getMessages(selection.identity)
      .filterIsInstance<ChatMessageText>()
      .count { it.side == ChatSide.USER && it.content == "Recover this turn" }
    assertEquals(1, transcriptMatchesBeforeRetry)
    assertEquals(0, compose.onAllNodesWithText("Late completion must be ignored").fetchSemanticsNodes().size)

    compose.onNodeWithContentDescription("Send prompt").performClick()
    compose.waitUntil(timeoutMillis = 10_000) { runtime.requestCount == 2 }
    compose.waitUntil(timeoutMillis = 10_000) {
      compose.onAllNodesWithText("Recovered response", substring = true).fetchSemanticsNodes().isNotEmpty()
    }
    compose.waitUntil(timeoutMillis = 10_000) { !viewModel.uiState.value.inProgress }
    assertEquals(2, runtime.requestCount)
    assertEquals(
      transcriptMatchesBeforeRetry,
      viewModel.getMessages(selection.identity)
        .filterIsInstance<ChatMessageText>()
        .count { it.side == ChatSide.USER && it.content == "Recover this turn" },
    )
  }

  @Test
  fun completedResponseRemainsSuccessfulWhenPersistenceFails() {
    val task = Task(
      id = BuiltInTaskId.LLM_AGENT_CHAT,
      label = "Agent Chat",
      category = Category.LLM,
      description = "Synthetic Agent Chat task",
      models = mutableListOf(),
      textInputPlaceHolderRes = R.string.chat_textinput_placeholder,
    )
    val model = cloudAgentTestModel()
    val selection = ChatModelSelection.Cloud(model)
    val runtime = ReadyFakeRuntimeExecutor()
    val saveAttempts = AtomicInteger()
    val sessionManager = fakeSessionManager(failSaves = true, saveAttempts = saveAttempts)
    val viewModel = LlmChatViewModelBaseForTest(runtime, sessionManager, fakeDataStoreRepository())

    compose.setContent {
      GalleryTheme {
        CloudChatScreen(
          task = task,
          selection = selection,
          viewModel = viewModel,
          paidOrUnknownCostAcknowledged = true,
          onBack = {},
        )
      }
    }
    compose.waitUntil(timeoutMillis = 10_000) {
      compose.onAllNodesWithText("Introducing").fetchSemanticsNodes().isNotEmpty()
    }

    compose.onNodeWithContentDescription("Prompt input").performTextInput("Keep completed response")
    compose.onNodeWithContentDescription("Send prompt").performClick()
    compose.waitUntil(timeoutMillis = 10_000) {
      compose.onAllNodesWithText("The response completed, but this conversation could not be saved.", substring = true)
        .fetchSemanticsNodes().isNotEmpty()
    }
    compose.waitUntil(timeoutMillis = 10_000) { !viewModel.uiState.value.inProgress }

    assertEquals(1, runtime.requestCount)
    val messages = viewModel.getMessages(selection.identity)
    assertEquals(
      1,
      messages.filterIsInstance<ChatMessageText>()
        .count { it.side == ChatSide.USER && it.content == "Keep completed response" },
    )
    assertTrue(messages.filterIsInstance<ChatMessageText>().any { it.content == "Done from fake cloud runtime" })
    assertEquals(1, messages.count { it is com.google.ai.edge.gallery.ui.common.chat.ChatMessageWarning })
    assertEquals(1, saveAttempts.get())
  }

  @Test
  fun cloudImageMessagesOpenPreviewAtSelectedImageAndDismiss() {
    val task = Task(
      id = BuiltInTaskId.LLM_AGENT_CHAT,
      label = "Agent Chat",
      category = Category.LLM,
      description = "Synthetic Agent Chat task",
      models = mutableListOf(),
      textInputPlaceHolderRes = R.string.chat_textinput_placeholder,
    )
    val model = cloudAgentTestModel()
    val selection = ChatModelSelection.Cloud(model)
    val viewModel = LlmChatViewModelBaseForTest(
      ReadyFakeRuntimeExecutor(), fakeSessionManager(), fakeDataStoreRepository(),
    )
    compose.setContent {
      GalleryTheme {
        CloudChatScreen(
          task = task,
          selection = selection,
          viewModel = viewModel,
          paidOrUnknownCostAcknowledged = true,
          onBack = {},
        )
      }
    }
    compose.waitUntil(timeoutMillis = 10_000) {
      compose.onAllNodesWithText("Introducing").fetchSemanticsNodes().isNotEmpty()
    }
    val bitmaps = List(3) { Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888) }
    viewModel.addMessage(
      selection.identity,
      ChatMessageImage(
        bitmaps = bitmaps,
        imageBitMaps = bitmaps.map { it.asImageBitmap() },
        side = ChatSide.USER,
      ),
    )
    compose.waitUntil(timeoutMillis = 10_000) {
      compose.onAllNodesWithContentDescription("User image 2 of 3").fetchSemanticsNodes().isNotEmpty()
    }

    compose.onNodeWithContentDescription("User image 2 of 3").performClick()
    compose.onNodeWithText("2 / 3").assertIsDisplayed()
    compose.onNodeWithTag("cloud_image_preview_close").performClick()
    compose.waitUntil(timeoutMillis = 10_000) {
      compose.onAllNodesWithText("2 / 3").fetchSemanticsNodes().isEmpty()
    }
  }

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
    val model = cloudAgentTestModel()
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
      compose.onAllNodesWithText("Introducing").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithText("Agent Chat").assertIsDisplayed()
    compose.onNodeWithText("Introducing").assertIsDisplayed()
    compose.onNodeWithText("Agent Skills").assertIsDisplayed()
    compose.onNodeWithText("Type message…").assertIsDisplayed()
    compose.onNodeWithContentDescription("Send prompt").assertIsDisplayed()
    compose.onNodeWithText("Native Commands").assertIsDisplayed()
    compose.onNodeWithContentDescription("Native Commands").assertIsDisplayed()
    assertEquals(1, compose.onAllNodesWithContentDescription("Native Commands").fetchSemanticsNodes().size)
    val actionBounds = compose.onNodeWithContentDescription("Native Commands").fetchSemanticsNode().boundsInRoot
    val inputBounds = compose.onNodeWithContentDescription("Prompt input").fetchSemanticsNode().boundsInRoot
    assertTrue(
      "Native Commands must be outside and immediately above the composer. " +
        "Action bounds=$actionBounds, input bounds=$inputBounds",
      actionBounds.center.y < inputBounds.center.y,
    )
    val addContentBounds = compose.onNodeWithContentDescription("Add content").fetchSemanticsNode().boundsInRoot
    assertTrue(
      "Native Commands must remain above the attachment control inside the composer. " +
        "Native bounds=$actionBounds, add-content bounds=$addContentBounds",
      actionBounds.bottom <= addContentBounds.top,
    )
    val skillsBounds = compose.onNodeWithText("Skills").fetchSemanticsNode().boundsInRoot
    assertTrue(
      "Skills must remain inside the composer below Native Commands. " +
        "Native bounds=$actionBounds, Skills bounds=$skillsBounds",
      actionBounds.bottom <= skillsBounds.top,
    )
    val composer = compose.onNodeWithTag("cloud_agent_composer")
    val composerBoundsBeforeIme = composer.fetchSemanticsNode().boundsInRoot
    compose.onNodeWithContentDescription("Prompt input").performTextInput("Hello cloud")
    compose.onNodeWithContentDescription("Send prompt").performClick()
    compose.waitUntil(timeoutMillis = 10_000) {
      runtime.requestCount == 1 &&
        compose.onAllNodesWithText("Done from fake cloud runtime").fetchSemanticsNodes().isNotEmpty()
    }
    compose.waitUntil(timeoutMillis = 10_000) { !viewModel.uiState.value.inProgress }
    compose.onNodeWithText("Done from fake cloud runtime").assertExists()
    assertEquals(0, compose.onAllNodesWithText("Cloud inference · 1 provider request").fetchSemanticsNodes().size)
    val usageToggle = compose.onNodeWithTag("cloud_usage_context_toggle")
    usageToggle.assertIsDisplayed()
    val usageToggleBounds = usageToggle.fetchSemanticsNode().boundsInRoot
    val nativeCommandsBounds = compose.onNodeWithContentDescription("Native Commands")
      .fetchSemanticsNode().boundsInRoot
    assertTrue(
      "Cloud usage toggle must sit to the right of Native Commands in the same row. " +
        "Native bounds=$nativeCommandsBounds, usage bounds=$usageToggleBounds",
      usageToggleBounds.left >= nativeCommandsBounds.right &&
        kotlin.math.abs(usageToggleBounds.center.y - nativeCommandsBounds.center.y) < 24f,
    )
    usageToggle.performClick()
    val expandedMetrics = compose.onNodeWithText("Cloud inference · 1 provider request")
    expandedMetrics.assertExists()
    // AnimatedVisibility moves the metrics into their final layout position over several frames.
    // Wait for the animation to settle before asserting relative bounds.
    compose.waitUntil(timeoutMillis = 5_000) {
      val detailsNode = compose.onAllNodesWithText("Cloud inference · 1 provider request")
        .fetchSemanticsNodes().singleOrNull() ?: return@waitUntil false
      val toggleBounds = usageToggle.fetchSemanticsNode().boundsInRoot
      val detailsBounds = detailsNode.boundsInRoot
      val composerBounds = composer.fetchSemanticsNode().boundsInRoot
      detailsBounds.top >= toggleBounds.bottom &&
        detailsBounds.bottom <= composerBounds.top
    }
    val usageToggleBoundsAfterExpansion = usageToggle.fetchSemanticsNode().boundsInRoot
    val expandedMetricsBounds = expandedMetrics.fetchSemanticsNode().boundsInRoot
    val composerBoundsWithMetrics = composer.fetchSemanticsNode().boundsInRoot
    assertTrue(
      "Expanded cloud usage details must appear below their toggle and above the composer. " +
        "Toggle bounds=$usageToggleBoundsAfterExpansion, details bounds=$expandedMetricsBounds, " +
        "composer bounds=$composerBoundsWithMetrics",
      expandedMetricsBounds.top >= usageToggleBoundsAfterExpansion.bottom &&
        expandedMetricsBounds.bottom <= composerBoundsWithMetrics.top,
    )
    // The expanded details intentionally occupy space between the prompt row and composer.
    // Collapse them before checking that Native Commands returns to its normal compact position.
    usageToggle.performClick()
    compose.waitUntil(timeoutMillis = 5_000) {
      compose.onAllNodesWithText("Cloud inference · 1 provider request").fetchSemanticsNodes().isEmpty()
    }

    compose.onNodeWithContentDescription("Prompt input").performTextInput("One more question")
    compose.onNodeWithContentDescription("Send prompt").performClick()
    compose.waitUntil(timeoutMillis = 10_000) {
      compose.onAllNodesWithText("Done from fake cloud runtime").fetchSemanticsNodes().size == 2
    }

    compose.onNodeWithContentDescription("Prompt input").performClick()
    // Some hosted API 35 emulator images have no functioning software IME. Keep the
    // composer geometry assertions deterministic there, while still checking the real
    // keyboard-to-composer spacing whenever the emulator exposes an IME.
    val imeVisible = runCatching {
      compose.waitUntil(timeoutMillis = 3_000) {
        compose.activity.window.decorView.rootWindowInsets
          ?.isVisible(android.view.WindowInsets.Type.ime()) == true
      }
    }.isSuccess
    val composerBoundsAfterFocus = composer.fetchSemanticsNode().boundsInRoot
    assertEquals(composerBoundsBeforeIme.width, composerBoundsAfterFocus.width, 0.5f)
    assertEquals(composerBoundsBeforeIme.height, composerBoundsAfterFocus.height, 0.5f)
    val rootBottom = compose.onRoot().fetchSemanticsNode().boundsInRoot.bottom
    assertTrue(composerBoundsAfterFocus.bottom <= rootBottom)
    if (imeVisible) {
      val imeBottomInset = requireNotNull(compose.activity.window.decorView.rootWindowInsets)
        .getInsets(android.view.WindowInsets.Type.ime()).bottom
      val keyboardTop = rootBottom - imeBottomInset
      val composerToKeyboardGap = keyboardTop - composerBoundsAfterFocus.bottom
      val maxExpectedGapPx = 16f * compose.activity.resources.displayMetrics.density
      assertTrue(
        "Cloud composer should sit close to the keyboard, matching local Gemma. " +
          "Composer bottom=${composerBoundsAfterFocus.bottom}, keyboard top=$keyboardTop, " +
          "gap=${composerToKeyboardGap}px, maximum=${maxExpectedGapPx}px",
        composerToKeyboardGap in 0f..maxExpectedGapPx,
      )
    }
    compose.activity.runOnUiThread {
      compose.activity.currentFocus?.clearFocus()
      (compose.activity.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
        .hideSoftInputFromWindow(compose.activity.window.decorView.windowToken, 0)
    }
    compose.waitUntil(timeoutMillis = 10_000) {
      compose.activity.window.decorView.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) != true
    }
    assertEquals(
      composerBoundsBeforeIme.height,
      composer.fetchSemanticsNode().boundsInRoot.height,
      0.5f,
    )
    compose.onNodeWithContentDescription("Native Commands").assertIsDisplayed()
    assertEquals(1, compose.onAllNodesWithContentDescription("Native Commands").fetchSemanticsNodes().size)
    val actionBoundsAfterMessages =
      compose.onNodeWithContentDescription("Native Commands").fetchSemanticsNode().boundsInRoot
    val composerBoundsAfterMessages = composer.fetchSemanticsNode().boundsInRoot
    val actionToComposerGapBeforeMessages = composerBoundsBeforeIme.top - actionBounds.bottom
    val actionToComposerGapAfterMessages =
      composerBoundsAfterMessages.top - actionBoundsAfterMessages.bottom
    assertEquals(
      "Native Commands must retain its position immediately above the composer after messages. " +
        "Initial action=$actionBounds, initial composer=$composerBoundsBeforeIme, " +
        "current action=$actionBoundsAfterMessages, current composer=$composerBoundsAfterMessages",
      actionToComposerGapBeforeMessages,
      actionToComposerGapAfterMessages,
      0.5f,
    )
    assertEquals(actionBounds.left, actionBoundsAfterMessages.left, 0.5f)
    compose.onNodeWithText("Native Commands").performClick()
    compose.onNodeWithText("Choose a native command. These are routed deterministically without model interpretation.")
      .assertIsDisplayed()
    compose.onNodeWithText("Launch App by Package").assertExists()
  }
}

private fun cloudAgentTestModel(): CloudModel {
  val observedAt = System.currentTimeMillis()
  fun evidence(status: String = "VERIFIED", field: String) =
    CloudRegistryFieldEvidence(
      status = status,
      confidence = "HIGH",
      sources = listOf("https://example.test/$field"),
      note = "Fresh exact-model test-fixture evidence.",
      observedAtEpochMillis = observedAt,
    )
  return CloudModel(
    provider = CloudProvider.GEMINI_DEVELOPER,
    id = "synthetic-agent-model",
    displayName = "Synthetic Agent Model",
    pricing = CloudModelPricing(PricingClass.FREE, observedAtEpochMillis = observedAt),
    pricingObservedAtEpochMillis = observedAt,
    capabilities = CloudModelCapabilities(
      inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
      outputModalities = setOf(ModelModality.TEXT),
      functionCalling = CapabilitySupport.SUPPORTED,
      maxOutputTokens = 128,
    ),
    availability = CloudModelAvailability.AVAILABLE,
    availabilityObservedAtEpochMillis = observedAt,
    supportedGenerationMethods = setOf("generateContent"),
    generationMethodsReported = true,
    chatCompatibility = CloudChatCompatibility.CHAT_COMPATIBLE,
    registryMetadata = CloudRegistryPickerMetadata(
      stableRecordId = "test-synthetic-agent-model",
      exactModelId = "synthetic-agent-model",
      confidence = "HIGH",
      reviewStatus = "REVIEWED",
      catalogListingState = "AVAILABLE",
      providerApiCapabilitiesJson = "{}",
      galleryAdapterSupport = "TEST_FIXTURE",
      accountAccess = "UNKNOWN",
      observedAtEpochMillis = observedAt,
      fieldEvidence = mapOf(
        "canonical_model_id" to evidence(status = "VERIFIED", field = "model-id"),
        "input_modalities" to evidence(field = "input-modalities"),
        "output_modalities" to evidence(field = "output-modalities"),
        "function_calling_support" to evidence(field = "function-calling"),
      ),
      unresolvedFields = emptySet(),
    ),
  )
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

private class ReadyFakeRuntimeExecutor(
  private val eventsForRequest: ((Int) -> List<AgentEvent>)? = null,
) : AgentRuntimeExecutor {
  @Volatile var requestCount: Int = 0
    private set
  override suspend fun initialize(
    context: Context,
    config: AgentRuntimeConfig,
    onDone: (errorMsg: String) -> Unit,
  ) = onDone("")

  override fun executeStream(context: AgentExecutionContext, request: AgentRequest): Flow<AgentEvent> {
    requestCount++
    val events = eventsForRequest?.invoke(requestCount) ?: listOf(
      AgentEvent.RequestSubmitted,
      AgentEvent.CloudMetrics(
        CloudInferenceMetrics(
          requestCount = 1,
          inputTokens = 12,
          outputTokens = 7,
          totalTokens = 19,
          latestPromptTokens = 12,
          elapsedMillis = 42,
        )
      ),
      AgentEvent.StreamToken(token = "Done from fake cloud runtime", done = true),
      AgentEvent.LoopTerminated(finalResponse = "Done from fake cloud runtime"),
    )
    return flowOf(*events.toTypedArray())
  }

  override suspend fun execute(context: AgentExecutionContext, request: AgentRequest) =
    AgentResponse(output = "")

  override fun interrupt() = Unit

  override suspend fun resetSession(config: AgentRuntimeConfig) = Unit

  override fun cleanUp(onDone: () -> Unit) = onDone()
}

private fun fakeSessionManager(
  failSaves: Boolean = false,
  saveAttempts: AtomicInteger = AtomicInteger(),
): LlmSessionManager {
  val activeSessionId = AtomicReference<String?>(null)
  return Proxy.newProxyInstance(
    LlmSessionManager::class.java.classLoader,
    arrayOf(LlmSessionManager::class.java),
  ) { proxy, method, args ->
    when (method.name) {
      "getActiveSessionId" -> activeSessionId.get()
      "setActiveSessionId" -> activeSessionId.set(args?.firstOrNull() as? String)
      "getChatSessions" -> emptyFlow<List<ChatSessionProto>>()
      "saveSessionHistory" -> {
        saveAttempts.incrementAndGet()
        if (failSaves) throw IllegalStateException("Synthetic session persistence failure")
        Unit
      }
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

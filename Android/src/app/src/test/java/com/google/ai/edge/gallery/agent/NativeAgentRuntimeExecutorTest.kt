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

package com.google.ai.edge.gallery.agent

import com.google.ai.edge.gallery.agent.coordinator.AgentMessage
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudOperation
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.CloudProviderErrorKind
import com.google.ai.edge.gallery.data.cloud.CloudProviderException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

class NativeAgentRuntimeExecutorTest {
  @Test
  fun compactRoutingGuidancePreservesExplicitBackendIdentityAndForbidsFallback() {
    val instruction = buildAgentSystemInstruction("Existing system context")

    assertTrue(instruction.startsWith("Existing system context"))
    assertTrue(instruction.contains("android_device_info"))
    assertTrue(instruction.contains("android_system_controls"))
    assertTrue(instruction.contains("android_connectivity"))
    assertTrue(instruction.contains("android_communications"))
    assertTrue(instruction.contains("android_security"))
    assertTrue(instruction.contains("android_media"))
    assertTrue(instruction.contains("android_downloads"))
    assertTrue(instruction.contains("termux_api is allowlist-only"))
    assertTrue(instruction.contains("Preserve TERMUX/SHIZUKU/TERMUX_RISH identity"))
    assertTrue(instruction.contains("No backend substitution or shell fallback"))
    assertTrue(instruction.contains("fail closed on denial, dismissal, timeout, cancellation, stale handles, or provider errors"))
    assertTrue(instruction.contains("Claim completion only with this turn's successful authoritative result for that operation"))
    assertTrue(instruction.contains("Otherwise state not completed; never infer success or rely on earlier turns"))
  }

  @Test
  fun authoritativeTranscriptPreservesCurrentTurnToolOutputVerbatim() {
    val messages = listOf(
      AgentMessage(AgentMessage.Role.USER, content = "Earlier turn"),
      AgentMessage(
        AgentMessage.Role.TOOL,
        content = "modelIdentifier=OLD-VALUE",
        toolName = "android_control",
      ),
      AgentMessage(AgentMessage.Role.USER, content = "Current turn"),
      AgentMessage(
        AgentMessage.Role.TOOL,
        content = "modelIdentifier=SM-G991U\nstatus=AVAILABLE",
        toolName = "android_control",
      ),
      AgentMessage(
        AgentMessage.Role.TOOL,
        content = "line-1\n...[TRUNCATED original_chars=50000]...\nline-9",
        toolName = "execute_shell",
      ),
      AgentMessage(
        AgentMessage.Role.TOOL,
        content = "unrelated",
        toolName = "other_tool",
      ),
    )

    val transcript = formatAuthoritativeToolResults(messages)

    assertTrue(transcript.orEmpty().contains("modelIdentifier=SM-G991U\nstatus=AVAILABLE"))
    assertTrue(transcript.orEmpty().contains("TRUNCATED original_chars=50000"))
    assertFalse(transcript.orEmpty().contains("OLD-VALUE"))
    assertFalse(transcript.orEmpty().contains("unrelated"))
  }

  @Test
  fun noAuthoritativeToolsProducesNoTranscript() {
    val messages = listOf(AgentMessage(AgentMessage.Role.USER, content = "Hello"))
    assertTrue(formatAuthoritativeToolResults(messages) == null)
  }

  @Test
  fun providerHttpRejectionsAreDefinitiveFailuresAfterSubmission() {
    listOf(400, 401, 403, 404, 429, 503).forEach { status ->
      val failure = CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER,
        status,
        "Provider rejected request.",
      )
      assertEquals(
        AgentEvent.FailureOutcome.FAILED,
        classifyAgentFailureOutcome(requestSubmitted = true, toolExecutionStarted = false, error = failure),
      )
    }
  }

  @Test
  fun transportFailuresRemainUncertainAfterSubmission() {
    assertEquals(
      AgentEvent.FailureOutcome.UNCERTAIN,
      classifyAgentFailureOutcome(true, false, IOException("socket closed")),
    )
    val wrappedTransportFailure = CloudProviderException(
      CloudProvider.GEMINI_DEVELOPER,
      null,
      "Cloud streaming network transport failed.",
      errorKindOverride = CloudProviderErrorKind.NETWORK,
    )
    assertEquals(
      AgentEvent.FailureOutcome.UNCERTAIN,
      classifyAgentFailureOutcome(true, false, wrappedTransportFailure),
    )
  }

  @Test
  fun toolExecutionKeepsDuplicateEffectProtectionEvenAfterProviderRejection() {
    val failure = CloudProviderException(CloudProvider.GEMINI_DEVELOPER, 404, "Model unavailable.")
    assertEquals(
      AgentEvent.FailureOutcome.UNCERTAIN,
      classifyAgentFailureOutcome(true, true, failure),
    )
  }

  @Test
  fun localFailureBeforeSubmissionIsSafeToRetry() {
    assertEquals(
      AgentEvent.FailureOutcome.FAILED,
      classifyAgentFailureOutcome(false, false, IllegalStateException("Local setup failed.")),
    )
  }

  @Test
  fun compactShellRoutingGuidanceIsPresentWithoutAnExistingSystemInstruction() {
    val instruction = buildAgentSystemInstruction(null)

    assertTrue(instruction.contains("ROUTING"))
    assertTrue(instruction.contains("TERMUX_RISH"))
    assertTrue(instruction.contains("No backend substitution or shell fallback"))
  }

  @Test
  fun runtimeIdleBarrierWaitsForActiveExecutionCleanup() = runBlocking {
    val activeJob = AtomicReference<Job?>(null)
    val execution = Job()
    activeJob.set(execution)

    val waiter = async {
      awaitAgentExecutionIdle(activeJob)
      true
    }
    yield()
    assertFalse(waiter.isCompleted)

    execution.complete()
    assertTrue(waiter.await())
  }

  @Test
  fun activeExecutionLeaseRejectsConcurrentCollectorsUntilReleased() {
    val activeJob = AtomicReference<Job?>(null)
    val first = Job()
    val second = Job()

    assertTrue(tryAcquireAgentExecution(activeJob, first))
    assertFalse(tryAcquireAgentExecution(activeJob, second))
    assertTrue(activeJob.compareAndSet(first, null))
    assertTrue(tryAcquireAgentExecution(activeJob, second))

    first.cancel()
    second.cancel()
  }

  @Test
  fun askImageBypassesDeterministicNativeIntentRoutingEvenWithoutAttachments() {
    assertFalse(
      shouldResolveDeterministicIntent(
        taskId = com.google.ai.edge.gallery.data.BuiltInTaskId.LLM_ASK_IMAGE,
        hasAttachments = false,
        agentToolsAvailable = true,
      ),
    )
    assertTrue(
      shouldResolveDeterministicIntent(
        taskId = "llm_chat",
        hasAttachments = false,
        agentToolsAvailable = true,
      ),
    )
    assertFalse(
      shouldResolveDeterministicIntent(
        taskId = "llm_chat",
        hasAttachments = true,
        agentToolsAvailable = true,
      ),
    )
    assertFalse(
      shouldResolveDeterministicIntent(
        taskId = "llm_chat",
        hasAttachments = false,
        agentToolsAvailable = false,
      ),
    )
  }

  @Test
  fun askImageRuntimeAcceptsMatchingCloudIdentityAndImageAttachments() {
    val config = askImageCloudConfig()
    validateAskImageRuntimeRequest(config, askImageRequest())
  }

  @Test
  fun askImageRuntimeRejectsMismatchedProviderModelSessionAndOperation() {
    val config = askImageCloudConfig()
    val valid = askImageRequest()
    val metadata = valid.metadata
    listOf(
      metadata + (AgentRequest.ASK_IMAGE_PROVIDER to "openrouter"),
      metadata + (AgentRequest.ASK_IMAGE_MODEL to "another-model"),
      metadata + (AgentRequest.ASK_IMAGE_SESSION to "stale-session"),
      metadata + (AgentRequest.ASK_IMAGE_OPERATION to "GENERATION"),
      metadata + (AgentRequest.CLOUD_OPERATION to CloudOperation.IMAGE_EDITING.name),
    ).forEach { invalidMetadata ->
      assertThrowsIllegalArgument {
        validateAskImageRuntimeRequest(config, valid.copy(metadata = invalidMetadata))
      }
    }
  }

  @Test
  fun askImageRuntimeRejectsEmptyTurnWithoutPromptOrImage() {
    val valid = askImageRequest()
    assertThrowsIllegalArgument {
      validateAskImageRuntimeRequest(
        askImageCloudConfig(),
        valid.copy(query = "", attachments = emptyList()),
      )
    }
  }

  @Test
  fun askImageRuntimeRejectsNonImageAndExcessiveAttachments() {
    val config = askImageCloudConfig()
    val valid = askImageRequest()
    assertThrowsIllegalArgument {
      validateAskImageRuntimeRequest(
        config,
        valid.copy(attachments = listOf(Attachment.AudioBytes(byteArrayOf(1)))),
      )
    }
    assertThrowsIllegalArgument {
      validateAskImageRuntimeRequest(
        config,
        valid.copy(attachments = List(11) { Attachment.ImageUri("content://image/$it") }),
      )
    }
  }

  private fun askImageCloudConfig() =
    AgentRuntimeConfig(
      taskId = com.google.ai.edge.gallery.data.BuiltInTaskId.LLM_ASK_IMAGE,
      cloudModel = CloudModel(
        provider = CloudProvider.GEMINI_DEVELOPER,
        id = "gemini-test-model",
        displayName = "Gemini test model",
      ),
    )

  private fun askImageRequest(): AgentRequest =
    AgentRequest(
      query = "Describe this image",
      attachments = listOf(Attachment.ImageUri("content://image/1", mimeType = "image/png")),
      metadata = mapOf(
        AgentRequest.SESSION_ID to "ask-image-session",
        AgentRequest.CLOUD_OPERATION to CloudOperation.IMAGE_UNDERSTANDING.name,
        AgentRequest.ASK_IMAGE_BACKEND to "CLOUD",
        AgentRequest.ASK_IMAGE_PROVIDER to "gemini_developer",
        AgentRequest.ASK_IMAGE_MODEL to "gemini-test-model",
        AgentRequest.ASK_IMAGE_SESSION to "ask-image-session",
        AgentRequest.ASK_IMAGE_OPERATION to "UNDERSTANDING",
      ),
    )

  private fun assertThrowsIllegalArgument(block: () -> Unit) {
    try {
      block()
    } catch (_: IllegalArgumentException) {
      return
    }
    throw AssertionError("Expected IllegalArgumentException.")
  }

  @Test
  fun cloudRuntimeConfigUsesProviderNativeModelWithoutLocalModel() {
    val cloudModel = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-test-model",
      displayName = "Gemini test model",
    )

    val config = AgentRuntimeConfig(taskId = "test", cloudModel = cloudModel)

    assertTrue(config.model == null)
    assertTrue(config.cloudModel == cloudModel)
  }

  @Test
  fun runtimeConfigRejectsMissingModelSelection() {
    var rejected = false
    try {
      AgentRuntimeConfig(taskId = "test")
    } catch (error: IllegalArgumentException) {
      rejected = error.message?.contains("exactly one") == true
    }

    assertTrue(rejected)
  }

}

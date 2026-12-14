/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */

package com.google.ai.edge.gallery.agent.coordinator

import com.google.ai.edge.gallery.agent.AgentRuntimeConfig
import com.google.ai.edge.gallery.data.cloud.CloudChatMessage
import com.google.ai.edge.litertlm.ToolProvider
import java.io.Closeable

/**
 * Lifecycle-capable, optional model session. Native deterministic execution must not depend on
 * creating this session. Implementations may interpret requests and return structured tool requests,
 * but must never execute tools themselves.
 */
interface OptionalAgentModelSession : AgentModel, Closeable {
  fun visibleToolNames(): Set<String>
  suspend fun currentTokenCount(): Int
  suspend fun selectGroup(groupId: String): Boolean
  fun lastGroupSwitchFailureReason(): String?
  fun interrupt()

  /** Structured provider transcript when this session supports portable conversation history. */
  fun conversationHistory(): List<CloudChatMessage>? = null
}

/** Inputs required to create an optional model session, without binding the runtime to LiteRT-LM. */
data class OptionalAgentModelSessionRequest(
  val runtimeConfig: AgentRuntimeConfig,
  val nativeTools: AgentToolRegistry,
  val visibleTools: AgentToolRegistry,
  val initialGroupIds: Set<String>,
  val systemInstruction: String,
  val additionalToolProviders: List<ToolProvider>,
)

/** Injectable construction boundary for model sessions. */
fun interface OptionalAgentModelSessionFactory {
  fun create(request: OptionalAgentModelSessionRequest): OptionalAgentModelSession
}

/** Normalize provider-construction failures at the adapter boundary, including injected factories. */
fun createOptionalAgentModelSession(
  factory: OptionalAgentModelSessionFactory,
  request: OptionalAgentModelSessionRequest,
): OptionalAgentModelSession {
  try {
    return factory.create(request)
  } catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
  } catch (failure: OptionalAgentModelInitializationException) {
    throw failure
  } catch (failure: OptionalAgentModelUnavailableException) {
    throw failure
  } catch (failure: Exception) {
    throw OptionalAgentModelInitializationException(cause = failure)
  }
}

/** Typed, user-safe failure when the optional model is unavailable. */
class OptionalAgentModelUnavailableException(
  message: String = "The optional language model is unavailable. Deterministic native commands remain available.",
  cause: Throwable? = null,
) : IllegalStateException(message, cause)

/** Typed failure while preparing an optional model session; native commands remain independent. */
class OptionalAgentModelInitializationException(
  message: String = "The optional language model could not initialize. Deterministic native commands remain available.",
  cause: Throwable? = null,
) : IllegalStateException(message, cause)


/** Best-effort teardown for an optional provider; failure must not disrupt deterministic commands. */
internal fun closeOptionalAgentModelSessionSafely(
  session: OptionalAgentModelSession,
  onFailure: (Exception) -> Unit = {},
): Boolean {
  return try {
    session.close()
    true
  } catch (failure: Exception) {
    runCatching { onFailure(failure) }
    false
  }
}

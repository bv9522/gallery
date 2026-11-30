/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */

package com.google.ai.edge.gallery.agent.coordinator

import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OptionalAgentModelSessionTest {
  @Test
  fun injectedSessionCanServeCoordinatorWithoutVendorSpecificRuntime() = kotlinx.coroutines.runBlocking {
    val session = FakeOptionalSession()
    val coordinator = AgentCoordinator(session, AgentToolRegistry(emptyList()))

    val result = coordinator.run("Explain this safely")

    assertEquals(AgentRunStatus.COMPLETED, result.status)
    assertEquals("Fake adapter response", result.finalText)
    assertEquals(1, session.generateCalls)
    assertTrue(session.visibleToolNames().isEmpty())
  }

  @Test
  fun unavailableModelFailureStatesNativeCommandsRemainAvailable() {
    val failure = OptionalAgentModelUnavailableException()

    assertTrue(failure.message.orEmpty().contains("Deterministic native commands remain available"))
  }

  @Test
  fun initializationFailureIsTypedAndPreservesCause() {
    val cause = IllegalStateException("provider initialization failure")
    val failure = OptionalAgentModelInitializationException(cause = cause)

    assertTrue(failure.message.orEmpty().contains("Deterministic native commands remain available"))
    assertEquals(cause, failure.cause)
  }

  private class FakeOptionalSession : OptionalAgentModelSession {
    var generateCalls = 0
    var closed = false

    override suspend fun generate(messages: List<AgentMessage>): AgentModelResponse {
      generateCalls++
      return AgentModelResponse.FinalAnswer("Fake adapter response")
    }

    override fun visibleToolNames(): Set<String> = emptySet()

    override suspend fun currentTokenCount(): Int = 0

    override suspend fun selectGroup(groupId: String): Boolean = false

    override fun lastGroupSwitchFailureReason(): String? = "fake_adapter"

    override fun interrupt() = Unit

    override fun close() {
      closed = true
    }
  }
}

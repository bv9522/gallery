/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */

package com.google.ai.edge.gallery.agent.coordinator

import com.google.ai.edge.gallery.agent.AgentRuntimeConfig
import com.google.ai.edge.gallery.data.Model
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OptionalAgentModelSessionTest {
  @Test
  fun injectedFactoryReturnsModelNeutralSession() {
    val session = FakeOptionalSession()
    val registry = AgentToolRegistry(emptyList())
    val request = OptionalAgentModelSessionRequest(
      runtimeConfig = AgentRuntimeConfig(model = Model(name = "fake"), taskId = "test"),
      nativeTools = registry,
      visibleTools = registry,
      initialGroupIds = emptySet(),
      systemInstruction = "",
      additionalToolProviders = emptyList(),
    )
    var factoryInvoked = false
    val factory = OptionalAgentModelSessionFactory {
      factoryInvoked = true
      session
    }

    assertEquals(session, factory.create(request))
    assertTrue(factoryInvoked)
  }

  @Test
  fun injectedSessionCanServeCoordinatorWithoutVendorSpecificRuntime() = kotlinx.coroutines.runBlocking {
    val session = FakeOptionalSession()
    val coordinator = AgentCoordinator(session, AgentToolRegistry(emptyList()))

    val result = coordinator.run("Explain this safely")

    assertEquals(AgentRunStatus.COMPLETED, result.status)
    assertEquals("Fake adapter response", result.finalText)
    assertEquals(1, session.generateCalls)
    assertTrue(session.visibleToolNames().isEmpty())
    session.close()
    assertTrue(session.closed)
  }

  @Test
  fun injectedFactoryFailureIsNormalizedToTypedInitializationError() {
    val cause = IllegalStateException("provider exploded")
    val registry = AgentToolRegistry(emptyList())
    val request = OptionalAgentModelSessionRequest(
      runtimeConfig = AgentRuntimeConfig(model = Model(name = "fake"), taskId = "test"),
      nativeTools = registry,
      visibleTools = registry,
      initialGroupIds = emptySet(),
      systemInstruction = "",
      additionalToolProviders = emptyList(),
    )

    val failure = try {
      createOptionalAgentModelSession(
        OptionalAgentModelSessionFactory { throw cause },
        request,
      )
      throw AssertionError("Factory failure should propagate")
    } catch (error: OptionalAgentModelInitializationException) {
      error
    }

    assertEquals(cause, failure.cause)
    assertTrue(failure.message.orEmpty().contains("Deterministic native commands remain available"))
  }

  @Test
  fun injectedFactoryCancellationIsNotConvertedToInitializationFailure() {
    val registry = AgentToolRegistry(emptyList())
    val request = OptionalAgentModelSessionRequest(
      runtimeConfig = AgentRuntimeConfig(model = Model(name = "fake"), taskId = "test"),
      nativeTools = registry,
      visibleTools = registry,
      initialGroupIds = emptySet(),
      systemInstruction = "",
      additionalToolProviders = emptyList(),
    )

    val cancellation = kotlinx.coroutines.CancellationException("cancelled")
    try {
      createOptionalAgentModelSession(
        OptionalAgentModelSessionFactory { throw cancellation },
        request,
      )
      throw AssertionError("Cancellation should propagate")
    } catch (error: kotlinx.coroutines.CancellationException) {
      assertEquals(cancellation, error)
    }
  }

  @Test
  fun closeFailureIsContainedAndReportedToCleanupObserver() {
    val session = FakeOptionalSession().apply {
      closeFailure = IllegalStateException("teardown failed")
    }
    var reported: Exception? = null

    val closed = closeOptionalAgentModelSessionSafely(session) { reported = it }

    assertEquals(false, closed)
    assertEquals(session.closeFailure, reported)
    assertTrue(session.closeAttempted)
  }

  @Test
  fun typedModelUnavailableFailureIsPreservedByFactoryBoundary() {
    val registry = AgentToolRegistry(emptyList())
    val request = OptionalAgentModelSessionRequest(
      runtimeConfig = AgentRuntimeConfig(model = Model(name = "fake"), taskId = "test"),
      nativeTools = registry,
      visibleTools = registry,
      initialGroupIds = emptySet(),
      systemInstruction = "",
      additionalToolProviders = emptyList(),
    )
    val unavailable = OptionalAgentModelUnavailableException()

    val actual = try {
      createOptionalAgentModelSession(
        OptionalAgentModelSessionFactory { throw unavailable },
        request,
      )
      throw AssertionError("Unavailable provider error should propagate")
    } catch (error: OptionalAgentModelUnavailableException) {
      error
    }

    assertEquals(unavailable, actual)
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
    var closeAttempted = false
    var closeFailure: Exception? = null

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
      closeAttempted = true
      closeFailure?.let { throw it }
      closed = true
    }
  }
}

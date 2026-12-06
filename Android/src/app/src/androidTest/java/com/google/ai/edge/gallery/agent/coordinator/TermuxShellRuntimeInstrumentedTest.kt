/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */

package com.google.ai.edge.gallery.agent.coordinator

import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.ai.edge.gallery.termux.TermuxRunCommandClient
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * Exercises the shared shell tool runtime directly, without creating or invoking a Gemma session.
 *
 * The approval policy is deliberately test-local: production approval behavior is unchanged.
 * The test captures both process-group IDs while the command is running, then independently
 * checks those groups and the supervisor directory after the real Termux transport returns.
 */
@RunWith(AndroidJUnit4::class)
class TermuxShellRuntimeInstrumentedTest {
  @Test
  fun modelFreeTwoSecondTimeoutStopsBothProcessGroupsAndRemovesSupervisorDirectory() = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    @Suppress("DEPRECATION")
    val installed = runCatching {
      context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
    }.isSuccess
    assumeTrue("Termux is not installed; skipping the runtime timeout test.", installed)
    assumeTrue(
      "RUN_COMMAND permission is not granted; skipping the runtime timeout test.",
      context.checkSelfPermission(TERMUX_RUN_COMMAND_PERMISSION) == PackageManager.PERMISSION_GRANTED,
    )

    val client = TermuxRunCommandClient(context)
    val markerPath = "$TERMUX_HOME/.android-mcp-t07-pgid-" +
      UUID.randomUUID().toString().replace("-", "")
    val command = "ps -o pgid= -p \$\$ | tr -d '[:space:]' > '$markerPath'; sleep 5"
    val router = ShellExecutionRouter(
      mapOf(ShellExecutionBackend.TERMUX to TermuxShellTransport(client))
    )
    val tool = UnifiedShellTool(router, ShellExecutionApprovalPolicy { request ->
      assertEquals(ShellExecutionBackend.TERMUX, request.backend)
      assertEquals(command, request.command)
      assertEquals(2_000L, request.timeoutMs)
      true
    })
    val executor = AgentToolExecutor(AgentToolRegistry(listOf(tool)))
    executor.resetBudget()

    val arguments = JsonObject().apply {
      addProperty("backend", "TERMUX")
      addProperty("command", command)
      addProperty("timeout_ms", 2_000)
      addProperty("max_output_chars", 2_048)
    }
    val execution = async {
      executor.execute(
        AgentToolInvocation(
          toolName = "execute_shell",
          arguments = arguments,
          callId = "t07-device-" + UUID.randomUUID().toString(),
        ),
        sessionId = "t07-model-free-device-test",
        userTurnId = "t07-timeout-2000ms",
      )
    }

    try {
      // Wait for this exact run's timeout process group to appear in the Termux supervisor files.
      val captureCommand =
        "for n in {1..80}; do " +
          "target=\$(cat '$markerPath' 2>/dev/null || true); " +
          "if [ -n \"\$target\" ]; then " +
          "for d in '$RUN_DIRECTORY_ROOT'/*; do " +
          "[ -d \"\$d\" ] || continue; " +
          "[ -s \"\$d/pid\" ] && [ -s \"\$d/timeout_pid\" ] || continue; " +
          "timeout_pid=\$(cat \"\$d/timeout_pid\"); " +
          "if [ \"\$timeout_pid\" = \"\$target\" ]; then " +
          "printf '%s|%s|%s' \"\$d\" \"\$(cat \"\$d/pid\")\" \"\$timeout_pid\"; " +
          "exit 0; fi; done; fi; sleep 0.05; done; printf NOT_FOUND"
      val observation = client.runBinaryTransferCommand(captureCommand, timeoutMs = 8_000L)
      val fields = observation.split('|')
      assertEquals("Expected directory and both process-group IDs; got: $observation", 3, fields.size)
      val supervisorDirectory = fields[0]
      val supervisorPid = fields[1].toLongOrNull()
        ?: throw AssertionError("Supervisor PID was not numeric: ${fields[1]}")
      val timeoutPid = fields[2].toLongOrNull()
        ?: throw AssertionError("GNU timeout PID was not numeric: ${fields[2]}")
      assertTrue("Supervisor and command process groups must be distinct.", supervisorPid != timeoutPid)

      val result = execution.await().result
      assertEquals(AgentToolOutcome.TIMED_OUT, result.outcome)
      assertFalse("A timed-out command must never be reported as successful.", result.isSuccessful)
      val details = result.shellDetails
        ?: throw AssertionError("The shell tool did not retain structured execution details.")
      assertEquals("TERMUX", details.backend)
      assertTrue("The runtime must report the 2,000 ms deadline as a timeout.", details.timedOut)
      assertFalse(
        "The runtime must not claim cleanup succeeded when termination is uncertain.",
        details.processMayStillBeRunning,
      )
      assertTrue(
        "Expected timeout exit code -1 (outer deadline) or 124 (GNU timeout), got ${details.exitCode}.",
        details.exitCode == -1 || details.exitCode == 124,
      )

      // Independent TERMUX commands inspect the original process groups after execution returned.
      val groupState = client.runBinaryTransferCommand(
        "if kill -0 -- -$supervisorPid 2>/dev/null; then s=RUNNING; else s=STOPPED; fi; " +
          "if kill -0 -- -$timeoutPid 2>/dev/null; then t=RUNNING; else t=STOPPED; fi; " +
          "printf '%s|%s' \"\$s\" \"\$t\"",
      )
      assertEquals("STOPPED|STOPPED", groupState)

      val directoryState = client.runBinaryTransferCommand(
        "if [ ! -e '$supervisorDirectory' ]; then printf REMOVED; else printf RETAINED; fi",
      )
      assertEquals("REMOVED", directoryState)
    } finally {
      if (execution.isActive) execution.cancelAndJoin()
      runCatching { client.runBinaryTransferCommand("rm -f -- '$markerPath'") }
    }
  }


  @Test
  fun modelFreeArgumentQuotingAndEmptyArgumentRoundTripsThroughTermux() = runBlocking {
    val client = requireTermuxClient()
    val values = listOf(
      "space value",
      "double \"quoted\"",
      "apostrophe ' value",
      "café 雪",
      "",
      "semi; dollar \$HOME pipe| glob*",
    )
    val command = "printf '%s\\n' " + values.joinToString(" ") { shellQuote(it) }
    val result = client.execute(
      command = command,
      workingDirectory = "~/",
      timeoutMs = 15_000L,
      maxOutputChars = 4_096,
    )

    assertTrue("Termux command failed: ${result.error} ${result.stderr}", result.succeeded)
    assertEquals(values.joinToString(separator = "\n", postfix = "\n"), result.stdout)
    assertEquals("", result.stderr)
    assertEquals(0, result.exitCode)
    assertFalse("Complete Unicode output must not be marked truncated.", result.outputTruncated)
    assertFalse(result.processMayStillBeRunning)

    val nulCommand = "printf '" + 0.toChar() + "'"
    val malformed = runCatching {
      client.execute(nulCommand, "~/", 15_000L, 1_024)
    }.exceptionOrNull()
    assertTrue("A NUL-containing command must be rejected before RUN_COMMAND.", malformed is IllegalArgumentException)
  }

  @Test
  fun modelFreeOutputContractPreservesStreamsExitCodeAndCombinedBudget() = runBlocking {
    val client = requireTermuxClient()
    val exact = client.execute(
      command = "printf 'stdout-first\\nstdout-last\\n'; " +
        "printf 'stderr-first\\nstderr-last\\n' >&2; exit 7",
      workingDirectory = "~/",
      timeoutMs = 15_000L,
      maxOutputChars = 1_024,
    )

    assertEquals(7, exact.exitCode)
    assertEquals("stdout-first\nstdout-last\n", exact.stdout)
    assertEquals("stderr-first\nstderr-last\n", exact.stderr)
    assertFalse(exact.outputTruncated)
    assertFalse(exact.processMayStillBeRunning)
    assertFalse(exact.succeeded)

    val bounded = client.execute(
      command = "head -c 4096 /dev/zero | tr '\\000' x",
      workingDirectory = "~/",
      timeoutMs = 15_000L,
      maxOutputChars = 1_024,
    )
    assertEquals(0, bounded.exitCode)
    assertEquals(1_024, bounded.stdout.length)
    assertEquals("", bounded.stderr)
    assertTrue("The transport must mark output beyond the combined budget.", bounded.outputTruncated)
    assertFalse(bounded.processMayStillBeRunning)
    assertTrue(bounded.succeeded)
  }

  @Test
  fun modelFreeCancellationStopsBothProcessGroupsAndRemovesSupervisorDirectory() = runBlocking {
    val client = requireTermuxClient()
    val markerPath = "$TERMUX_HOME/.android-mcp-t01-08-" +
      UUID.randomUUID().toString().replace("-", "")
    val command = "ps -o pgid= -p \$\$ | tr -d '[:space:]' > '$markerPath'; sleep 30"
    val execution = async {
      client.execute(command, "~/", timeoutMs = 60_000L, maxOutputChars = 2_048)
    }

    try {
      val observation = awaitSupervisor(client, markerPath)
      execution.cancelAndJoin()
      assertFalse("The cancelled execution must finish promptly.", execution.isActive)
      assertSupervisorStoppedAndCleaned(client, observation)
    } finally {
      if (execution.isActive) execution.cancelAndJoin()
      runCatching { client.runBinaryTransferCommand("rm -f -- '$markerPath'") }
    }
  }

  @Test
  fun modelFreeRepeatedExecutionCleansProcessesDescriptorsAndSupervisorDirectories() = runBlocking {
    val client = requireTermuxClient()
    for ((label, expectedExitCode) in listOf("success" to 0, "failure" to 7)) {
      val markerPath = "$TERMUX_HOME/.android-mcp-t01-09-$label-" +
        UUID.randomUUID().toString().replace("-", "")
      val body = if (label == "success") {
        "printf 'success'; sleep 8"
      } else {
        "printf 'failure' >&2; sleep 8; exit 7"
      }
      val command = "ps -o pgid= -p \$\$ | tr -d '[:space:]' > '$markerPath'; $body"
      val execution = async {
        client.execute(command, "~/", timeoutMs = 20_000L, maxOutputChars = 2_048)
      }
      try {
        val observation = awaitSupervisor(client, markerPath)
        val result = execution.await()
        assertEquals(expectedExitCode, result.exitCode)
        assertFalse(result.processMayStillBeRunning)
        assertFalse(result.outputTruncated)
        if (label == "success") {
          assertEquals("success", result.stdout)
          assertEquals("", result.stderr)
        } else {
          assertEquals("", result.stdout)
          assertEquals("failure", result.stderr)
        }
        assertSupervisorStoppedAndCleaned(client, observation)
      } finally {
        if (execution.isActive) execution.cancelAndJoin()
        runCatching { client.runBinaryTransferCommand("rm -f -- '$markerPath'") }
      }
    }

    val markerPath = "$TERMUX_HOME/.android-mcp-t01-09-cancel-" +
      UUID.randomUUID().toString().replace("-", "")
    val command = "ps -o pgid= -p \$\$ | tr -d '[:space:]' > '$markerPath'; sleep 30"
    val execution = async {
      client.execute(command, "~/", timeoutMs = 60_000L, maxOutputChars = 2_048)
    }
    try {
      val observation = awaitSupervisor(client, markerPath)
      execution.cancelAndJoin()
      assertFalse(execution.isActive)
      assertSupervisorStoppedAndCleaned(client, observation)
    } finally {
      if (execution.isActive) execution.cancelAndJoin()
      runCatching { client.runBinaryTransferCommand("rm -f -- '$markerPath'") }
    }
  }

  private fun requireTermuxClient(): TermuxRunCommandClient {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    @Suppress("DEPRECATION")
    val installed = runCatching { context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0) }.isSuccess
    assumeTrue("Termux is not installed; skipping this live transport test.", installed)
    assumeTrue(
      "RUN_COMMAND permission is not already granted; skipping without changing permissions.",
      context.checkSelfPermission(TERMUX_RUN_COMMAND_PERMISSION) == PackageManager.PERMISSION_GRANTED,
    )
    return TermuxRunCommandClient(context)
  }

  private data class SupervisorObservation(
    val directory: String,
    val supervisorPid: Long,
    val timeoutPid: Long,
  )

  private suspend fun awaitSupervisor(
    client: TermuxRunCommandClient,
    markerPath: String,
  ): SupervisorObservation {
    val captureCommand =
      "for n in {1..80}; do " +
        "target=\$(cat '$markerPath' 2>/dev/null || true); " +
        "if [ -n \"\$target\" ]; then " +
        "for d in '$RUN_DIRECTORY_ROOT'/*; do " +
        "[ -d \"\$d\" ] || continue; " +
        "[ -s \"\$d/pid\" ] && [ -s \"\$d/timeout_pid\" ] || continue; " +
        "timeout_pid=\$(cat \"\$d/timeout_pid\"); " +
        "if [ \"\$timeout_pid\" = \"\$target\" ]; then " +
        "printf '%s|%s|%s' \"\$d\" \"\$(cat \"\$d/pid\")\" \"\$timeout_pid\"; " +
        "exit 0; fi; done; fi; sleep 0.05; done; printf NOT_FOUND"
    val value = client.runBinaryTransferCommand(captureCommand, timeoutMs = 8_000L)
    val fields = value.split('|')
    assertEquals("Expected directory and both process-group IDs; got: $value", 3, fields.size)
    val supervisorPid = fields[1].toLongOrNull()
      ?: throw AssertionError("Supervisor PID was not numeric: ${fields[1]}")
    val timeoutPid = fields[2].toLongOrNull()
      ?: throw AssertionError("GNU timeout PID was not numeric: ${fields[2]}")
    assertTrue("Supervisor and command process groups must be distinct.", supervisorPid != timeoutPid)
    return SupervisorObservation(fields[0], supervisorPid, timeoutPid)
  }

  private suspend fun assertSupervisorStoppedAndCleaned(
    client: TermuxRunCommandClient,
    observation: SupervisorObservation,
  ) {
    val groupState = client.runBinaryTransferCommand(
      "if kill -0 -- -${observation.supervisorPid} 2>/dev/null; then s=RUNNING; else s=STOPPED; fi; " +
        "if kill -0 -- -${observation.timeoutPid} 2>/dev/null; then t=RUNNING; else t=STOPPED; fi; " +
        "printf '%s|%s' \"\$s\" \"\$t\"",
    )
    assertEquals("STOPPED|STOPPED", groupState)

    val directoryState = client.runBinaryTransferCommand(
      "if [ ! -e '${observation.directory}' ]; then printf REMOVED; else printf RETAINED; fi",
    )
    assertEquals("REMOVED", directoryState)

    val descriptorState = client.runBinaryTransferCommand(
      "if [ -n \"\$(ls -A '/proc/${observation.supervisorPid}/fd' 2>/dev/null)\" ] || " +
        "[ -n \"\$(ls -A '/proc/${observation.timeoutPid}/fd' 2>/dev/null)\" ]; " +
        "then printf RETAINED; else printf REMOVED; fi",
    )
    assertEquals("REMOVED", descriptorState)
  }

  private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

  private companion object {
    const val TERMUX_PACKAGE = "com.termux"
    const val TERMUX_RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"
    const val TERMUX_HOME = "/data/data/com.termux/files/home"
    const val RUN_DIRECTORY_ROOT = "/data/data/com.termux/files/usr/var/run/android-mcp"
  }
}

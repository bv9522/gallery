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
import org.junit.Assert.assertNotNull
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
        "for n in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20 21 22 23 24 25 " +
          "26 27 28 29 30 31 32 33 34 35 36 37 38 39 40 50 60 70 80; do " +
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
      val timeoutPid = fields[2].toLongOrNull()
      assertNotNull("Supervisor PID was not numeric.", supervisorPid)
      assertNotNull("GNU timeout PID was not numeric.", timeoutPid)
      assertTrue("Supervisor and command process groups must be distinct.", supervisorPid != timeoutPid)

      val result = execution.await().result
      assertEquals(AgentToolOutcome.TIMED_OUT, result.outcome)
      assertFalse("A timed-out command must never be reported as successful.", result.isSuccessful)
      val details = result.shellDetails
      assertNotNull("The shell tool must retain structured execution details.", details)
      assertEquals("TERMUX", details!!.backend)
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

  private companion object {
    const val TERMUX_PACKAGE = "com.termux"
    const val TERMUX_RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"
    const val TERMUX_HOME = "/data/data/com.termux/files/home"
    const val RUN_DIRECTORY_ROOT = "/data/data/com.termux/files/usr/var/run/android-mcp"
  }
}

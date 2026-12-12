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

package com.google.ai.edge.gallery.termux

import org.junit.Assert.assertTrue
import org.junit.Test

class TermuxSupervisorTerminationCommandTest {
  @Test
  fun terminationTargetsTimeoutAndSupervisorProcessGroups() {
    val command = buildTermuxSupervisorTerminationCommand(
      "/data/data/com.termux/files/usr/var/run/android-mcp/test-run",
    )

    assertTrue(command.contains("/timeout_pid"))
    assertTrue(command.contains("kill -TERM -- \"-\$timeout_pid\""))
    assertTrue(command.contains("kill -TERM -- \"-\$pid\""))
    assertTrue(command.contains("kill -KILL -- \"-\$timeout_pid\""))
    assertTrue(command.contains("kill -KILL -- \"-\$pid\""))
    assertTrue(command.contains("kill -0 -- \"-\$timeout_pid\""))
    assertTrue(command.contains("kill -0 -- \"-\$pid\""))
  }

  @Test
  fun timeoutGroupGetsTimeForItsConfiguredKillAfterBeforeFallbackKill() {
    val command = buildTermuxSupervisorTerminationCommand("/tmp/android-mcp/test-run")

    val timeoutTerm = command.indexOf("kill -TERM -- \"-\$timeout_pid\"")
    val supervisorTerm = command.indexOf("kill -TERM -- \"-\$pid\"")
    val gracePoll = command.indexOf("sleep 0.1")
    val timeoutKill = command.indexOf("kill -KILL -- \"-\$timeout_pid\"")
    val supervisorKill = command.indexOf("kill -KILL -- \"-\$pid\"")

    assertTrue(timeoutTerm >= 0)
    assertTrue(timeoutTerm < supervisorTerm)
    assertTrue(supervisorTerm < gracePoll)
    assertTrue(gracePoll < timeoutKill)
    assertTrue(timeoutKill < supervisorKill)
    assertTrue(command.contains("for n in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20 21 22 23 24 25"))
  }

  @Test
  fun supervisorDirectoryIsQuotedForShellSafety() {
    val command = buildTermuxSupervisorTerminationCommand("/tmp/run's directory")

    assertTrue(command.contains("'/tmp/run'\\''s directory/pid'"))
    assertTrue(command.contains("'/tmp/run'\\''s directory/timeout_pid'"))
  }
}

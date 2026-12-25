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

package com.google.ai.edge.gallery.agent.capability

import com.google.ai.edge.gallery.tools.AskNativeCapabilityPermissionAction
import com.google.ai.edge.gallery.tools.ToolAction
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelNativeCapabilityAuthorizerTest {
  @Test
  fun nonImpactCapabilitySkipsOnlyTheAdditionalGalleryConfirmation() = runBlocking {
    val channel = Channel<ToolAction>(Channel.UNLIMITED)
    val authorizer = ChannelNativeCapabilityAuthorizer(channel)

    assertTrue(authorizer.authorize(AndroidCapability.VOLUME_CONTROL, "Set media volume."))
    assertFalse(channel.tryReceive().isSuccess)
    channel.close()
    Unit
  }

  @Test
  fun approvalUsesExistingActionChannelAndExactOperationSummary() = runBlocking {
    val channel = Channel<ToolAction>(Channel.UNLIMITED)
    val authorizer = ChannelNativeCapabilityAuthorizer(channel)
    val request = async {
      authorizer.authorize(AndroidCapability.FILE_DELETE, "Delete the selected file.")
    }

    val action = channel.receive() as AskNativeCapabilityPermissionAction
    assertEquals("FILE_DELETE", action.capability)
    assertEquals("Delete the selected file.", action.summary)
    action.result.complete(true)

    assertTrue(request.await())
    channel.close()
    Unit
  }

  @Test
  fun deniedApprovalReturnsFalse() = runBlocking {
    val channel = Channel<ToolAction>(Channel.UNLIMITED)
    val authorizer = ChannelNativeCapabilityAuthorizer(channel)
    val request = async {
      authorizer.authorize(AndroidCapability.FILE_CREATE, "Create the requested file.")
    }

    (channel.receive() as AskNativeCapabilityPermissionAction).result.complete(false)

    assertFalse(request.await())
    channel.close()
    Unit
  }

  @Test
  fun closedActionChannelFailsImpactfulRequestClosed() = runBlocking {
    val channel = Channel<ToolAction>(Channel.UNLIMITED).apply { close() }
    val authorizer = ChannelNativeCapabilityAuthorizer(channel, approvalTimeoutMs = 10)

    assertFalse(authorizer.authorize(AndroidCapability.FILE_MOVE, "Move the selected file."))
  }

  @Test
  fun dismissedApprovalReturnsFalse() = runBlocking {
    val channel = Channel<ToolAction>(Channel.UNLIMITED)
    val authorizer = ChannelNativeCapabilityAuthorizer(channel)
    val request = async {
      authorizer.authorize(AndroidCapability.FILE_DELETE, "Delete the selected file.")
    }

    (channel.receive() as AskNativeCapabilityPermissionAction).result.complete(false)

    assertFalse(request.await())
    channel.close()
    Unit
  }

  @Test
  fun approvalTimeoutReturnsFalseAndCompletesPendingAction() = runBlocking {
    val channel = Channel<ToolAction>(Channel.UNLIMITED)
    val authorizer = ChannelNativeCapabilityAuthorizer(channel, approvalTimeoutMs = 20)

    val request = async {
      authorizer.authorize(AndroidCapability.FILE_CREATE, "Create the requested file.")
    }
    val action = channel.receive() as AskNativeCapabilityPermissionAction

    assertFalse(request.await())
    assertTrue(action.result.isCompleted)
    assertFalse(action.result.await())
    channel.close()
    Unit
  }

  @Test
  fun callerCancellationPropagatesAndCompletesPendingApprovalAsDenied() = runBlocking {
    val channel = Channel<ToolAction>(Channel.UNLIMITED)
    val authorizer = ChannelNativeCapabilityAuthorizer(channel, approvalTimeoutMs = 10_000)

    val request = async {
      authorizer.authorize(AndroidCapability.FILE_MOVE, "Move the selected file.")
    }
    val action = channel.receive() as AskNativeCapabilityPermissionAction
    request.cancel()

    try {
      request.await()
      throw AssertionError("Expected caller cancellation to propagate.")
    } catch (_: kotlinx.coroutines.CancellationException) {
      assertTrue(action.result.isCompleted)
      assertFalse(action.result.await())
    }
    channel.close()
    Unit
  }
}

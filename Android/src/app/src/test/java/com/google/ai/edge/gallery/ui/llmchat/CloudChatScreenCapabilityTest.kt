/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.llmchat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudChatScreenCapabilityTest {
  @Test
  fun deterministicNativeCommandsDependOnRuntimeAvailabilityNotModelFunctionCalling() {
    assertTrue(isCloudNativeCommandsEnabled(initialized = true, inProgress = false, isResettingSession = false))
    assertFalse(isCloudNativeCommandsEnabled(initialized = false, inProgress = false, isResettingSession = false))
    assertFalse(isCloudNativeCommandsEnabled(initialized = true, inProgress = true, isResettingSession = false))
    assertFalse(isCloudNativeCommandsEnabled(initialized = true, inProgress = false, isResettingSession = true))
  }
}

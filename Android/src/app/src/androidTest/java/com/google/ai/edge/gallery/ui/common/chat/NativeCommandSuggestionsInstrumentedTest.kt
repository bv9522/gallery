/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.common.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.ai.edge.gallery.agent.coordinator.NativeCommandCatalog
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeCommandSuggestionsInstrumentedTest {
  @get:Rule
  val composeRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun clickingSuggestionEmitsExactDeterministicPrompt() {
    val selectedPrompts = mutableListOf<String>()
    composeRule.setContent {
      MaterialTheme {
        NativeCommandSuggestions(onCommandSelected = { prompt -> selectedPrompts.add(prompt) })
      }
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithText("Battery status").performClick()
    assertEquals(listOf("battery status"), selectedPrompts)
  }

  @Test
  fun commandListShowsItsDeterministicRoutingExplanation() {
    composeRule.setContent {
      MaterialTheme {
        NativeCommandSuggestions(onCommandSelected = {})
      }
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithText(
      "Choose a native command. These are routed deterministically without model interpretation."
    ).assertExists()
    composeRule.onNodeWithText("Battery status").assertExists()
    composeRule.onNodeWithText("Device information").assertExists()
    assertEquals(33, NativeCommandCatalog.suggestions.size)
  }

  @Test
  fun suggestionsAreDisabledWhileNativeSubmissionIsUnavailable() {
    composeRule.setContent {
      MaterialTheme {
        NativeCommandSuggestions(enabled = false, onCommandSelected = {})
      }
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithText("Battery status").assertIsNotEnabled()
    composeRule.onNodeWithText("Device information").assertIsNotEnabled()
  }
}

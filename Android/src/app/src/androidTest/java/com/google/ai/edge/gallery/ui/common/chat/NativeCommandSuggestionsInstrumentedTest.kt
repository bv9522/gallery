/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.common.chat

import com.google.ai.edge.gallery.agent.coordinator.NativeCommandCatalog
import androidx.compose.material3.MaterialTheme
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeCommandSuggestionsInstrumentedTest {
  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun clickingSuggestionsEmitsTheirExactDeterministicPrompts() {
    val selectedPrompts = mutableListOf<String>()
    composeRule.setContent {
      MaterialTheme {
        NativeCommandSuggestions(onCommandSelected = { prompt -> selectedPrompts.add(prompt) })
      }
    }

    composeRule.onNodeWithText("Battery status").performClick()
    // Selection collapses the panel; reopen it before selecting a second command.
    composeRule.onNodeWithText("Native commands (${NativeCommandCatalog.suggestions.size})").performClick()
    composeRule.onNodeWithText("Device information").performClick()

    assertEquals(listOf("battery status", "device info"), selectedPrompts)
  }

  @Test
  fun collapsedPanelKeepsNativeCommandsDiscoverableAndCanExpand() {
    composeRule.setContent {
      MaterialTheme {
        NativeCommandSuggestions(initiallyExpanded = false, onCommandSelected = {})
      }
    }

    composeRule.onNodeWithText("Native commands (${NativeCommandCatalog.suggestions.size})").performClick()
    composeRule.onNodeWithText("Battery status").assertExists()
    composeRule.onNodeWithText("Device information").assertExists()
  }


  @Test
  fun panelCollapsesImmediatelyAfterSelectionWithoutParentStateChanges() {
    val selectedPrompts = mutableListOf<String>()
    composeRule.setContent {
      MaterialTheme {
        NativeCommandSuggestions(onCommandSelected = { selectedPrompts.add(it) })
      }
    }

    composeRule.onNodeWithText("Battery status").performClick()
    composeRule.onNodeWithText("Native commands (${NativeCommandCatalog.suggestions.size})").assertExists()
    composeRule.onNodeWithText("Battery status").assertDoesNotExist()
    assertEquals(listOf("battery status"), selectedPrompts)
  }

  @Test
  fun suggestionsAreDisabledWhileNativeSubmissionIsUnavailable() {
    composeRule.setContent {
      MaterialTheme {
        NativeCommandSuggestions(enabled = false, onCommandSelected = {})
      }
    }

    composeRule.onNodeWithText("Battery status").assertIsNotEnabled()
    composeRule.onNodeWithText("Device information").assertIsNotEnabled()
  }
}

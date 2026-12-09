/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.modelmanager

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.ai.edge.gallery.data.cloud.CloudChatCompatibility
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelAvailability
import com.google.ai.edge.gallery.data.cloud.CloudModelPricing
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.PricingClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudModelPickerInstrumentedTest {
  @get:Rule
  val composeRule = createComposeRule()

  private fun model(
    id: String,
    name: String,
    pricing: PricingClass,
    availability: CloudModelAvailability = CloudModelAvailability.AVAILABLE,
    compatibility: CloudChatCompatibility = CloudChatCompatibility.CHAT_COMPATIBLE,
  ) = CloudModel(
    provider = CloudProvider.GEMINI_DEVELOPER,
    id = id,
    displayName = name,
    pricing = CloudModelPricing(classification = pricing),
    availability = availability,
    chatCompatibility = compatibility,
  )

  @Test
  fun freeModelSelectionLaunchesImmediatelyWithoutCostAcknowledgement() {
    val free = model("free-model", "Free Model", PricingClass.FREE)
    val selections = mutableListOf<Pair<CloudModel, Boolean>>()
    composeRule.setContent {
      MaterialTheme {
        CloudModelPickerModelList(listOf(free)) { selected, acknowledged ->
          selections += selected to acknowledged
        }
      }
    }

    composeRule.onNodeWithText("Free Model").performClick()

    assertEquals(listOf(free to false), selections)
  }

  @Test
  fun paidModelRequiresExplicitConfirmationAndCancelDoesNotSelect() {
    val paid = model("paid-model", "Paid Model", PricingClass.PAID)
    val selections = mutableListOf<Pair<CloudModel, Boolean>>()
    composeRule.setContent {
      MaterialTheme {
        CloudModelPickerModelList(listOf(paid)) { selected, acknowledged ->
          selections += selected to acknowledged
        }
      }
    }

    composeRule.onNodeWithText("Paid Model").performClick()
    composeRule.onNodeWithText("Paid model").assertExists()
    assertTrue(selections.isEmpty())

    composeRule.onNodeWithText("Cancel").performClick()
    assertTrue(selections.isEmpty())

    composeRule.onNodeWithText("Paid Model").performClick()
    composeRule.onNodeWithText("I understand — continue").performClick()
    assertEquals(listOf(paid to true), selections)
  }

  @Test
  fun unknownPricingRequiresExplicitConfirmation() {
    val unknown = model("unknown-model", "Unknown Model", PricingClass.UNKNOWN)
    val selections = mutableListOf<Pair<CloudModel, Boolean>>()
    composeRule.setContent {
      MaterialTheme {
        CloudModelPickerModelList(listOf(unknown)) { selected, acknowledged ->
          selections += selected to acknowledged
        }
      }
    }

    composeRule.onNodeWithText("Unknown Model").performClick()
    composeRule.onNodeWithText("Unknown pricing").assertExists()
    assertTrue(selections.isEmpty())

    composeRule.onNodeWithText("I understand — continue").performClick()
    assertEquals(listOf(unknown to true), selections)
  }

  @Test
  fun pickerDefaultsToChatCompatibleAndCanInspectSpecializedAndUnknownEntries() {
    val chat = model("chat-model", "Chat Model", PricingClass.FREE)
    val specialized = model(
      "embedding-model", "Embedding Model", PricingClass.FREE,
      compatibility = CloudChatCompatibility.SPECIALIZED,
    )
    val unknown = model(
      "unknown-model", "Unknown Model", PricingClass.FREE,
      compatibility = CloudChatCompatibility.UNKNOWN,
    )
    val selections = mutableListOf<Pair<CloudModel, Boolean>>()
    composeRule.setContent {
      MaterialTheme {
        CloudModelPickerModelList(listOf(chat, specialized, unknown)) { selected, acknowledged ->
          selections += selected to acknowledged
        }
      }
    }

    composeRule.onNodeWithText("Chat Model").assertExists()
    assertTrue(composeRule.onAllNodesWithText("Embedding Model").fetchSemanticsNodes().isEmpty())
    composeRule.onNodeWithText("Show all models").performClick()
    composeRule.onNodeWithText("Embedding Model").assertExists()
    composeRule.onNodeWithText("Chat compatibility: specialized").assertExists()
    composeRule.onNodeWithText("Chat compatibility: unknown").assertExists()
    composeRule.onNodeWithText("Embedding Model").performClick()
    assertEquals(listOf(specialized to false), selections)
  }

  @Test
  fun unavailableModelCannotBeSelected() {
    val unavailable = model(
      "unavailable-model",
      "Unavailable Model",
      PricingClass.FREE,
      CloudModelAvailability.UNAVAILABLE,
    )
    val selections = mutableListOf<Pair<CloudModel, Boolean>>()
    composeRule.setContent {
      MaterialTheme {
        CloudModelPickerModelList(listOf(unavailable)) { selected, acknowledged ->
          selections += selected to acknowledged
        }
      }
    }

    composeRule.onNodeWithText("Unavailable Model").assertIsNotEnabled()
    assertTrue(selections.isEmpty())
  }
}

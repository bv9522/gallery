/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.modelmanager

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.ai.edge.gallery.data.cloud.CloudChatCompatibility
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelAvailability
import com.google.ai.edge.gallery.data.cloud.CloudModelCapabilities
import com.google.ai.edge.gallery.data.cloud.CloudModelPricing
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.CapabilitySupport
import com.google.ai.edge.gallery.data.cloud.ModelModality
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
    series: String? = null,
    imageInput: Boolean = false,
    functionCalling: CapabilitySupport = CapabilitySupport.UNKNOWN,
  ) = CloudModel(
    provider = CloudProvider.GEMINI_DEVELOPER,
    id = id,
    displayName = name,
    pricing = CloudModelPricing(classification = pricing),
    availability = availability,
    chatCompatibility = compatibility,
    modelSeries = series,
    capabilities = CloudModelCapabilities(
      inputModalities = buildSet { add(ModelModality.TEXT); if (imageInput) add(ModelModality.IMAGE) },
      outputModalities = setOf(ModelModality.TEXT),
      functionCalling = functionCalling,
    ),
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
    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    composeRule.onNodeWithTag("filter_category_CHAT_AND_AVAILABILITY").performClick()
    composeRule.onNodeWithTag("filter_option_CHAT_AND_AVAILABILITY_SPECIALIZED_AVAILABLE").performClick()
    composeRule.onNodeWithText("Embedding Model").assertExists()
    composeRule.onNodeWithText("Chat compatibility: specialized").assertExists()
    composeRule.onNodeWithTag("active_filter_CHAT_AND_AVAILABILITY_SPECIALIZED_AVAILABLE").performClick()
    composeRule.onNodeWithTag("filter_category_CHAT_AND_AVAILABILITY").performClick()
    composeRule.onNodeWithTag("filter_option_CHAT_AND_AVAILABILITY_UNKNOWN_AVAILABLE").performClick()
    composeRule.onNodeWithText("Chat compatibility: unknown").assertExists()
    composeRule.onNodeWithTag("active_filter_CHAT_AND_AVAILABILITY_UNKNOWN_AVAILABLE").performClick()
    composeRule.onNodeWithTag("filter_category_CHAT_AND_AVAILABILITY").performClick()
    composeRule.onNodeWithTag("filter_option_CHAT_AND_AVAILABILITY_SPECIALIZED_AVAILABLE").performClick()
    composeRule.onNodeWithText("Embedding Model").performClick()
    assertEquals(listOf(specialized to false), selections)
  }

  @Test
  fun filterCategoriesExpandWithoutChangingResultsAndClearAllRestoresCatalog() {
    val models = listOf(
      model("a", "Alpha Flash Image", PricingClass.FREE, series = "Flash", imageInput = true, functionCalling = CapabilitySupport.SUPPORTED),
      model("b", "Bravo Flash Image", PricingClass.FREE, series = "Flash", imageInput = true, functionCalling = CapabilitySupport.SUPPORTED),
      model("c", "Charlie Flash Image", PricingClass.FREE, series = "Flash", imageInput = true, functionCalling = CapabilitySupport.UNSUPPORTED),
      model("d", "Delta Pro Image", PricingClass.FREE, series = "Pro", imageInput = true, functionCalling = CapabilitySupport.SUPPORTED),
    )
    composeRule.setContent {
      MaterialTheme { CloudModelPickerModelList(models) { _, _ -> } }
    }

    composeRule.onNodeWithTag("cloud_picker_result_count").assertExists()
    assertTrue(composeRule.onAllNodesWithTag("cloud_picker_search").fetchSemanticsNodes().isEmpty())
    composeRule.onNodeWithText("Alpha Flash Image").assertExists()
    composeRule.onNodeWithText("Delta Pro Image").assertExists()
    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    listOf("CHAT_AND_AVAILABILITY", "FAMILY_AND_TYPE", "FUNCTION_CALLING", "MODALITIES", "STRUCTURED_OUTPUT")
      .forEach { category -> composeRule.onNodeWithTag("filter_category_$category").performClick() }
    composeRule.onNodeWithTag("filter_category_CHAT_AND_AVAILABILITY").performClick()
    composeRule.onNodeWithText("Alpha Flash Image").assertExists()

    composeRule.onNodeWithTag("filter_option_FAMILY_AND_TYPE_series_Flash").performClick()
    composeRule.onNodeWithTag("filter_option_FUNCTION_CALLING_function_SUPPORTED").performClick()
    composeRule.onNodeWithTag("filter_option_MODALITIES_input_IMAGE").performClick()
    composeRule.onNodeWithTag("filter_category_FAMILY_AND_TYPE").performClick()
    composeRule.onNodeWithText("Alpha Flash Image").assertExists()
    composeRule.onNodeWithText("Bravo Flash Image").assertExists()
    composeRule.onNodeWithText("Z–A").performClick()
    composeRule.onNodeWithText("Z–A").assertIsSelected()
    composeRule.onNodeWithText("A–Z").performClick()
    composeRule.onNodeWithText("A–Z").assertIsSelected()
    assertTrue(composeRule.onAllNodesWithText("Charlie Flash Image").fetchSemanticsNodes().isEmpty())
    assertTrue(composeRule.onAllNodesWithText("Delta Pro Image").fetchSemanticsNodes().isEmpty())

    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    composeRule.onNodeWithTag("active_filter_FUNCTION_CALLING_function_SUPPORTED").performClick()
    composeRule.onNodeWithText("Charlie Flash Image").assertExists()
    composeRule.onNodeWithText("Alpha Flash Image").assertExists()
    assertTrue(composeRule.onAllNodesWithText("Delta Pro Image").fetchSemanticsNodes().isEmpty())

    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    composeRule.onNodeWithTag("cloud_picker_search").performTextInput("Bravo")
    composeRule.onNodeWithText("Bravo Flash Image").assertExists()
    assertTrue(composeRule.onAllNodesWithText("Alpha Flash Image").fetchSemanticsNodes().isEmpty())
    composeRule.onNodeWithText("Clear all").performClick()
    composeRule.onNodeWithText("Alpha Flash Image").assertExists()
    composeRule.onNodeWithText("Delta Pro Image").assertExists()
    composeRule.onNodeWithTag("cloud_picker_search").assertExists()
  }

  @Test
  fun filterSectionCollapseRetainsSelectionsAndDetailsExpandIndependently() {
    val free = model("free-model", "Free Model", PricingClass.FREE, functionCalling = CapabilitySupport.SUPPORTED)
    val paid = model("paid-model", "Paid Model", PricingClass.PAID)
    composeRule.setContent {
      MaterialTheme { CloudModelPickerModelList(listOf(free, paid)) { _, _ -> } }
    }

    composeRule.onNodeWithTag("model_details_free-model").performClick()
    composeRule.onNodeWithText("Input: text").assertExists()
    composeRule.onNodeWithTag("model_details_free-model").performClick()
    assertTrue(composeRule.onAllNodesWithText("Input: text").fetchSemanticsNodes().isEmpty())

    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    composeRule.onNodeWithTag("filter_category_CHAT_AND_AVAILABILITY").performClick()
    composeRule.onNodeWithTag("filter_option_CHAT_AND_AVAILABILITY_FREE_pricing").performClick()
    assertTrue(composeRule.onAllNodesWithText("Paid Model").fetchSemanticsNodes().isEmpty())
    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    assertTrue(composeRule.onAllNodesWithTag("cloud_picker_search").fetchSemanticsNodes().isEmpty())
    composeRule.onNodeWithTag("active_filter_CHAT_AND_AVAILABILITY_FREE_pricing").assertExists()
    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    composeRule.onNodeWithTag("filter_option_CHAT_AND_AVAILABILITY_FREE_pricing").assertExists()
    composeRule.onNodeWithTag("active_filter_CHAT_AND_AVAILABILITY_FREE_pricing").performClick()
    composeRule.onNodeWithText("Paid Model").assertExists()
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

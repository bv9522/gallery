/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.modelmanager

import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.runtime.remember
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.ai.edge.gallery.data.cloud.CloudChatCompatibility
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelAvailability
import com.google.ai.edge.gallery.data.cloud.CloudModelCapabilities
import com.google.ai.edge.gallery.data.cloud.CloudModelPricing
import com.google.ai.edge.gallery.data.cloud.CloudPickerChangeManifest
import com.google.ai.edge.gallery.data.cloud.CloudPickerManifestEntry
import com.google.ai.edge.gallery.data.cloud.CloudPickerFieldChange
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

  private fun scrollPickerTo(tag: String) {
    composeRule.onNodeWithTag("cloud_picker_list").performScrollToNode(hasTestTag(tag))
  }

  private fun scrollFilterOptions(category: String, optionTag: String) {
    scrollPickerTo("filter_category_$category")
    val rowTag = if (category == "INPUT_OUTPUT") {
      "filter_options_INPUT_OUTPUT_${optionTag.substringAfterLast('_')}"
    } else {
      "filter_options_$category"
    }
    if (composeRule.onAllNodesWithTag(rowTag).fetchSemanticsNodes().isEmpty()) {
      composeRule.onNodeWithTag("filter_category_$category").performClick()
    }
    composeRule.onNodeWithTag(rowTag).performScrollToNode(hasTestTag(optionTag))
  }

  private fun scrollActiveFilter(tag: String) {
    scrollPickerTo("active_filters")
    composeRule.onNodeWithTag("active_filters").performScrollToNode(hasTestTag(tag))
  }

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
    scrollFilterOptions("CHAT_AND_AVAILABILITY", "filter_option_CHAT_AND_AVAILABILITY_SPECIALIZED_AVAILABLE")
    composeRule.onNodeWithTag("filter_option_CHAT_AND_AVAILABILITY_SPECIALIZED_AVAILABLE").performClick()
    scrollPickerTo("model_details_embedding-model")
    composeRule.onNodeWithText("Embedding Model").assertExists()
    composeRule.onNodeWithTag("model_details_embedding-model").performClick()
    composeRule.onNodeWithText("Gallery chat compatibility: Specialized workflow").assertExists()
    scrollActiveFilter("active_filter_CHAT_AND_AVAILABILITY_SPECIALIZED_AVAILABLE")
    composeRule.onNodeWithTag("active_filter_CHAT_AND_AVAILABILITY_SPECIALIZED_AVAILABLE").performClick()
    scrollFilterOptions("CHAT_AND_AVAILABILITY", "filter_option_CHAT_AND_AVAILABILITY_UNKNOWN_AVAILABLE")
    composeRule.onNodeWithTag("filter_option_CHAT_AND_AVAILABILITY_UNKNOWN_AVAILABLE").performClick()
    scrollPickerTo("model_details_unknown-model")
    composeRule.onNodeWithTag("model_details_unknown-model").performClick()
    composeRule.onNodeWithText("Gallery chat compatibility: Unknown").assertExists()
    scrollActiveFilter("active_filter_CHAT_AND_AVAILABILITY_UNKNOWN_AVAILABLE")
    composeRule.onNodeWithTag("active_filter_CHAT_AND_AVAILABILITY_UNKNOWN_AVAILABLE").performClick()
    scrollFilterOptions("CHAT_AND_AVAILABILITY", "filter_option_CHAT_AND_AVAILABILITY_SPECIALIZED_AVAILABLE")
    composeRule.onNodeWithTag("filter_option_CHAT_AND_AVAILABILITY_SPECIALIZED_AVAILABLE").performClick()
    scrollPickerTo("model_details_embedding-model")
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
    listOf("CHAT_AND_AVAILABILITY", "MODEL_TYPE", "SERIES", "FUNCTION_CALLING", "INPUT_OUTPUT", "PRICING", "STRUCTURED_OUTPUT")
      .forEach { category ->
        scrollPickerTo("filter_category_$category")
        composeRule.onNodeWithTag("filter_category_$category").performClick()
      }
    scrollPickerTo("filter_category_CHAT_AND_AVAILABILITY")
    composeRule.onNodeWithTag("filter_category_CHAT_AND_AVAILABILITY").performClick()
    scrollPickerTo("cloud_model_a")
    composeRule.onNodeWithText("Alpha Flash Image").assertExists()

    scrollFilterOptions("SERIES", "filter_option_SERIES_Flash")
    composeRule.onNodeWithTag("filter_option_SERIES_Flash").performClick()
    scrollFilterOptions("FUNCTION_CALLING", "filter_option_FUNCTION_CALLING_function_SUPPORTED")
    composeRule.onNodeWithTag("filter_option_FUNCTION_CALLING_function_SUPPORTED").performClick()
    scrollFilterOptions("INPUT_OUTPUT", "filter_option_INPUT_OUTPUT_IMAGE_input")
    composeRule.onNodeWithTag("filter_option_INPUT_OUTPUT_IMAGE_input").performClick()
    scrollPickerTo("filter_category_SERIES")
    composeRule.onNodeWithTag("filter_category_SERIES").performClick()
    scrollPickerTo("cloud_model_a")
    composeRule.onNodeWithText("Alpha Flash Image").assertExists()
    scrollPickerTo("cloud_model_b")
    composeRule.onNodeWithText("Bravo Flash Image").assertExists()
    scrollPickerTo("cloud_picker_search")
    composeRule.onNodeWithText("Z–A").performClick()
    composeRule.onNodeWithText("Z–A").assertIsSelected()
    composeRule.onNodeWithText("A–Z").performClick()
    composeRule.onNodeWithText("A–Z").assertIsSelected()
    scrollPickerTo("cloud_picker_result_count")
    composeRule.onNodeWithTag("cloud_picker_result_count").assertExists()
    composeRule.onNodeWithText("2 matching models").assertExists()

    scrollPickerTo("filter_section_toggle")
    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    scrollActiveFilter("active_filter_FUNCTION_CALLING_function_SUPPORTED")
    composeRule.onNodeWithTag("active_filter_FUNCTION_CALLING_function_SUPPORTED").performClick()
    scrollPickerTo("cloud_picker_result_count")
    composeRule.onNodeWithText("3 matching models").assertExists()
    scrollPickerTo("cloud_model_c")
    composeRule.onNodeWithText("Charlie Flash Image").assertExists()
    scrollPickerTo("cloud_model_a")
    composeRule.onNodeWithText("Alpha Flash Image").assertExists()

    // The filter section was collapsed before removing the active filter.
    scrollPickerTo("filter_section_toggle")
    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    scrollPickerTo("cloud_picker_search")
    composeRule.onNodeWithTag("cloud_picker_search").performTextInput("Bravo")
    scrollPickerTo("cloud_picker_result_count")
    composeRule.onNodeWithText("1 matching models").assertExists()
    scrollPickerTo("cloud_model_b")
    composeRule.onNodeWithText("Bravo Flash Image").assertExists()
    scrollPickerTo("active_filters")
    composeRule.onNodeWithText("Clear all").performClick()
    scrollPickerTo("cloud_picker_result_count")
    composeRule.onNodeWithText("4 catalog models").assertExists()
    scrollPickerTo("cloud_model_a")
    composeRule.onNodeWithText("Alpha Flash Image").assertExists()
    scrollPickerTo("cloud_model_d")
    composeRule.onNodeWithText("Delta Pro Image").assertExists()
    scrollPickerTo("cloud_picker_search")
    composeRule.onNodeWithTag("cloud_picker_search").assertExists()
  }

  @Test
  fun inputOutputCategoryShowsTwoUnprefixedRowsAndRequiresAllSelections() {
    val imageAudio = model("image-audio", "Image Audio", PricingClass.FREE).copy(
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO),
        outputModalities = setOf(ModelModality.TEXT, ModelModality.AUDIO),
      ),
    )
    val imageOnly = model("image-only", "Image Only", PricingClass.FREE, imageInput = true)
    composeRule.setContent {
      MaterialTheme { CloudModelPickerModelList(listOf(imageAudio, imageOnly)) { _, _ -> } }
    }

    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    scrollPickerTo("filter_category_INPUT_OUTPUT")
    composeRule.onNodeWithTag("filter_category_INPUT_OUTPUT").performClick()
    composeRule.onNodeWithText("Input").assertExists()
    composeRule.onNodeWithText("Output").assertExists()
    assertTrue(composeRule.onAllNodesWithText("Input: Image").fetchSemanticsNodes().isEmpty())
    assertTrue(composeRule.onAllNodesWithText("Output: Image").fetchSemanticsNodes().isEmpty())
    assertTrue(composeRule.onAllNodesWithText("Not reported").fetchSemanticsNodes().isEmpty())
    listOf("TEXT", "IMAGE", "AUDIO", "VIDEO", "FILE", "EMBEDDING").forEach { modality ->
      val inputTag = "filter_option_INPUT_OUTPUT_${modality}_input"
      val outputTag = "filter_option_INPUT_OUTPUT_${modality}_output"
      composeRule.onNodeWithTag("filter_options_INPUT_OUTPUT_input")
        .performScrollToNode(hasTestTag(inputTag))
      composeRule.onNodeWithTag(inputTag).assertExists()
      composeRule.onNodeWithTag("filter_options_INPUT_OUTPUT_output")
        .performScrollToNode(hasTestTag(outputTag))
      composeRule.onNodeWithTag(outputTag).assertExists()
    }
    composeRule.onNodeWithTag("filter_options_INPUT_OUTPUT_input")
      .performScrollToNode(hasTestTag("filter_option_INPUT_OUTPUT_IMAGE_input"))
    composeRule.onNodeWithTag("filter_option_INPUT_OUTPUT_IMAGE_input").performClick()
    composeRule.onNodeWithTag("filter_options_INPUT_OUTPUT_input")
      .performScrollToNode(hasTestTag("filter_option_INPUT_OUTPUT_AUDIO_input"))
    composeRule.onNodeWithTag("filter_option_INPUT_OUTPUT_AUDIO_input").performClick()
    composeRule.onNodeWithText("Image Audio").assertExists()
    assertTrue(composeRule.onAllNodesWithText("Image Only").fetchSemanticsNodes().isEmpty())
    scrollActiveFilter("active_filter_INPUT_OUTPUT_IMAGE_input")
    composeRule.onNodeWithTag("active_filter_INPUT_OUTPUT_IMAGE_input").assertExists()
    scrollActiveFilter("active_filter_INPUT_OUTPUT_AUDIO_input")
    composeRule.onNodeWithTag("active_filter_INPUT_OUTPUT_AUDIO_input").assertExists()
  }

  @Test
  fun filterSectionCollapseRetainsSelectionsAndDetailsExpandIndependently() {
    val free = model("free-model", "Free Model", PricingClass.FREE, functionCalling = CapabilitySupport.SUPPORTED)
    val paid = model("paid-model", "Paid Model", PricingClass.PAID)
    composeRule.setContent {
      MaterialTheme { CloudModelPickerModelList(listOf(free, paid)) { _, _ -> } }
    }

    composeRule.onNodeWithTag("model_details_free-model").performClick()
    composeRule.onNodeWithText("Input modalities: Text").assertExists()
    composeRule.onNodeWithTag("model_details_free-model").performClick()
    assertTrue(composeRule.onAllNodesWithText("Input modalities: Text").fetchSemanticsNodes().isEmpty())

    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    scrollFilterOptions("PRICING", "filter_option_PRICING_FREE")
    composeRule.onNodeWithTag("filter_option_PRICING_FREE").performClick()
    assertTrue(composeRule.onAllNodesWithText("Paid Model").fetchSemanticsNodes().isEmpty())
    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    assertTrue(composeRule.onAllNodesWithTag("cloud_picker_search").fetchSemanticsNodes().isEmpty())
    scrollActiveFilter("active_filter_PRICING_FREE")
    composeRule.onNodeWithTag("active_filter_PRICING_FREE").assertExists()
    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    scrollFilterOptions("PRICING", "filter_option_PRICING_FREE")
    composeRule.onNodeWithTag("filter_option_PRICING_FREE").assertExists()
    scrollPickerTo("model_details_free-model")
    composeRule.onNodeWithTag("model_details_free-model").performClick()
    composeRule.onNodeWithText("Pricing classification: Free").assertExists()
    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    assertTrue(composeRule.onAllNodesWithTag("cloud_picker_search").fetchSemanticsNodes().isEmpty())
    composeRule.onNodeWithTag("active_filter_PRICING_FREE").assertExists()
    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    scrollActiveFilter("active_filter_PRICING_FREE")
    composeRule.onNodeWithTag("active_filter_PRICING_FREE").performClick()
    scrollPickerTo("cloud_model_paid-model")
    composeRule.onNodeWithText("Paid Model").assertExists()
  }

  @Test
  fun collapsedModelShowsOnlyIdentityAndExpandedMetadataIsCompleteAndIndependent() {
    val first = model("first-model", "First Model", PricingClass.PAID).copy(
      description = "First model description",
      providerAttribution = "Google",
      family = "Gemini",
      modelSeries = "Flash",
      modelType = com.google.ai.edge.gallery.data.cloud.CloudModelType.MULTIMODAL,
      chatCompatibility = CloudChatCompatibility.CHAT_COMPATIBLE,
      availability = CloudModelAvailability.AVAILABLE,
      pricing = CloudModelPricing(
        classification = PricingClass.PAID,
        inputUsdPerMillionTokens = 0.25,
        outputUsdPerMillionTokens = 1.5,
        notes = "Pricing note example",
        sourceUrl = "https://example.test/pricing",
        requiresFundedAccount = true,
      ),
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
        outputModalities = setOf(ModelModality.TEXT),
        streaming = CapabilitySupport.SUPPORTED,
        functionCalling = CapabilitySupport.SUPPORTED,
        structuredOutput = CapabilitySupport.UNSUPPORTED,
        thinkingLevels = setOf(com.google.ai.edge.gallery.data.cloud.CloudThinkingLevel.HIGH),
        contextWindowTokens = 128_000,
        maxOutputTokens = 8_192,
      ),
      supportedGenerationMethods = setOf("generateContent", "streamGenerateContent"),
      generationMethodsReported = true,
      capabilitySourceUrl = "https://example.test/capabilities",
      availabilitySourceUrl = "https://example.test/availability",
      availabilityNotes = "Availability note example",
    )
    val second = model("second-model", "Second Model", PricingClass.FREE)
    composeRule.setContent {
      MaterialTheme { CloudModelPickerModelList(listOf(first, second)) { _, _ -> } }
    }

    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    composeRule.onNodeWithText("Clear all").performClick()
    scrollPickerTo("model_details_first-model")
    composeRule.onNodeWithText("First Model").assertExists()
    composeRule.onNodeWithText("first-model").assertExists()
    listOf(
      "Family & type", "Family: Gemini", "Model series: Flash", "Model type: Multimodal",
      "Gallery chat compatibility: Chat-compatible", "Provider catalog availability: Available",
      "Pricing classification: Paid", "Input modalities: Text, Image", "Output modalities: Text",
      "Streaming support: supported", "Function calling support: supported", "Structured output support: not supported",
      "Context window: 128000 tokens", "Maximum output: 8192 tokens", "Input price:", "Output price:",
      "Funded account requirement: Required", "Supported generation methods: generateContent, streamGenerateContent",
      "First model description", "Availability note: Availability note example",
      "Availability source: https://example.test/availability",
      "Capability documentation: https://example.test/capabilities",
    ).forEach { hidden ->
      assertTrue("Metadata must be hidden while Details is collapsed: $hidden",
        composeRule.onAllNodesWithText(hidden, substring = true).fetchSemanticsNodes().isEmpty())
    }

    composeRule.onNodeWithTag("model_details_first-model").performClick()
    composeRule.onNodeWithTag("model_metadata_first-model", useUnmergedTree = true).assertExists()
    listOf(
      "Provider & identity", "Provider: Google Gemini API", "Provider attribution: Google",
      "Exact model ID: first-model", "Description: First model description",
      "Family: Gemini", "Series: Flash", "Model type: Multimodal",
      "Gallery chat compatibility: Chat-compatible", "Provider catalog availability: Available",
      "Input modalities: Text, Image", "Output modalities: Text", "Streaming support: supported",
      "Function calling support: supported", "Structured output support: not supported",
      "Thinking levels: High", "Context window: 128000 tokens", "Maximum output: 8192 tokens",
      "Supported generation methods: generateContent, streamGenerateContent",
      "Pricing classification: Paid", "Input price: $0.25 per 1M tokens",
      "Output price: $1.5 per 1M tokens", "Funded account requirement: Required",
      "Pricing note: Pricing note example", "Pricing source: https://example.test/pricing",
      "Availability note: Availability note example",
      "Availability source: https://example.test/availability",
      "Capability documentation: https://example.test/capabilities",
    ).forEach { shown -> composeRule.onNodeWithText(shown, substring = true).assertExists() }
    composeRule.onAllNodesWithText("First Model", substring = true).assertCountEquals(1)

    scrollPickerTo("model_details_second-model")
    composeRule.onNodeWithTag("model_details_second-model").performClick()
    composeRule.onNodeWithTag("model_metadata_second-model", useUnmergedTree = true).assertExists()
    scrollPickerTo("model_details_first-model")
    composeRule.onNodeWithTag("model_details_first-model").performClick()
    assertTrue(composeRule.onAllNodesWithTag("model_metadata_first-model", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    scrollPickerTo("model_details_second-model")
    composeRule.onNodeWithTag("model_metadata_second-model", useUnmergedTree = true).assertExists()
    scrollPickerTo("model_details_first-model")
    composeRule.onNodeWithTag("model_details_first-model").performClick()
    composeRule.onNodeWithTag("model_metadata_first-model", useUnmergedTree = true).assertExists()

    // The filter section remains expanded from the initial setup above.
    scrollPickerTo("cloud_picker_search")
    composeRule.onNodeWithTag("cloud_picker_search").performTextInput("First")
    scrollPickerTo("model_details_first-model")
    composeRule.onNodeWithText("First Model").assertExists()
    scrollPickerTo("filter_section_toggle")
    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    scrollPickerTo("cloud_picker_result_count")
    composeRule.onNodeWithText("Clear all").performClick()
    scrollPickerTo("model_details_first-model")
    composeRule.onNodeWithTag("model_metadata_first-model", useUnmergedTree = true).assertExists()
    scrollPickerTo("model_details_second-model")
    composeRule.onNodeWithTag("model_metadata_second-model", useUnmergedTree = true).assertExists()
  }

  @Test
  fun changeSummaryExpandsShowsEvidenceAndDismissesWithoutBlockingPicker() {
    val manifest = CloudPickerChangeManifest(
      manifestId = "stable-manifest",
      runId = "run",
      provider = CloudProvider.GEMINI_DEVELOPER,
      createdAtEpochMillis = 100,
      entries = listOf(
        CloudPickerManifestEntry(
          category = "CHANGED",
          provider = CloudProvider.GEMINI_DEVELOPER,
          exactModelId = "models/exact-id",
          snapshotId = "snapshot",
          observedAtEpochMillis = 100,
          changeEventIds = listOf("event"),
          discoveryId = "",
          unresolvedFields = setOf("pricing"),
          sourceReferences = listOf("https://example.test/source"),
          fieldChanges = listOf(
            CloudPickerFieldChange("displayName", "\"Old\"", "\"New\"", "https://example.test/source", "{}", "PENDING_REVIEW", "HIGH"),
          ),
        ),
      ),
      dismissedAtEpochMillis = 0,
      acknowledgedAtEpochMillis = 0,
    )
    var dismissed = false
    composeRule.setContent {
      MaterialTheme {
        androidx.compose.foundation.layout.Column {
          CloudPickerChangeSummary(manifest, onDismiss = { dismissed = true }, onAcknowledge = {})
          CloudModelPickerModelList(listOf(model("free", "Free Model", PricingClass.FREE))) { _, _ -> }
        }
      }
    }

    composeRule.onNodeWithText("1 changed").assertExists()
    composeRule.onNodeWithText("Free Model").assertExists()
    assertTrue(composeRule.onAllNodesWithText("Old", substring = true).fetchSemanticsNodes().isEmpty())
    composeRule.onNodeWithTag("cloud_change_summary_toggle").performClick()
    composeRule.onNodeWithText("models/exact-id").assertExists()
    composeRule.onNodeWithText("Old", substring = true).assertExists()
    composeRule.onAllNodesWithText("https://example.test/source", substring = true).assertCountEquals(2)
    composeRule.onNodeWithTag("dismiss_cloud_change_summary").performClick()
    assertTrue(dismissed)
    composeRule.onNodeWithText("Free Model").assertExists()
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

    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    composeRule.onNodeWithText("Clear all").performClick()
    scrollPickerTo("cloud_model_unavailable-model")
    composeRule.onNodeWithText("Unavailable Model").assertIsNotEnabled()
    assertTrue(selections.isEmpty())
  }

  @Test
  fun pickerNavigationRetainsSearchSortFiltersAndDisclosureState() {
    val models = listOf(
      model("alpha-flash", "Alpha Flash", PricingClass.FREE, series = "Flash"),
      model("beta-pro", "Beta Pro", PricingClass.FREE, series = "Pro"),
    )
    composeRule.setContent {
      MaterialTheme {
        val navController = rememberNavController()
        val stateHolder = remember { CloudModelPickerUiStateHolder() }
        NavHost(navController = navController, startDestination = "picker") {
          composable("picker") {
            androidx.compose.foundation.layout.Column {
              Button(onClick = { navController.navigate("chat") }) {
                androidx.compose.material3.Text("Open chat")
              }
              CloudModelPickerModelList(models, onModelSelected = { _, _ -> }, stateHolder = stateHolder)
            }
          }
          composable("chat") {
            androidx.compose.foundation.layout.Column {
              androidx.compose.material3.Text("Cloud chat")
              Button(onClick = { navController.popBackStack() }) {
                androidx.compose.material3.Text("Return to picker")
              }
            }
          }
        }
      }
    }

    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    scrollPickerTo("filter_category_SERIES")
    composeRule.onNodeWithTag("filter_category_SERIES").performClick()
    scrollFilterOptions("SERIES", "filter_option_SERIES_Flash")
    composeRule.onNodeWithTag("filter_option_SERIES_Flash").performClick()
    scrollPickerTo("cloud_picker_search")
    composeRule.onNodeWithTag("cloud_picker_search").performTextInput("Alpha")
    composeRule.onNodeWithText("Z–A").performClick()

    composeRule.onNodeWithText("Open chat").performClick()
    composeRule.onNodeWithText("Cloud chat").assertExists()
    composeRule.onNodeWithText("Return to picker").performClick()

    scrollPickerTo("cloud_picker_search")
    composeRule.onNodeWithTag("cloud_picker_search").assertExists()
    composeRule.onNodeWithText("Alpha").assertExists()
    composeRule.onNodeWithText("Z–A").assertIsSelected()
    scrollActiveFilter("active_filter_SERIES_Flash")
    composeRule.onNodeWithTag("active_filter_SERIES_Flash").assertExists()
    scrollPickerTo("filter_category_SERIES")
    composeRule.onNodeWithTag("filter_category_SERIES").assertExists()
    composeRule.onNodeWithTag("filter_options_SERIES").assertExists()
    scrollPickerTo("cloud_picker_result_count")
    composeRule.onNodeWithText("1 matching models").assertExists()
    scrollPickerTo("cloud_model_alpha-flash")
    composeRule.onNodeWithText("Alpha Flash").assertExists()
  }
}

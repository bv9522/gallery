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
import com.google.ai.edge.gallery.data.cloud.CloudCapabilityDiscoveryEngine
import com.google.ai.edge.gallery.data.cloud.CloudGalleryInterface
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelAvailability
import com.google.ai.edge.gallery.data.cloud.CloudModelCapabilities
import com.google.ai.edge.gallery.data.cloud.CloudModelPricing
import com.google.ai.edge.gallery.data.cloud.CloudModelType
import com.google.ai.edge.gallery.data.cloud.CloudRegistryFieldEvidence
import com.google.ai.edge.gallery.data.cloud.CloudRegistryPickerMetadata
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
  ): CloudModel {
    val observedAt = System.currentTimeMillis()
    fun evidence(status: String = "VERIFIED", field: String) =
      CloudRegistryFieldEvidence(
        status = status,
        confidence = "HIGH",
        sources = listOf("https://example.test/$field"),
        note = "Fresh exact-model test-fixture evidence.",
        observedAtEpochMillis = observedAt,
      )
    val fieldEvidence = mapOf(
      "canonical_model_id" to evidence(status = "VERIFIED", field = "model-id"),
      "input_modalities" to evidence(field = "input-modalities"),
      "output_modalities" to evidence(field = "output-modalities"),
      "function_calling_support" to evidence(field = "function-calling"),
    )
    return CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = id,
      displayName = name,
      pricing = CloudModelPricing(classification = pricing, observedAtEpochMillis = observedAt),
      pricingObservedAtEpochMillis = observedAt,
      availability = availability,
      availabilityObservedAtEpochMillis = observedAt,
      chatCompatibility = compatibility,
      modelSeries = series,
      capabilities = CloudModelCapabilities(
        inputModalities = buildSet { add(ModelModality.TEXT); if (imageInput) add(ModelModality.IMAGE) },
        outputModalities = setOf(ModelModality.TEXT),
        functionCalling = functionCalling,
      ),
      supportedGenerationMethods = setOf("generateContent"),
      generationMethodsReported = true,
      registryMetadata = CloudRegistryPickerMetadata(
        stableRecordId = "test-$id",
        exactModelId = id,
        confidence = "HIGH",
        reviewStatus = "REVIEWED",
        catalogListingState = "AVAILABLE",
        providerApiCapabilitiesJson = "{}",
        galleryAdapterSupport = "TEST_FIXTURE",
        accountAccess = "UNKNOWN",
        observedAtEpochMillis = observedAt,
        fieldEvidence = fieldEvidence,
        unresolvedFields = emptySet(),
      ),
    )
  }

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
  fun pickerDefaultsUnfilteredAndAvailabilityIsIndependentOfModelTypeOrChatCompatibility() {
    val available = model("available", "Available Model", PricingClass.FREE)
    val specialized = model(
      "specialized", "Specialized Model", PricingClass.FREE,
      compatibility = CloudChatCompatibility.SPECIALIZED,
    )
    val offline = model(
      "offline", "Offline Model", PricingClass.FREE,
      availability = CloudModelAvailability.UNAVAILABLE,
      compatibility = CloudChatCompatibility.UNKNOWN,
    )
    val selections = mutableListOf<Pair<CloudModel, Boolean>>()
    composeRule.setContent {
      MaterialTheme {
        CloudModelPickerModelList(listOf(available, specialized, offline)) { selected, acknowledged ->
          selections += selected to acknowledged
        }
      }
    }

    composeRule.onNodeWithText("Available Model").assertExists()
    composeRule.onNodeWithText("Specialized Model").assertExists()
    composeRule.onNodeWithText("Offline Model").assertExists()

    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    scrollFilterOptions("AVAILABILITY", "filter_option_AVAILABILITY_AVAILABLE")
    composeRule.onNodeWithTag("filter_option_AVAILABILITY_AVAILABLE").performClick()

    scrollPickerTo("cloud_model_available")
    composeRule.onNodeWithText("Available Model").assertExists()
    composeRule.onNodeWithText("Specialized Model").assertExists()
    assertTrue(composeRule.onAllNodesWithText("Offline Model").fetchSemanticsNodes().isEmpty())
    composeRule.onNodeWithTag("model_details_specialized").performClick()
    composeRule.onNodeWithText("Gallery chat compatibility: Specialized workflow").assertExists()
    composeRule.onNodeWithText("Provider catalog availability: Available").assertExists()

    scrollActiveFilter("active_filter_AVAILABILITY_AVAILABLE")
    composeRule.onNodeWithTag("active_filter_AVAILABILITY_AVAILABLE").performClick()
    scrollPickerTo("cloud_model_offline")
    composeRule.onNodeWithText("Offline Model").assertExists()
    composeRule.onNodeWithTag("model_details_specialized").performClick()
    composeRule.onNodeWithText("Specialized Model").performClick()
    assertEquals(listOf(specialized to false), selections)
  }

  @Test
  fun capabilityFilterReplacesLegacyFacetsAndClearAllRestoresCatalog() {
    val models = listOf(
      model("a", "Alpha Flash Image", PricingClass.FREE, series = "Flash", imageInput = true, functionCalling = CapabilitySupport.SUPPORTED),
      model("b", "Bravo Flash Image", PricingClass.FREE, series = "Flash", imageInput = true, functionCalling = CapabilitySupport.SUPPORTED),
      model("c", "Charlie Flash Image", PricingClass.FREE, series = "Flash", imageInput = true, functionCalling = CapabilitySupport.UNSUPPORTED),
      model("d", "Delta Pro Image", PricingClass.PAID, series = "Pro", imageInput = true, functionCalling = CapabilitySupport.SUPPORTED)
        .copy(capabilities = CloudModelCapabilities(
          inputModalities = setOf(ModelModality.TEXT), outputModalities = setOf(ModelModality.IMAGE),
        )),
    )
    composeRule.setContent {
      MaterialTheme { CloudModelPickerModelList(models) { _, _ -> } }
    }

    composeRule.onNodeWithText("Alpha Flash Image").assertExists()
    composeRule.onNodeWithText("Delta Pro Image").assertExists()
    composeRule.onNodeWithTag("filter_section_toggle").performClick()

    val categories = listOf("CAPABILITIES", "AVAILABILITY", "PRICING")
    categories.forEach { category ->
      scrollPickerTo("filter_category_$category")
      composeRule.onNodeWithTag("filter_category_$category").assertExists()
    }
    scrollFilterOptions("CAPABILITIES", "filter_option_CAPABILITIES_ANALYSIS")
    composeRule.onNodeWithTag("filter_option_CAPABILITIES_ANALYSIS").performClick()

    scrollPickerTo("cloud_picker_result_count")
    composeRule.onNodeWithText("3 matching models").assertExists()
    scrollPickerTo("cloud_model_a")
    composeRule.onNodeWithText("Alpha Flash Image").assertExists()
    scrollPickerTo("cloud_model_b")
    composeRule.onNodeWithText("Bravo Flash Image").assertExists()
    scrollPickerTo("cloud_model_c")
    composeRule.onNodeWithText("Charlie Flash Image").assertExists()
    assertTrue(composeRule.onAllNodesWithText("Delta Pro Image").fetchSemanticsNodes().isEmpty())

    scrollActiveFilter("active_filter_CAPABILITIES_ANALYSIS")
    composeRule.onNodeWithText("Clear all").performClick()
    scrollPickerTo("cloud_picker_result_count")
    composeRule.onNodeWithText("4 catalog models").assertExists()
    scrollPickerTo("cloud_model_d")
    composeRule.onNodeWithText("Delta Pro Image").assertExists()
  }

  @Test
  fun capabilitiesCategoryShowsFourGeneralGroupsAndRejectsUnknownSupport() {
    val imageAnalysis = model("image-analysis", "Image Analysis", PricingClass.FREE, imageInput = true,
      compatibility = CloudChatCompatibility.SPECIALIZED)
    val imageGenerationWithoutAdapter = model("image-generation", "Image Generation", PricingClass.FREE)
      .copy(capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT), outputModalities = setOf(ModelModality.IMAGE),
      ))
    val unknown = model("unknown-capability", "Unknown Capability", PricingClass.FREE)
      .copy(capabilities = CloudModelCapabilities())
    composeRule.setContent {
      MaterialTheme { CloudModelPickerModelList(listOf(imageAnalysis, imageGenerationWithoutAdapter, unknown)) { _, _ -> } }
    }

    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    scrollPickerTo("filter_category_CAPABILITIES")
    composeRule.onNodeWithTag("filter_category_CAPABILITIES").performClick()
    composeRule.onNodeWithTag("filter_options_CAPABILITIES").assertExists()
    listOf("ANALYSIS", "EDITING", "GENERATION", "EMBEDDING").forEach { group ->
      composeRule.onNodeWithTag("filter_option_CAPABILITIES_$group").assertExists()
    }
    assertTrue(composeRule.onAllNodesWithTag("filter_category_MODEL_TYPE").fetchSemanticsNodes().isEmpty())
    assertTrue(composeRule.onAllNodesWithTag("filter_category_INPUT_OUTPUT").fetchSemanticsNodes().isEmpty())

    composeRule.onNodeWithTag("filter_option_CAPABILITIES_ANALYSIS").performClick()
    scrollPickerTo("cloud_model_image-analysis")
    composeRule.onNodeWithText("Image Analysis").assertExists()
    assertTrue(composeRule.onAllNodesWithText("Image Generation").fetchSemanticsNodes().isEmpty())
    assertTrue(composeRule.onAllNodesWithText("Unknown Capability").fetchSemanticsNodes().isEmpty())
    composeRule.onNodeWithTag("model_details_image-analysis").performClick()
    composeRule.onNodeWithText("Image Understanding: Gallery supported", substring = true).assertExists()
    // Collapse this card before checking the unknown model so identical metadata labels
    // from two expanded cards do not make the semantics assertion ambiguous.
    composeRule.onNodeWithTag("model_details_image-analysis").performClick()

    scrollPickerTo("cloud_picker_result_count")
    composeRule.onNodeWithTag("filter_option_CAPABILITIES_ANALYSIS").performClick()
    scrollPickerTo("cloud_model_unknown-capability")
    composeRule.onNodeWithTag("model_details_unknown-capability").performClick()
    composeRule.onNodeWithText("Function calling support: unknown").assertExists()
    composeRule.onAllNodesWithText("Input modalities:", substring = true).assertCountEquals(0)
    composeRule.onAllNodesWithText("Output modalities:", substring = true).assertCountEquals(0)
    composeRule.onAllNodesWithText("Funded account requirement:", substring = true).assertCountEquals(0)
    composeRule.onAllNodesWithText("not reported", substring = true).assertCountEquals(0)
    composeRule.onAllNodesWithText("(not reported)", substring = true).assertCountEquals(0)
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

    scrollPickerTo("model_details_first-model")
    composeRule.onNodeWithText("First Model").assertExists()
    assertTrue(
      "The exact model ID should not be repeated beneath the collapsed catalog name.",
      composeRule.onAllNodesWithText("first-model", substring = false).fetchSemanticsNodes().isEmpty(),
    )
    listOf(
      "Family & type", "Family: Gemini", "Model series: Flash", "Model type: Multimodal",
      "Gallery chat compatibility: Chat-compatible", "Provider catalog availability: Available",
      "Pricing classification: Paid", "Input modalities: Text, Image", "Output modalities: Text",
      "Gallery operation evidence", "Streaming support: supported", "Function calling support: supported", "Structured output support: not supported",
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
      "Family: Gemini", "Model series: Flash", "Model type: Multimodal",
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

    scrollPickerTo("cloud_model_unavailable-model")
    composeRule.onNodeWithText("Unavailable Model").assertIsNotEnabled()
    assertTrue(selections.isEmpty())
  }

  @Test
  fun askImagePickerExplainsImageRelatedModelsThatFailEligibility() {
    val excluded = model(
      "embedding-only",
      "Embedding Only Model",
      PricingClass.FREE,
    ).copy(modelType = CloudModelType.EMBEDDING)
    val eligibility = CloudCapabilityDiscoveryEngine().discoverInterface(
      excluded,
      CloudGalleryInterface.ASK_IMAGE,
    )
    assertTrue(!eligibility.eligible)

    composeRule.setContent {
      MaterialTheme {
        CloudModelPickerModelList(
          models = emptyList(),
          interfaceId = CloudGalleryInterface.ASK_IMAGE,
          excludedModels = listOf(CloudPickerExcludedModel(excluded, eligibility)),
          onModelSelected = { _, _ -> },
        )
      }
    }

    scrollPickerTo("ask_image_excluded_models_toggle")
    composeRule.onNodeWithTag("ask_image_excluded_models_toggle").performClick()
    composeRule.onNodeWithTag("ask_image_excluded_embedding-only").assertExists()
    composeRule.onNodeWithText("Embedding Only Model").assertExists()
    composeRule.onNodeWithText("embedding-only").assertExists()
    assertTrue(composeRule.onAllNodesWithText("Not established", substring = true).fetchSemanticsNodes().isNotEmpty())
  }

  @Test
  fun askImageModelDetailsShowInterfaceSpecificOperationEvidence() {
    val imageCandidate = model(
      "image-candidate",
      "Image Candidate",
      PricingClass.FREE,
      imageInput = true,
    )
    composeRule.setContent {
      MaterialTheme {
        CloudModelPickerModelList(
          models = listOf(imageCandidate),
          interfaceId = CloudGalleryInterface.ASK_IMAGE,
          onModelSelected = { _, _ -> },
        )
      }
    }

    composeRule.onNodeWithTag("model_details_image-candidate").performClick()
    composeRule.onNodeWithText("Ask Image operation eligibility").assertExists()
    assertTrue(composeRule.onAllNodesWithText("Image Understanding", substring = true).fetchSemanticsNodes().isNotEmpty())
    assertTrue(composeRule.onAllNodesWithText("Image Editing", substring = true).fetchSemanticsNodes().isNotEmpty())
    assertTrue(composeRule.onAllNodesWithText("Image Generation", substring = true).fetchSemanticsNodes().isNotEmpty())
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
    scrollFilterOptions("CAPABILITIES", "filter_option_CAPABILITIES_ANALYSIS")
    composeRule.onNodeWithTag("filter_option_CAPABILITIES_ANALYSIS").performClick()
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
    scrollActiveFilter("active_filter_CAPABILITIES_ANALYSIS")
    composeRule.onNodeWithTag("active_filter_CAPABILITIES_ANALYSIS").assertExists()
    scrollPickerTo("filter_category_CAPABILITIES")
    composeRule.onNodeWithTag("filter_category_CAPABILITIES").assertExists()
    composeRule.onNodeWithTag("filter_options_CAPABILITIES").assertExists()
    scrollPickerTo("cloud_picker_result_count")
    composeRule.onNodeWithText("1 matching models").assertExists()
    scrollPickerTo("cloud_model_alpha-flash")
    composeRule.onNodeWithText("Alpha Flash").assertExists()
  }
}

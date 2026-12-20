/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.modelmanager

import com.google.ai.edge.gallery.data.cloud.CapabilitySupport
import com.google.ai.edge.gallery.data.cloud.CloudChatCompatibility
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelAvailability
import com.google.ai.edge.gallery.data.cloud.CloudModelCapabilities
import com.google.ai.edge.gallery.data.cloud.CloudModelType
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.ModelModality
import com.google.ai.edge.gallery.data.cloud.CloudModelPricing
import com.google.ai.edge.gallery.data.cloud.PricingClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudModelPickerFiltersTest {
  private fun model(
    id: String,
    provider: CloudProvider = CloudProvider.GEMINI_DEVELOPER,
    name: String = id,
    series: String? = null,
    compatibility: CloudChatCompatibility = CloudChatCompatibility.CHAT_COMPATIBLE,
    availability: CloudModelAvailability = CloudModelAvailability.AVAILABLE,
    type: CloudModelType = CloudModelType.TEXT,
    input: Set<ModelModality> = setOf(ModelModality.TEXT),
    output: Set<ModelModality> = setOf(ModelModality.TEXT),
    functionCalling: CapabilitySupport = CapabilitySupport.UNKNOWN,
    structuredOutput: CapabilitySupport = CapabilitySupport.UNKNOWN,
    pricingClass: PricingClass = PricingClass.UNKNOWN,
  ) = CloudModel(
    provider = provider,
    id = id,
    displayName = name,
    pricing = CloudModelPricing(classification = pricingClass),
    availability = availability,
    chatCompatibility = compatibility,
    modelType = type,
    modelSeries = series,
    capabilities = CloudModelCapabilities(
      inputModalities = input,
      outputModalities = output,
      functionCalling = functionCalling,
      structuredOutput = structuredOutput,
    ),
  )

  private fun selected(vararg filters: CloudPickerFilter) =
    CloudPickerFilterState(selected = filters.toSet())

  @Test
  fun chatCompatibilityOptionsArePositiveOptionalAndDoNotFilterByDefault() {
    val models = listOf(
      model("available-chat"), model("offline-chat", availability = CloudModelAvailability.UNAVAILABLE),
      model("unknown-chat", compatibility = CloudChatCompatibility.UNKNOWN),
      model("specialized", compatibility = CloudChatCompatibility.SPECIALIZED),
      model("tools", functionCalling = CapabilitySupport.SUPPORTED),
      model("structured", structuredOutput = CapabilitySupport.SUPPORTED),
    )
    val options = cloudPickerFilterOptions(models)
    val chatOptions = options.getValue(CloudPickerFilterCategory.CHAT_COMPATIBILITY)
    assertEquals(listOf("Chat Compatibility", "Model Type", "Series", "Input / Output", "Pricing"), options.keys.map { it.label() })
    assertEquals(listOf("Available", "Function calling: Supported", "Structured output: Supported"), chatOptions.map { it.label })
    assertTrue(chatOptions.none { it.label.contains("Unsupported") || it.label.contains("Unknown") || it.label == "Chat-compatible" })
    assertTrue(defaultCloudPickerFilterState().selected.isEmpty())
    assertEquals(models.map { it.id }.toSet(), filterAndSortCloudModels(models, defaultCloudPickerFilterState()).map { it.id }.toSet())
    val available = chatOptions.single { it.value == "chat:AVAILABLE" }
    val function = chatOptions.single { it.value == "function:SUPPORTED" }
    val structured = chatOptions.single { it.value == "structured:SUPPORTED" }
    assertEquals(setOf("available-chat", "structured", "tools"), filterAndSortCloudModels(models, selected(available)).map { it.id }.toSet())
    assertEquals(listOf("tools"), filterAndSortCloudModels(models, selected(function)).map { it.id })
    assertEquals(listOf("structured"), filterAndSortCloudModels(models, selected(structured)).map { it.id })
    assertTrue(filterAndSortCloudModels(models, selected(function, structured)).isEmpty())
  }

  @Test
  fun multipleSelectionsUseOrWithinCategoryAndAndAcrossCategories() {
    val flash = model("flash", series = "Flash", functionCalling = CapabilitySupport.SUPPORTED)
    val pro = model("pro", series = "Pro", functionCalling = CapabilitySupport.SUPPORTED)
    val flashNoTools = model("flash-no-tools", series = "Flash", functionCalling = CapabilitySupport.UNSUPPORTED)
    val models = listOf(flash, pro, flashNoTools)
    val options = cloudPickerFilterOptions(models)
    val flashOption = options.getValue(CloudPickerFilterCategory.SERIES).single { it.value == "Flash" }
    val proOption = options.getValue(CloudPickerFilterCategory.SERIES).single { it.value == "Pro" }
    val supported = options.getValue(CloudPickerFilterCategory.CHAT_COMPATIBILITY)
      .single { it.value == "function:SUPPORTED" }

    assertEquals(
      setOf("flash", "flash-no-tools", "pro"),
      filterAndSortCloudModels(models, selected(flashOption, proOption)).map { it.id }.toSet(),
    )
    assertEquals(
      listOf("flash", "pro"),
      filterAndSortCloudModels(models, selected(flashOption, proOption, supported)).map { it.id },
    )
  }

  @Test
  fun modelTypeAndSeriesAreSeparateOrFacetsCombinedWithAnd() {
    val textFlash = model("text-flash", series = "Flash", type = CloudModelType.TEXT)
    val multimodalFlash = model("multimodal-flash", series = "Flash", type = CloudModelType.MULTIMODAL)
    val imagePro = model(
      "image-pro", series = "Pro", type = CloudModelType.IMAGE,
      input = setOf(ModelModality.TEXT), output = setOf(ModelModality.IMAGE),
    )
    val unknownType = model("unknown-type", series = "Unrecognized", type = CloudModelType.UNKNOWN)
      .copy(family = "Gemini")
    val models = listOf(textFlash, multimodalFlash, imagePro, unknownType)
    val options = cloudPickerFilterOptions(models)
    val typeOptions = options.getValue(CloudPickerFilterCategory.MODEL_TYPE)
    val seriesOptions = options.getValue(CloudPickerFilterCategory.SERIES)
    assertEquals(
      setOf("TEXT", "MULTIMODAL", "IMAGE", "AUDIO", "VIDEO", "EMBEDDING", "SPECIALIZED"),
      typeOptions.map { it.value }.toSet(),
    )
    assertEquals(
      setOf("Text", "Multimodal", "Image", "Audio", "Video", "Embedding", "Specialized"),
      typeOptions.map { it.label }.toSet(),
    )
    assertTrue(typeOptions.none { it.value == "UNKNOWN" })
    assertEquals(setOf("Flash", "Pro"), seriesOptions.map { it.value }.toSet())
    assertTrue(seriesOptions.none { it.value == "Unrecognized" || it.label == "Family: Gemini" })
    assertTrue(CloudPickerFilterCategory.MODEL_TYPE in options)
    assertTrue(CloudPickerFilterCategory.SERIES in options)
    assertTrue(options.values.flatten().none { it.label.startsWith("Family:") })
    val text = typeOptions.single { it.value == "TEXT" }
    val multimodal = typeOptions.single { it.value == "MULTIMODAL" }
    val image = typeOptions.single { it.value == "IMAGE" }
    val flash = seriesOptions.single { it.value == "Flash" }
    val pro = seriesOptions.single { it.value == "Pro" }

    assertEquals(
      setOf("text-flash", "multimodal-flash"),
      filterAndSortCloudModels(models, selected(text, multimodal)).map { it.id }.toSet(),
    )
    assertEquals(
      setOf("text-flash", "multimodal-flash"),
      filterAndSortCloudModels(models, selected(text, multimodal, flash)).map { it.id }.toSet(),
    )
    assertEquals(
      emptyList<String>(),
      filterAndSortCloudModels(models, selected(image, flash)).map { it.id },
    )
    assertEquals(
      listOf("image-pro"),
      filterAndSortCloudModels(models, selected(image, pro)).map { it.id },
    )
  }

  @Test
  fun requestedFlashFunctionCallingImageInputAcceptanceAndReverseSort() {
    val expected = listOf(
      model("b", name = "Bravo Flash", series = "Flash", input = setOf(ModelModality.TEXT, ModelModality.IMAGE), functionCalling = CapabilitySupport.SUPPORTED),
      model("a", name = "Alpha Flash", series = "Flash", input = setOf(ModelModality.TEXT, ModelModality.IMAGE), functionCalling = CapabilitySupport.SUPPORTED),
    )
    val models = expected + listOf(
      model("no-image", name = "Charlie Flash", series = "Flash", functionCalling = CapabilitySupport.SUPPORTED),
      model("no-tools", name = "Delta Flash", series = "Flash", input = setOf(ModelModality.IMAGE), functionCalling = CapabilitySupport.UNSUPPORTED),
      model("pro", name = "Echo Pro", series = "Pro", input = setOf(ModelModality.IMAGE), functionCalling = CapabilitySupport.SUPPORTED),
    )
    val options = cloudPickerFilterOptions(models)
    val flash = options.getValue(CloudPickerFilterCategory.SERIES).single { it.value == "Flash" }
    val tools = options.getValue(CloudPickerFilterCategory.CHAT_COMPATIBILITY).single { it.value == "function:SUPPORTED" }
    val image = options.getValue(CloudPickerFilterCategory.INPUT_OUTPUT).single { it.value == "IMAGE" && it.facet == "input" }
    val state = selected(flash, tools, image)

    assertEquals(listOf("a", "b"), filterAndSortCloudModels(models, state).map { it.id })
    assertEquals(
      listOf("b", "a"),
      filterAndSortCloudModels(models, state.copy(sortOrder = CloudPickerSortOrder.Z_TO_A)).map { it.id },
    )
    // Removing one category selection leaves the other two independent filters active.
    assertEquals(listOf("a", "b", "no-tools"), filterAndSortCloudModels(models, selected(flash, image)).map { it.id })
  }

  @Test
  fun searchCombinesWithFiltersAndClearAllRestoresFullCatalog() {
    val models = listOf(
      model("id-alpha", name = "Alpha", series = "Flash"),
      model("id-beta", name = "Beta", series = "Pro"),
      model("id-alpha-other", name = "Other", series = "Flash"),
    )
    val flash = cloudPickerFilterOptions(models).getValue(CloudPickerFilterCategory.SERIES)
      .single { it.value == "Flash" }
    val filtered = selected(flash).copy(query = "Beta")
    assertEquals(emptyList<String>(), filterAndSortCloudModels(models, filtered).map { it.id })
    assertEquals(listOf("id-alpha", "id-alpha-other"),
      filterAndSortCloudModels(models, selected(flash).copy(query = "alpha")).map { it.id })
    assertEquals(models.sortedBy { it.displayName.lowercase() }.map { it.id },
      filterAndSortCloudModels(models, CloudPickerFilterState()).map { it.id })
  }

  @Test
  fun galleryChatCompatibilityRemainsMetadataAndNeverFiltersTheUnselectedCatalog() {
    val chat = model("chat")
    val unknown = model("unknown", compatibility = CloudChatCompatibility.UNKNOWN)
    val specialized = model("image-gen", compatibility = CloudChatCompatibility.SPECIALIZED, type = CloudModelType.IMAGE,
      input = setOf(ModelModality.TEXT), output = setOf(ModelModality.IMAGE))
    val models = listOf(chat, unknown, specialized)
    assertEquals(setOf("chat", "image-gen", "unknown"),
      filterAndSortCloudModels(models, defaultCloudPickerFilterState()).map { it.id }.toSet())
    assertEquals(CloudChatCompatibility.CHAT_COMPATIBLE, chat.chatCompatibility)
    assertEquals(CloudChatCompatibility.UNKNOWN, unknown.chatCompatibility)
    assertEquals(CloudChatCompatibility.SPECIALIZED, specialized.chatCompatibility)
  }

  @Test
  fun chatCompatibilityPositiveCapabilitiesRequireExplicitSupportAndRemainIndependent() {
    val models = listOf(
      model("function-only", functionCalling = CapabilitySupport.SUPPORTED, structuredOutput = CapabilitySupport.UNSUPPORTED),
      model("structured-only", functionCalling = CapabilitySupport.UNSUPPORTED, structuredOutput = CapabilitySupport.SUPPORTED),
      model("unknown"),
    )
    val options = cloudPickerFilterOptions(models).getValue(CloudPickerFilterCategory.CHAT_COMPATIBILITY)
    assertEquals(setOf("chat:AVAILABLE", "function:SUPPORTED", "structured:SUPPORTED"), options.map { it.value }.toSet())
    val function = options.single { it.value == "function:SUPPORTED" }
    val structured = options.single { it.value == "structured:SUPPORTED" }
    assertEquals(listOf("function-only"), filterAndSortCloudModels(models, selected(function)).map { it.id })
    assertEquals(listOf("structured-only"), filterAndSortCloudModels(models, selected(structured)).map { it.id })
    assertTrue(filterAndSortCloudModels(models, selected(function, structured)).isEmpty())
  }

  @Test
  fun inputAndOutputSelectionsRequireEverySelectedModalityIndependently() {
    val imageAudioInput = model(
      "image-audio-input",
      input = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO),
      output = setOf(ModelModality.TEXT, ModelModality.AUDIO),
    )
    val imageOnlyInput = model(
      "image-only-input",
      input = setOf(ModelModality.TEXT, ModelModality.IMAGE),
      output = setOf(ModelModality.TEXT, ModelModality.AUDIO),
    )
    val audioOnlyOutput = model(
      "audio-only-output",
      input = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO),
      output = setOf(ModelModality.AUDIO),
    )
    val unknownInput = model("unknown-input", input = emptySet(), output = setOf(ModelModality.TEXT))
    val unknownOutput = model("unknown-output", input = setOf(ModelModality.TEXT), output = emptySet())
    val catalog = listOf(imageAudioInput, imageOnlyInput, audioOnlyOutput, unknownInput, unknownOutput)
    val options = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.INPUT_OUTPUT)
    fun option(direction: String, modality: ModelModality) =
      options.single { it.facet == direction && it.value == modality.name }

    assertEquals(
      setOf("image-audio-input", "image-only-input", "audio-only-output"),
      filterAndSortCloudModels(catalog, selected(option("input", ModelModality.IMAGE))).map { it.id }.toSet(),
    )
    assertEquals(
      setOf("image-audio-input", "audio-only-output"),
      filterAndSortCloudModels(catalog, selected(
        option("input", ModelModality.IMAGE), option("input", ModelModality.AUDIO),
      )).map { it.id }.toSet(),
    )
    assertEquals(
      setOf("image-audio-input", "image-only-input", "unknown-input"),
      filterAndSortCloudModels(catalog, selected(option("output", ModelModality.TEXT))).map { it.id }.toSet(),
    )
    // Missing input metadata is not treated as implicit Text support.
    assertFalse(
      filterAndSortCloudModels(catalog, selected(option("input", ModelModality.TEXT)))
        .any { it.id == "unknown-input" },
    )
    assertEquals(
      setOf("image-audio-input", "image-only-input", "audio-only-output"),
      filterAndSortCloudModels(catalog, selected(option("output", ModelModality.AUDIO))).map { it.id }.toSet(),
    )
    assertEquals(
      setOf("image-audio-input", "image-only-input"),
      filterAndSortCloudModels(catalog, selected(option("output", ModelModality.TEXT), option("output", ModelModality.AUDIO)))
        .map { it.id }.toSet(),
    )
    assertEquals(
      listOf("image-audio-input"),
      filterAndSortCloudModels(catalog, selected(
        option("input", ModelModality.IMAGE), option("input", ModelModality.AUDIO),
        option("output", ModelModality.TEXT), option("output", ModelModality.AUDIO),
      )).map { it.id },
    )
  }

  @Test
  fun everyReportedModalityCanBeSelectedIndividuallyForInputAndOutput() {
    ModelModality.entries.forEach { modality ->
      val inputModel = model("input-${modality.name}", input = setOf(modality), output = emptySet())
      val outputModel = model("output-${modality.name}", input = emptySet(), output = setOf(modality))
      val catalog = listOf(inputModel, outputModel)
      val options = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.INPUT_OUTPUT)
      val inputOption = options.single { it.facet == "input" && it.value == modality.name }
      val outputOption = options.single { it.facet == "output" && it.value == modality.name }

      assertEquals(listOf(inputModel.id),
        filterAndSortCloudModels(catalog, selected(inputOption)).map { it.id })
      assertEquals(listOf(outputModel.id),
        filterAndSortCloudModels(catalog, selected(outputOption)).map { it.id })
    }
  }

  @Test
  fun inputOutputRequirementsAndModelTypeAndSeriesCombineWithAnd() {
    val target = model(
      "target",
      series = "Flash",
      type = CloudModelType.MULTIMODAL,
      input = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO),
      output = setOf(ModelModality.TEXT, ModelModality.AUDIO),
    )
    val missingAudio = model(
      "missing-audio",
      series = "Flash",
      type = CloudModelType.MULTIMODAL,
      input = setOf(ModelModality.TEXT, ModelModality.IMAGE),
      output = setOf(ModelModality.TEXT, ModelModality.AUDIO),
    )
    val otherSeries = model(
      "other-series",
      series = "Pro",
      type = CloudModelType.MULTIMODAL,
      input = target.capabilities.inputModalities,
      output = target.capabilities.outputModalities,
    )
    val catalog = listOf(target, missingAudio, otherSeries)
    val options = cloudPickerFilterOptions(catalog)
    val modalities = options.getValue(CloudPickerFilterCategory.INPUT_OUTPUT)
    val image = modalities.single { it.facet == "input" && it.value == "IMAGE" }
    val audio = modalities.single { it.facet == "input" && it.value == "AUDIO" }
    val textOutput = modalities.single { it.facet == "output" && it.value == "TEXT" }
    val audioOutput = modalities.single { it.facet == "output" && it.value == "AUDIO" }
    val multimodal = options.getValue(CloudPickerFilterCategory.MODEL_TYPE)
      .single { it.value == "MULTIMODAL" }
    val flash = options.getValue(CloudPickerFilterCategory.SERIES).single { it.value == "Flash" }

    assertEquals(
      listOf("target"),
      filterAndSortCloudModels(catalog, selected(
        image, audio, textOutput, audioOutput, multimodal, flash,
      )).map { it.id },
    )
  }

  @Test
  fun pricingOptionsUseUnionForFreeOrUnknownAndPaidOrUnknown() {
    val free = model("free", pricingClass = PricingClass.FREE)
    val paid = model("paid", pricingClass = PricingClass.PAID)
    val unknown = model("unknown-price", pricingClass = PricingClass.UNKNOWN)
    val catalog = listOf(free, paid, unknown)
    val options = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.PRICING)
    val freeOption = options.single { it.value == "FREE" }
    val paidOption = options.single { it.value == "PAID" }
    val unknownOption = options.single { it.value == "UNKNOWN" }

    assertEquals(setOf("free", "unknown-price"), filterAndSortCloudModels(catalog, selected(freeOption, unknownOption)).map { it.id }.toSet())
    assertEquals(setOf("paid", "unknown-price"), filterAndSortCloudModels(catalog, selected(paidOption, unknownOption)).map { it.id }.toSet())
    assertTrue(filterAndSortCloudModels(catalog, selected(freeOption, paidOption)).isEmpty())
    assertEquals(setOf("FREE", "PAID", "UNKNOWN"), options.map { it.value }.toSet())
  }

  @Test
  fun pricingUnionCombinesWithAvailabilityAndOtherFacetsUsingAnd() {
    val freeChat = model("free-chat", series = "Flash", pricingClass = PricingClass.FREE)
    val paidChat = model("paid-chat", series = "Flash", pricingClass = PricingClass.PAID)
    val paidSpecialized = model("paid-image", compatibility = CloudChatCompatibility.SPECIALIZED,
      type = CloudModelType.IMAGE, output = setOf(ModelModality.IMAGE), pricingClass = PricingClass.PAID)
    val unavailablePaid = model("unavailable-paid", series = "Flash", availability = CloudModelAvailability.UNAVAILABLE, pricingClass = PricingClass.PAID)
    val unknownPrice = model("unknown-price", pricingClass = PricingClass.UNKNOWN)
    val catalog = listOf(freeChat, paidChat, paidSpecialized, unavailablePaid, unknownPrice)
    val pricing = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.PRICING)
    val chat = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.CHAT_COMPATIBILITY)
    val free = pricing.single { it.value == "FREE" }
    val unknown = pricing.single { it.value == "UNKNOWN" }
    val paid = pricing.single { it.value == "PAID" }
    val available = chat.single { it.value == "chat:AVAILABLE" }
    val flash = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.SERIES).single { it.value == "Flash" }
    assertEquals(setOf("free-chat"), filterAndSortCloudModels(catalog, selected(free, unknown, available, flash)).map { it.id }.toSet())
    assertEquals(setOf("paid-chat"), filterAndSortCloudModels(catalog, selected(paid, available, flash)).map { it.id }.toSet())
    assertEquals(listOf("paid-image"), filterAndSortCloudModels(catalog, selected(paid)).filter { it.chatCompatibility == CloudChatCompatibility.SPECIALIZED }.map { it.id })
    assertEquals(listOf("unknown-price"), filterAndSortCloudModels(catalog, selected(pricing.single { it.value == "UNKNOWN" })).map { it.id })
  }

  @Test
  fun pricingSelectionHelperPreventsFreeAndPaidButAllowsUnknownUnionAndDeselect() {
    val options = cloudPickerFilterOptions(listOf(model("free", pricingClass = PricingClass.FREE),
      model("paid", pricingClass = PricingClass.PAID), model("unknown", pricingClass = PricingClass.UNKNOWN)))
      .getValue(CloudPickerFilterCategory.PRICING)
    val free = options.single { it.value == "FREE" }
    val paid = options.single { it.value == "PAID" }
    val unknown = options.single { it.value == "UNKNOWN" }
    val freeSelected = toggleCloudPickerFilter(CloudPickerFilterState(), free)
    assertEquals(freeSelected, toggleCloudPickerFilter(freeSelected, paid))
    assertEquals(setOf(free, unknown), toggleCloudPickerFilter(freeSelected, unknown).selected)
    val paidSelected = toggleCloudPickerFilter(CloudPickerFilterState(), paid)
    assertEquals(paidSelected, toggleCloudPickerFilter(paidSelected, free))
    assertEquals(CloudPickerFilterState(), toggleCloudPickerFilter(freeSelected, free))
  }

  @Test
  fun pricingUsesExactProviderVariantIdentity() {
    val freeVariant = model("vendor/model:free", series = "Flash", pricingClass = PricingClass.FREE)
    val paidVariant = model("vendor/model", series = "Flash", pricingClass = PricingClass.PAID)
    val unknownVariant = model("vendor/model:preview", series = "Pro", pricingClass = PricingClass.UNKNOWN)
    val catalog = listOf(freeVariant, paidVariant, unknownVariant)
    val pricing = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.PRICING)
    val flash = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.SERIES).single { it.value == "Flash" }
    assertTrue(filterAndSortCloudModels(catalog, selected(pricing.single { it.value == "FREE" }, pricing.single { it.value == "PAID" })).isEmpty())
    assertEquals(setOf("vendor/model:free"),
      filterAndSortCloudModels(catalog, selected(pricing.single { it.value == "FREE" }, flash)).map { it.id }.toSet())
    assertEquals(setOf("vendor/model:preview"),
      filterAndSortCloudModels(catalog, selected(pricing.single { it.value == "UNKNOWN" })).map { it.id }.toSet())
  }

  @Test
  fun availableChatFilterRequiresPositiveProviderAvailabilityAndChatCompatibility() {
    val available = model("available")
    val unavailable = model("offline", availability = CloudModelAvailability.UNAVAILABLE)
    val unknownCompatibility = model("unknown-chat", compatibility = CloudChatCompatibility.UNKNOWN)
    val unknownAvailability = model("unknown-availability", availability = CloudModelAvailability.UNKNOWN)
    val openRouterChat = model("openrouter-chat", provider = CloudProvider.OPENROUTER)
    val models = listOf(available, unavailable, unknownCompatibility, unknownAvailability, openRouterChat)
    assertEquals(
      setOf("available", "offline", "unknown-chat", "unknown-availability", "openrouter-chat"),
      filterAndSortCloudModels(models, defaultCloudPickerFilterState()).map { it.id }.toSet(),
    )
    val option = cloudPickerFilterOptions(models).getValue(CloudPickerFilterCategory.CHAT_COMPATIBILITY).single { it.value == "chat:AVAILABLE" }
    assertEquals(setOf("available", "openrouter-chat"), filterAndSortCloudModels(models, selected(option)).map { it.id }.toSet())
    assertEquals(CloudChatCompatibility.UNKNOWN, unknownCompatibility.chatCompatibility)
    assertFalse(filterAndSortCloudModels(models, selected(option)).any { it.id == "unknown-availability" })
  }

  @Test
  fun addingRestrictiveCategoriesNeverBroadensResultsAndZeroRemainsZero() {
    val catalog = listOf(
      model("target", series = "Flash", type = CloudModelType.MULTIMODAL,
        input = setOf(ModelModality.TEXT, ModelModality.IMAGE),
        output = setOf(ModelModality.TEXT, ModelModality.AUDIO),
        functionCalling = CapabilitySupport.SUPPORTED),
      model("wrong-series", series = "Pro", type = CloudModelType.MULTIMODAL,
        input = setOf(ModelModality.TEXT, ModelModality.IMAGE),
        output = setOf(ModelModality.TEXT, ModelModality.AUDIO),
        functionCalling = CapabilitySupport.SUPPORTED),
      model("wrong-type", series = "Flash", type = CloudModelType.TEXT,
        input = setOf(ModelModality.TEXT, ModelModality.IMAGE),
        output = setOf(ModelModality.TEXT, ModelModality.AUDIO),
        functionCalling = CapabilitySupport.SUPPORTED),
      model("wrong-input", series = "Flash", type = CloudModelType.MULTIMODAL,
        input = setOf(ModelModality.TEXT),
        output = setOf(ModelModality.TEXT, ModelModality.AUDIO),
        functionCalling = CapabilitySupport.SUPPORTED),
      model("wrong-tools", series = "Flash", type = CloudModelType.MULTIMODAL,
        input = setOf(ModelModality.TEXT, ModelModality.IMAGE),
        output = setOf(ModelModality.TEXT, ModelModality.AUDIO),
        functionCalling = CapabilitySupport.UNSUPPORTED),
      model("wrong-output", series = "Flash", type = CloudModelType.MULTIMODAL,
        input = setOf(ModelModality.TEXT, ModelModality.IMAGE),
        output = setOf(ModelModality.TEXT),
        functionCalling = CapabilitySupport.SUPPORTED),
    )
    val options = cloudPickerFilterOptions(catalog)
    fun option(category: CloudPickerFilterCategory, value: String, facet: String = "default") =
      options.getValue(category).single { it.value == value && it.facet == facet }

    var state = CloudPickerFilterState()
    var previous = filterAndSortCloudModels(catalog, state).map { it.id }.toSet()
    val restrictiveSelections = listOf(
      option(CloudPickerFilterCategory.MODEL_TYPE, "MULTIMODAL"),
      option(CloudPickerFilterCategory.SERIES, "Flash"),
      option(CloudPickerFilterCategory.CHAT_COMPATIBILITY, "function:SUPPORTED"),
      option(CloudPickerFilterCategory.INPUT_OUTPUT, "IMAGE", "input"),
      option(CloudPickerFilterCategory.INPUT_OUTPUT, "AUDIO", "output"),
    )

    restrictiveSelections.forEach { criterion ->
      state = state.copy(selected = state.selected + criterion)
      val current = filterAndSortCloudModels(catalog, state).map { it.id }.toSet()
      assertTrue("Adding ${criterion.category}/${criterion.value} broadened results", previous.containsAll(current))
      previous = current
    }
    assertEquals(setOf("target"), previous)

    val structuredSupported = option(CloudPickerFilterCategory.CHAT_COMPATIBILITY, "structured:SUPPORTED")
    val impossible = state.copy(selected = state.selected + structuredSupported)
    assertTrue(filterAndSortCloudModels(catalog, impossible).isEmpty())
    val stillImpossible = impossible.copy(selected = impossible.selected +
      option(CloudPickerFilterCategory.CHAT_COMPATIBILITY, "chat:AVAILABLE"))
    assertTrue(filterAndSortCloudModels(catalog, stillImpossible).isEmpty())
  }

  @Test
  fun pricingUnionCanBroadenItsFacetButStillCombinesWithOtherCategories() {
    val catalog = listOf(
      model("free", pricingClass = PricingClass.FREE),
      model("paid", pricingClass = PricingClass.PAID),
      model("unknown", pricingClass = PricingClass.UNKNOWN),
    )
    val pricing = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.PRICING)
    val free = pricing.single { it.value == "FREE" }
    val paid = pricing.single { it.value == "PAID" }
    val unknown = pricing.single { it.value == "UNKNOWN" }

    val freeResults = filterAndSortCloudModels(catalog, selected(free)).map { it.id }.toSet()
    val freeAndUnknownResults = filterAndSortCloudModels(catalog, selected(free, unknown)).map { it.id }.toSet()
    assertEquals(setOf("free"), freeResults)
    assertEquals(setOf("free", "unknown"), freeAndUnknownResults)
    assertTrue(freeAndUnknownResults.containsAll(freeResults))

    // Free + Paid remains invalid even when Unknown is also selected.
    assertTrue(filterAndSortCloudModels(catalog, selected(free, paid, unknown)).isEmpty())
  }

  @Test
  fun searchAndSortOnlyTransformTheFilteredResultsAndRemovingFiltersRestoresCatalog() {
    val catalog = listOf(
      model("id-alpha", name = "Alpha", series = "Flash"),
      model("id-beta", name = "Beta", series = "Pro"),
      model("id-gamma", name = "Gamma", series = "Flash"),
      model("id-offline", name = "Offline", series = "Flash",
        availability = CloudModelAvailability.UNAVAILABLE,
        compatibility = CloudChatCompatibility.UNKNOWN),
    )
    val flash = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.SERIES)
      .single { it.value == "Flash" }
    val filteredState = selected(flash)
    val filteredIds = filterAndSortCloudModels(catalog, filteredState).map { it.id }.toSet()
    assertEquals(setOf("id-alpha", "id-gamma", "id-offline"), filteredIds)

    val searched = filterAndSortCloudModels(catalog, filteredState.copy(query = "beta"))
    assertTrue(searched.isEmpty())
    val reverseSorted = filterAndSortCloudModels(
      catalog, filteredState.copy(sortOrder = CloudPickerSortOrder.Z_TO_A),
    )
    assertEquals(listOf("id-offline", "id-gamma", "id-alpha"), reverseSorted.map { it.id })
    assertTrue(reverseSorted.all { it.id in filteredIds })

    // Removing the Series criterion re-evaluates the original catalog, including
    // models excluded by that criterion; no previously filtered list is reused.
    assertEquals(
      setOf("id-alpha", "id-beta", "id-gamma", "id-offline"),
      filterAndSortCloudModels(catalog, CloudPickerFilterState()).map { it.id }.toSet(),
    )
  }

}

/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.ui.modelmanager

import com.google.ai.edge.gallery.data.cloud.CapabilitySupport
import com.google.ai.edge.gallery.data.cloud.CloudChatCompatibility
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelAvailability
import com.google.ai.edge.gallery.data.cloud.CloudModelType
import com.google.ai.edge.gallery.data.cloud.isRecognizedCloudModelSeries
import com.google.ai.edge.gallery.data.cloud.ModelModality
import com.google.ai.edge.gallery.data.cloud.PricingClass

internal enum class CloudPickerFilterCategory {
  CHAT_AND_AVAILABILITY,
  MODEL_TYPE,
  SERIES,
  FUNCTION_CALLING,
  INPUT_OUTPUT,
  PRICING,
  STRUCTURED_OUTPUT,
}

internal enum class CloudPickerSortOrder { A_TO_Z, Z_TO_A }

internal data class CloudPickerFilter(
  val category: CloudPickerFilterCategory,
  val value: String,
  val label: String,
  /** Independent facets combine with AND; Model Type/Series use OR, Input/Output use AND. */
  val facet: String = "default",
)

internal data class CloudPickerFilterState(
  val selected: Set<CloudPickerFilter> = emptySet(),
  val query: String = "",
  val sortOrder: CloudPickerSortOrder = CloudPickerSortOrder.A_TO_Z,
)

internal fun defaultCloudPickerFilterState() = CloudPickerFilterState(
  selected = setOf(
    filter(
      CloudPickerFilterCategory.CHAT_AND_AVAILABILITY,
      "${CloudChatCompatibility.CHAT_COMPATIBLE}|${CloudModelAvailability.AVAILABLE}",
      "Chat-compatible · Available",
    ),
  ),
)

internal fun cloudPickerFilterOptions(models: List<CloudModel>): Map<CloudPickerFilterCategory, List<CloudPickerFilter>> =
  linkedMapOf(
    CloudPickerFilterCategory.CHAT_AND_AVAILABILITY to buildList {
      CloudChatCompatibility.entries.forEach { compatibility ->
        CloudModelAvailability.entries.forEach { availability ->
          add(filter(
            CloudPickerFilterCategory.CHAT_AND_AVAILABILITY,
            "${compatibility.name}|${availability.name}",
            "${compatibility.label()} · ${availability.label()}",
          ))
        }
      }
    },
    CloudPickerFilterCategory.MODEL_TYPE to CloudModelType.entries
      .filter { it != CloudModelType.UNKNOWN }
      .map { type -> filter(CloudPickerFilterCategory.MODEL_TYPE, type.name, type.label()) },
    CloudPickerFilterCategory.SERIES to models.mapNotNull { it.modelSeries }
      .filter(::isRecognizedCloudModelSeries)
      .distinct().sorted()
      .map { series -> filter(CloudPickerFilterCategory.SERIES, series, series) },
    CloudPickerFilterCategory.FUNCTION_CALLING to capabilityOptions(CloudPickerFilterCategory.FUNCTION_CALLING, "function", "Function calling"),
    CloudPickerFilterCategory.INPUT_OUTPUT to buildList {
      ModelModality.entries.forEach {
        add(CloudPickerFilter(
          category = CloudPickerFilterCategory.INPUT_OUTPUT,
          value = it.name,
          label = it.label(),
          facet = "input",
        ))
      }
      ModelModality.entries.forEach {
        add(CloudPickerFilter(
          category = CloudPickerFilterCategory.INPUT_OUTPUT,
          value = it.name,
          label = it.label(),
          facet = "output",
        ))
      }
    },
    CloudPickerFilterCategory.PRICING to PricingClass.entries.map { pricing ->
      filter(CloudPickerFilterCategory.PRICING, pricing.name, pricing.label())
    },
    CloudPickerFilterCategory.STRUCTURED_OUTPUT to capabilityOptions(CloudPickerFilterCategory.STRUCTURED_OUTPUT, "structured", "Structured output"),
  )

/**
 * Evaluates every selected criterion against each model in the original catalog.
 *
 * Categories combine with AND. Model Type and Series are OR facets; Input and Output
 * each require every selected modality; Pricing is an inclusion union, except that
 * the mutually exclusive Free + Paid pair is deliberately an empty match.
 */
internal fun filterAndSortCloudModels(models: List<CloudModel>, state: CloudPickerFilterState): List<CloudModel> {
  val query = state.query.trim()
  val selectedByCategory = state.selected.groupBy { it.category }

  val filtered = models.filter { model ->
    matchesSearch(model, query) &&
      selectedByCategory.all { (category, selections) ->
        matchesCategory(model, category, selections)
      }
  }

  val comparator = compareBy<CloudModel>({ it.displayName.lowercase() }, { it.id.lowercase() })
  return when (state.sortOrder) {
    CloudPickerSortOrder.A_TO_Z -> filtered.sortedWith(comparator)
    CloudPickerSortOrder.Z_TO_A -> filtered.sortedWith(comparator.reversed())
  }
}

private fun matchesSearch(model: CloudModel, query: String): Boolean =
  query.isEmpty() ||
    model.displayName.contains(query, ignoreCase = true) ||
    model.id.contains(query, ignoreCase = true)

private fun matchesCategory(
  model: CloudModel,
  category: CloudPickerFilterCategory,
  selections: List<CloudPickerFilter>,
): Boolean {
  if (selections.isEmpty()) return true

  return when (category) {
    // These are alternative values within one facet.
    CloudPickerFilterCategory.MODEL_TYPE,
    CloudPickerFilterCategory.SERIES -> selections.any { matches(model, category, it) }

    // Input and Output are independent facets. Every selected modality in each
    // direction is required; satisfying one direction cannot satisfy the other.
    CloudPickerFilterCategory.INPUT_OUTPUT ->
      selections.groupBy { it.facet }.values.all { directionSelections ->
        directionSelections.all { matches(model, category, it) }
      }

    // Pricing is a union of selected classes, not an intersection. Free and Paid
    // are mutually exclusive classifications and therefore an invalid empty match.
    CloudPickerFilterCategory.PRICING -> {
      val values = selections.map { it.value }.toSet()
      val mutuallyExclusivePair = PricingClass.FREE.name in values && PricingClass.PAID.name in values
      !mutuallyExclusivePair && selections.any { matches(model, category, it) }
    }

    // Independent boolean/metadata criteria combine with AND across categories.
    CloudPickerFilterCategory.CHAT_AND_AVAILABILITY,
    CloudPickerFilterCategory.FUNCTION_CALLING,
    CloudPickerFilterCategory.STRUCTURED_OUTPUT ->
      selections.any { matches(model, category, it) }
  }
}

private fun matches(model: CloudModel, category: CloudPickerFilterCategory, filter: CloudPickerFilter): Boolean = when (category) {
  CloudPickerFilterCategory.CHAT_AND_AVAILABILITY -> {
    val (chatValue, availabilityValue) = filter.value.split('|', limit = 2)
    model.chatCompatibility.name == chatValue && model.availability.name == availabilityValue
  }
  CloudPickerFilterCategory.MODEL_TYPE -> model.modelType.name == filter.value
  CloudPickerFilterCategory.SERIES -> model.modelSeries == filter.value
  CloudPickerFilterCategory.PRICING -> model.pricing.classification.name == filter.value
  CloudPickerFilterCategory.FUNCTION_CALLING -> model.capabilities.functionCalling.name == filter.value.substringAfter(':')
  CloudPickerFilterCategory.STRUCTURED_OUTPUT -> model.capabilities.structuredOutput.name == filter.value.substringAfter(':')
  CloudPickerFilterCategory.INPUT_OUTPUT -> {
    val modalities = if (filter.facet == "input") {
      model.capabilities.inputModalities
    } else {
      model.capabilities.outputModalities
    }
    modalities.any { it.name == filter.value }
  }
}

private fun filter(category: CloudPickerFilterCategory, value: String, label: String) =
  CloudPickerFilter(category, value, label)

private fun PricingClass.label() = when (this) {
  PricingClass.FREE -> "Free"
  PricingClass.PAID -> "Paid"
  PricingClass.UNKNOWN -> "Unknown"
}

private fun capabilityOptions(category: CloudPickerFilterCategory, facet: String, label: String) =
  CapabilitySupport.entries.map { filter(category, "$facet:${it.name}", "$label: ${it.label()}") }

private fun CapabilitySupport.label() = when (this) {
  CapabilitySupport.SUPPORTED -> "Supported"
  CapabilitySupport.UNSUPPORTED -> "Unsupported"
  CapabilitySupport.UNKNOWN -> "Unknown"
}

private fun CloudChatCompatibility.label() = when (this) {
  CloudChatCompatibility.CHAT_COMPATIBLE -> "Chat-compatible"
  CloudChatCompatibility.SPECIALIZED -> "Specialized"
  CloudChatCompatibility.UNKNOWN -> "Chat compatibility unknown"
}

private fun CloudModelAvailability.label() = when (this) {
  CloudModelAvailability.AVAILABLE -> "Available"
  CloudModelAvailability.UNAVAILABLE -> "Unavailable"
  CloudModelAvailability.UNKNOWN -> "Unknown"
}

private fun CloudModelType.label() = when (this) {
  CloudModelType.TEXT -> "Text"
  CloudModelType.MULTIMODAL -> "Multimodal"
  CloudModelType.IMAGE -> "Image"
  CloudModelType.AUDIO -> "Audio"
  CloudModelType.VIDEO -> "Video"
  CloudModelType.EMBEDDING -> "Embedding"
  CloudModelType.SPECIALIZED -> "Specialized"
  CloudModelType.UNKNOWN -> error("Unknown model type is internal and not filterable")
}

internal fun CloudPickerFilterCategory.label() = when (this) {
  CloudPickerFilterCategory.CHAT_AND_AVAILABILITY -> "Chat compatibility & availability"
  CloudPickerFilterCategory.MODEL_TYPE -> "Model Type"
  CloudPickerFilterCategory.SERIES -> "Series"
  CloudPickerFilterCategory.FUNCTION_CALLING -> "Function calling"
  CloudPickerFilterCategory.INPUT_OUTPUT -> "Input / Output"
  CloudPickerFilterCategory.PRICING -> "Pricing"
  CloudPickerFilterCategory.STRUCTURED_OUTPUT -> "Structured output"
}

private fun ModelModality.label() = when (this) {
  ModelModality.TEXT -> "Text"
  ModelModality.IMAGE -> "Image"
  ModelModality.AUDIO -> "Audio"
  ModelModality.VIDEO -> "Video"
  ModelModality.FILE -> "File"
  ModelModality.EMBEDDING -> "Embedding"
}


/** Pricing is an inclusion union; Free and Paid are mutually exclusive selections. */
internal fun toggleCloudPickerFilter(state: CloudPickerFilterState, option: CloudPickerFilter): CloudPickerFilterState {
  if (option in state.selected) return state.copy(selected = state.selected - option)
  if (option.category == CloudPickerFilterCategory.PRICING) {
    val disallowed = when (option.value) {
      PricingClass.FREE.name -> PricingClass.PAID.name
      PricingClass.PAID.name -> PricingClass.FREE.name
      else -> null
    }
    if (disallowed != null && state.selected.any { it.category == CloudPickerFilterCategory.PRICING && it.value == disallowed }) return state
  }
  return state.copy(selected = state.selected + option)
}

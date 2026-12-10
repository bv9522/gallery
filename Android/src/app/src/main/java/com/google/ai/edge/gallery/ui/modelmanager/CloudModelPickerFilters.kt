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
import com.google.ai.edge.gallery.data.cloud.ModelModality
import com.google.ai.edge.gallery.data.cloud.PricingClass

internal enum class CloudPickerFilterCategory {
  CHAT_AND_AVAILABILITY,
  FAMILY_AND_TYPE,
  FUNCTION_CALLING,
  MODALITIES,
  STRUCTURED_OUTPUT,
}

internal enum class CloudPickerSortOrder { A_TO_Z, Z_TO_A }

internal data class CloudPickerFilter(
  val category: CloudPickerFilterCategory,
  val value: String,
  val label: String,
  /** Independent sub-facets combine with AND; choices within each facet combine with OR. */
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
      PricingClass.entries.forEach { pricing ->
        add(CloudPickerFilter(
          category = CloudPickerFilterCategory.CHAT_AND_AVAILABILITY,
          value = pricing.name,
          label = "Price: ${pricing.label()}",
          facet = "pricing",
        ))
      }
    },
    CloudPickerFilterCategory.FAMILY_AND_TYPE to buildList {
      CloudModelType.entries.forEach { add(filter(CloudPickerFilterCategory.FAMILY_AND_TYPE, "type:$it", it.label())) }
      models.mapNotNull { it.modelSeries }.distinct().sorted().forEach { add(filter(CloudPickerFilterCategory.FAMILY_AND_TYPE, "series:$it", it)) }
      models.mapNotNull { it.family }.distinct().sorted().forEach { add(filter(CloudPickerFilterCategory.FAMILY_AND_TYPE, "family:$it", "Family: $it")) }
    },
    CloudPickerFilterCategory.FUNCTION_CALLING to capabilityOptions(CloudPickerFilterCategory.FUNCTION_CALLING, "function", "Function calling"),
    CloudPickerFilterCategory.MODALITIES to buildList {
      ModelModality.entries.forEach { add(filter(CloudPickerFilterCategory.MODALITIES, "input:${it.name}", "Input: ${it.label()}")) }
      add(filter(CloudPickerFilterCategory.MODALITIES, "input:UNKNOWN", "Input: Not reported"))
      ModelModality.entries.forEach { add(filter(CloudPickerFilterCategory.MODALITIES, "output:${it.name}", "Output: ${it.label()}")) }
      add(filter(CloudPickerFilterCategory.MODALITIES, "output:UNKNOWN", "Output: Not reported"))
    },
    CloudPickerFilterCategory.STRUCTURED_OUTPUT to capabilityOptions(CloudPickerFilterCategory.STRUCTURED_OUTPUT, "structured", "Structured output"),
  )

internal fun filterAndSortCloudModels(models: List<CloudModel>, state: CloudPickerFilterState): List<CloudModel> {
  val query = state.query.trim()
  val selectedByCategory = state.selected.groupBy { it.category }
  val filtered = models.filter { model ->
    (query.isEmpty() || model.displayName.contains(query, ignoreCase = true) || model.id.contains(query, ignoreCase = true)) &&
      selectedByCategory.all { (category, selected) ->
        selected.groupBy { it.facet }.values.all { sameFacet -> sameFacet.any { matches(model, category, it) } }
      }
  }
  val comparator = compareBy<CloudModel>({ it.displayName.lowercase() }, { it.id.lowercase() })
  return when (state.sortOrder) {
    CloudPickerSortOrder.A_TO_Z -> filtered.sortedWith(comparator)
    CloudPickerSortOrder.Z_TO_A -> filtered.sortedWith(comparator.reversed())
  }
}

private fun matches(model: CloudModel, category: CloudPickerFilterCategory, filter: CloudPickerFilter): Boolean = when (category) {
  CloudPickerFilterCategory.CHAT_AND_AVAILABILITY -> if (filter.facet == "pricing") {
    model.pricing.classification.name == filter.value
  } else {
    val (chatValue, availabilityValue) = filter.value.split('|', limit = 2)
    model.chatCompatibility.name == chatValue && model.availability.name == availabilityValue
  }
  CloudPickerFilterCategory.FAMILY_AND_TYPE -> when {
    filter.value.startsWith("type:") -> model.modelType.name == filter.value.substringAfter(':')
    filter.value.startsWith("series:") -> model.modelSeries == filter.value.substringAfter(':')
    filter.value.startsWith("family:") -> model.family == filter.value.substringAfter(':')
    else -> false
  }
  CloudPickerFilterCategory.FUNCTION_CALLING -> model.capabilities.functionCalling.name == filter.value.substringAfter(':')
  CloudPickerFilterCategory.STRUCTURED_OUTPUT -> model.capabilities.structuredOutput.name == filter.value.substringAfter(':')
  CloudPickerFilterCategory.MODALITIES -> {
    val prefix = filter.value.substringBefore(':')
    val modalityName = filter.value.substringAfter(':')
    val modalities = if (prefix == "input") model.capabilities.inputModalities else model.capabilities.outputModalities
    if (modalityName == "UNKNOWN") modalities.isEmpty() else modalities.any { it.name == modalityName }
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
  CloudModelType.CONVERSATIONAL_GENERAL -> "Conversational / General"
  CloudModelType.IMAGE -> "Image"
  CloudModelType.AUDIO_MUSIC -> "Audio / Music"
  CloudModelType.VIDEO -> "Video"
  CloudModelType.EMBEDDING -> "Embedding"
  CloudModelType.OTHER_SPECIALIZED -> "Other specialized"
  CloudModelType.UNKNOWN -> "Unknown type"
}

internal fun CloudPickerFilterCategory.label() = when (this) {
  CloudPickerFilterCategory.CHAT_AND_AVAILABILITY -> "Chat compatibility & availability"
  CloudPickerFilterCategory.FAMILY_AND_TYPE -> "Family / Type"
  CloudPickerFilterCategory.FUNCTION_CALLING -> "Function calling"
  CloudPickerFilterCategory.MODALITIES -> "Input / Output modalities"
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

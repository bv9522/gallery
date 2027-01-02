/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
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
import com.google.ai.edge.gallery.data.cloud.CloudCapabilityGroup
import com.google.ai.edge.gallery.data.cloud.CloudEffectiveTier
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelAvailability
import com.google.ai.edge.gallery.data.cloud.currentAt
import com.google.ai.edge.gallery.data.cloud.resolveCloudEffectiveTier
import com.google.ai.edge.gallery.data.cloud.supportsAnyCapability

internal enum class CloudPickerFilterCategory {
  AVAILABILITY,
  PRICING,
  CAPABILITIES,
}

internal enum class CloudPickerSortOrder { A_TO_Z, Z_TO_A }

internal data class CloudPickerFilter(
  val category: CloudPickerFilterCategory,
  val value: String,
  val label: String,
  /** Independent categories combine with AND; selected values in each category combine with OR. */
  val facet: String = "default",
)

internal data class CloudPickerFilterState(
  val selected: Set<CloudPickerFilter> = emptySet(),
  val query: String = "",
  val sortOrder: CloudPickerSortOrder = CloudPickerSortOrder.A_TO_Z,
)

internal fun defaultCloudPickerFilterState() = CloudPickerFilterState()

/** Age field-specific evidence at the presentation boundary; never present stale price as Free. */
internal fun currentCloudPickerModels(
  models: List<CloudModel>,
  nowEpochMillis: Long = System.currentTimeMillis(),
): List<CloudModel> = models.map { it.currentAt(nowEpochMillis) }

/**
 * Pricing filters describe the effective route the Picker can currently authorize, not merely
 * the published price label. Free and Paid are the only user-facing pricing choices.
 */
@Suppress("UNUSED_PARAMETER")
internal fun cloudPickerFilterOptions(models: List<CloudModel>): Map<CloudPickerFilterCategory, List<CloudPickerFilter>> =
  linkedMapOf(
    CloudPickerFilterCategory.AVAILABILITY to CloudModelAvailability.entries.map { availability ->
      filter(CloudPickerFilterCategory.AVAILABILITY, availability.name, availability.label())
    },
    CloudPickerFilterCategory.PRICING to listOf(
      filter(CloudPickerFilterCategory.PRICING, CloudEffectiveTier.FREE.name, "Free"),
      filter(CloudPickerFilterCategory.PRICING, CloudEffectiveTier.PAID.name, "Paid"),
    ),
    CloudPickerFilterCategory.CAPABILITIES to CloudCapabilityGroup.entries.map { group ->
      filter(CloudPickerFilterCategory.CAPABILITIES, group.name, group.label())
    },
  )

/** Evaluates every selection against the original catalogue, never a prior filtered result. */
internal fun filterAndSortCloudModels(models: List<CloudModel>, state: CloudPickerFilterState): List<CloudModel> {
  val query = state.query.trim()
  val selectedByCategory = state.selected.groupBy { it.category }
  val filtered = models.filter { model ->
    matchesSearch(model, query) && selectedByCategory.all { (category, selections) ->
      selections.any { matches(model, category, it) }
    }
  }
  val comparator = compareBy<CloudModel>({ it.displayName.lowercase() }, { it.id.lowercase() })
  return when (state.sortOrder) {
    CloudPickerSortOrder.A_TO_Z -> filtered.sortedWith(comparator)
    CloudPickerSortOrder.Z_TO_A -> filtered.sortedWith(comparator.reversed())
  }
}

private fun matchesSearch(model: CloudModel, query: String): Boolean =
  query.isEmpty() || model.displayName.contains(query, ignoreCase = true) || model.id.contains(query, ignoreCase = true)

private fun matches(model: CloudModel, category: CloudPickerFilterCategory, filter: CloudPickerFilter): Boolean = when (category) {
  CloudPickerFilterCategory.CAPABILITIES -> runCatching {
    model.supportsAnyCapability(setOf(CloudCapabilityGroup.valueOf(filter.value)))
  }.getOrDefault(false)
  CloudPickerFilterCategory.AVAILABILITY -> model.availability.name == filter.value
  CloudPickerFilterCategory.PRICING -> {
    val tier = resolveCloudEffectiveTier(
      model = model,
      entitlement = model.selectedAccountEntitlement,
      exactModelAccountAccess = CapabilitySupport.UNKNOWN,
      paidUsageEnabled = model.paidUsageEnabled,
      requireExactModelAccountAccess = false,
    ).tier
    tier.name == filter.value
  }
}

private fun filter(category: CloudPickerFilterCategory, value: String, label: String) =
  CloudPickerFilter(category, value, label)

private fun CloudCapabilityGroup.label() = when (this) {
  CloudCapabilityGroup.ANALYSIS -> "Analysis"
  CloudCapabilityGroup.EDITING -> "Editing"
  CloudCapabilityGroup.GENERATION -> "Generation"
  CloudCapabilityGroup.EMBEDDING -> "Embedding"
}

private fun CloudModelAvailability.label() = when (this) {
  CloudModelAvailability.AVAILABLE -> "Available"
  CloudModelAvailability.UNAVAILABLE -> "Unavailable"
  CloudModelAvailability.UNKNOWN -> "Unknown"
}

internal fun CloudPickerFilterCategory.label() = when (this) {
  CloudPickerFilterCategory.AVAILABILITY -> "Availability"
  CloudPickerFilterCategory.PRICING -> "Pricing"
  CloudPickerFilterCategory.CAPABILITIES -> "Capabilities"
}

/** Pricing choices are mutually exclusive; selecting one replaces the other. */
internal fun toggleCloudPickerFilter(state: CloudPickerFilterState, option: CloudPickerFilter): CloudPickerFilterState {
  if (option in state.selected) return state.copy(selected = state.selected - option)
  if (option.category == CloudPickerFilterCategory.PRICING) {
    val existingPricing = state.selected.filter { it.category == CloudPickerFilterCategory.PRICING }.toSet()
    return state.copy(selected = (state.selected - existingPricing) + option)
  }
  return state.copy(selected = state.selected + option)
}

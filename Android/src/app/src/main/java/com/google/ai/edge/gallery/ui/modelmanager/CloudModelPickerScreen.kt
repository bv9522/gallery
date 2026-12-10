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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.AssistChip
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.google.ai.edge.gallery.data.cloud.CloudChatCompatibility
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelCatalogViewModel
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.CapabilitySupport
import com.google.ai.edge.gallery.data.cloud.PricingClass

/**
 * Provider-native cloud model picker shown before chat launch. Catalogs are fetched dynamically;
 * Paid and Unknown entries remain selectable and require explicit first-use acknowledgement.
 */
@Composable
fun CloudModelPickerScreen(
  onBack: () -> Unit,
  onModelSelected: (CloudModel, Boolean) -> Unit,
  modifier: Modifier = Modifier,
  viewModel: CloudModelCatalogViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsState()
  var provider by remember { mutableStateOf(CloudProvider.GEMINI_DEVELOPER) }
  var apiKey by remember(provider) { mutableStateOf("") }

  LaunchedEffect(Unit) { viewModel.refreshAll() }

  val snapshot = state.snapshots[provider]
  val configured = provider in state.configuredProviders
  val loading = provider in state.loadingProviders

  Column(
    modifier = modifier.fillMaxSize().padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text("Choose a cloud model", style = MaterialTheme.typography.headlineSmall)
    Text(
      "Cloud models are separate from local Gemma downloads. Provider API usage and pricing depend on the selected model and account.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      CloudProvider.entries.forEach { item ->
        Button(onClick = { provider = item }, enabled = provider != item) {
          Text(if (item == CloudProvider.GEMINI_DEVELOPER) "Gemini" else "OpenRouter")
        }
      }
    }
    if (!configured) {
      Text(
        "Add an API key to load this provider's live model catalog.",
        style = MaterialTheme.typography.bodyMedium,
      )
      OutlinedTextField(
        value = apiKey,
        onValueChange = { apiKey = it },
        label = { Text("API key") },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      Button(
        enabled = apiKey.isNotBlank(),
        onClick = {
          viewModel.saveApiKey(provider, apiKey.trim())
          apiKey = ""
          viewModel.refresh(provider)
          if (provider == CloudProvider.OPENROUTER) viewModel.refreshOpenRouterUsage()
        },
      ) { Text("Save key and load catalog") }
    } else {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { viewModel.refresh(provider) }, enabled = !loading) {
          Text(if (loading) "Refreshing…" else "Refresh catalog")
        }
        TextButton(onClick = { viewModel.clearApiKey(provider) }) { Text("Remove key") }
      }
    }
    state.errors[provider]?.let {
      Text("Catalog error: $it", color = MaterialTheme.colorScheme.error)
    }
    snapshot?.let {
      if (it.isStale) {
        Text(
          "Showing the last successful catalog. Refresh failed: ${it.refreshError.orEmpty()}",
          color = MaterialTheme.colorScheme.error,
        )
      }
      Text("${it.models.size} models • refreshed ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.fetchedAtEpochMillis))}")
      CloudModelPickerModelList(models = it.models, onModelSelected = onModelSelected)
    } ?: if (loading) {
      CircularProgressIndicator()
    } else if (configured) {
      Text("No catalog loaded yet. Refresh to try again.")
    } else {
      Unit
    }
    if (provider == CloudProvider.OPENROUTER) {
      state.openRouterUsage?.let { usage ->
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Text("OpenRouter account usage", style = MaterialTheme.typography.titleSmall)
          usage.freeModelQuota?.let { quota ->
            Text(
              "Free-model requests today: ${quota.usedToday} used • ${quota.remainingToday} remaining • ${quota.dailyLimit} daily limit (UTC reset)",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              "Free-model rate limit: ${quota.requestsPerMinuteLimit} requests per minute",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          } ?: Text(
            "Free-model daily request quota was not reported.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          usage.usageUsdToday?.let {
            Text("Usage today: ${formatUsd(it)}", style = MaterialTheme.typography.bodySmall)
          }
          usage.remainingCreditUsd?.let {
            Text("Remaining account credit/limit: ${formatUsd(it)}", style = MaterialTheme.typography.bodySmall)
          }
          Text(
            "Updated ${java.text.DateFormat.getTimeInstance().format(java.util.Date(usage.fetchedAtEpochMillis))}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      state.openRouterUsageError?.let {
        Text("Usage information unavailable: $it", color = MaterialTheme.colorScheme.error)
      }
    }
    TextButton(onClick = onBack) { Text("Back") }
  }

}


/**
 * Stateless catalog-list boundary so model-selection and cost-acknowledgement behavior can be
 * exercised with deterministic catalog data, without Hilt, credentials, or provider requests.
 */
@Composable
internal fun CloudModelPickerModelList(
  models: List<CloudModel>,
  onModelSelected: (CloudModel, Boolean) -> Unit,
) {
  var pendingModel by remember { mutableStateOf<CloudModel?>(null) }
  var filterState by remember { mutableStateOf(defaultCloudPickerFilterState()) }
  var filterSectionExpanded by remember { mutableStateOf(false) }
  var expandedCategories by remember { mutableStateOf(emptySet<CloudPickerFilterCategory>()) }
  var expandedMetadata by remember { mutableStateOf(emptySet<String>()) }
  val filterOptions = remember(models) { cloudPickerFilterOptions(models) }
  val visibleModels = remember(models, filterState) { filterAndSortCloudModels(models, filterState) }
  val filtersActive = filterState.selected.isNotEmpty()

  LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    item {
      TextButton(
        onClick = { filterSectionExpanded = !filterSectionExpanded },
        modifier = Modifier.fillMaxWidth().testTag("filter_section_toggle"),
      ) {
        Text(
          "Filter & Search  ${if (filterSectionExpanded) "▾" else "▸"}",
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }
    if (filterSectionExpanded) {
      item {
        OutlinedTextField(
          value = filterState.query,
          onValueChange = { filterState = filterState.copy(query = it) },
          label = { Text("Search name or model ID") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("cloud_picker_search"),
        )
      }
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Sort", style = MaterialTheme.typography.labelLarge)
          FilterChip(
            selected = filterState.sortOrder == CloudPickerSortOrder.A_TO_Z,
            onClick = { filterState = filterState.copy(sortOrder = CloudPickerSortOrder.A_TO_Z) },
            label = { Text("A–Z") },
          )
          FilterChip(
            selected = filterState.sortOrder == CloudPickerSortOrder.Z_TO_A,
            onClick = { filterState = filterState.copy(sortOrder = CloudPickerSortOrder.Z_TO_A) },
            label = { Text("Z–A") },
          )
        }
      }
      filterOptions.forEach { (category, options) ->
        item(key = "category:${category.name}") {
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            TextButton(
              onClick = {
                expandedCategories = if (category in expandedCategories) expandedCategories - category
                else expandedCategories + category
              },
              modifier = Modifier.fillMaxWidth().height(40.dp).testTag("filter_category_${category.name}"),
            ) {
              Text(
                "${category.label()}  ${if (category in expandedCategories) "▾" else "▸"}",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.fillMaxWidth(),
              )
            }
            if (category in expandedCategories) {
              LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp),
              ) {
                items(options, key = { "${category.name}:${it.facet}:${it.value}" }) { option ->
                  val selected = option in filterState.selected
                  FilterChip(
                    selected = selected,
                    onClick = {
                      filterState = filterState.copy(
                        selected = if (selected) filterState.selected - option else filterState.selected + option,
                      )
                    },
                    label = { Text(option.label) },
                    modifier = Modifier.testTag(
                      "filter_option_${category.name}_${option.value.replace(':', '_').replace('|', '_')}${if (option.facet == "default") "" else "_${option.facet}"}"
                    ),
                  )
                }
              }
            }
          }
        }
      }
    }
    if (filterState.selected.isNotEmpty() || filterState.query.isNotBlank()) {
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          if (filterState.selected.isNotEmpty()) {
            Text("Active:", style = MaterialTheme.typography.labelSmall)
            LazyRow(
              modifier = Modifier.weight(1f),
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              items(filterState.selected.toList(), key = { "${it.category}:${it.facet}:${it.value}" }) { active ->
                FilterChip(
                  selected = true,
                  onClick = { filterState = filterState.copy(selected = filterState.selected - active) },
                  label = { Text("${active.label} ×") },
                  modifier = Modifier.testTag(
                    "active_filter_${active.category.name}_${active.value.replace(':', '_').replace('|', '_')}${if (active.facet == "default") "" else "_${active.facet}"}"
                  ),
                )
              }
            }
          } else {
            Text("Search active", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
          }
          TextButton(onClick = { filterState = CloudPickerFilterState() }) { Text("Clear all") }
        }
      }
    }
    item {
      Text(
        if (filtersActive || filterState.query.isNotBlank()) "${visibleModels.size} matching models"
        else "${visibleModels.size} catalog models",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("cloud_picker_result_count"),
      )
    }
    items(visibleModels, key = { "${it.provider}:${it.id}" }) { model ->
      val detailsExpanded = model.id in expandedMetadata
      Column(
        modifier = Modifier.fillMaxWidth().testTag("cloud_model_${model.id}").clickable(
          enabled = model.availability != com.google.ai.edge.gallery.data.cloud.CloudModelAvailability.UNAVAILABLE,
        ) {
          if (model.pricing.classification == PricingClass.FREE) {
            onModelSelected(model, false)
          } else {
            pendingModel = model
          }
        }.padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Text(model.displayName, style = MaterialTheme.typography.titleMedium)
        Text(model.id, style = MaterialTheme.typography.bodySmall)
        model.family?.let { Text("Family: $it", style = MaterialTheme.typography.bodySmall) }
        Text("Type: ${model.modelType.name.lowercase().replace('_', ' ')}", style = MaterialTheme.typography.bodySmall)
        Text(
          "Chat compatibility: " + when (model.chatCompatibility) {
            CloudChatCompatibility.CHAT_COMPATIBLE -> "chat-compatible"
            CloudChatCompatibility.SPECIALIZED -> "specialized"
            CloudChatCompatibility.UNKNOWN -> "unknown"
          },
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          "Catalog availability: " + when (model.availability) {
            com.google.ai.edge.gallery.data.cloud.CloudModelAvailability.AVAILABLE -> "available"
            com.google.ai.edge.gallery.data.cloud.CloudModelAvailability.UNAVAILABLE -> "unavailable"
            com.google.ai.edge.gallery.data.cloud.CloudModelAvailability.UNKNOWN -> "not reported"
          },
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          when (model.pricing.classification) {
            PricingClass.FREE -> "Free"
            PricingClass.PAID -> "Paid"
            PricingClass.UNKNOWN -> "Unknown pricing"
          },
          color = when (model.pricing.classification) {
            PricingClass.FREE -> MaterialTheme.colorScheme.primary
            PricingClass.PAID -> MaterialTheme.colorScheme.error
            PricingClass.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
          },
          style = MaterialTheme.typography.labelMedium,
        )
        AssistChip(
          onClick = {
            expandedMetadata = if (detailsExpanded) expandedMetadata - model.id else expandedMetadata + model.id
          },
          label = { Text(if (detailsExpanded) "Details ▾" else "Details ▸") },
          modifier = Modifier.testTag("model_details_${model.id}"),
        )
        if (detailsExpanded) {
          modelCapabilitySummary(model).forEach { detail ->
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          if (model.supportedGenerationMethods.isNotEmpty()) {
            Text(
              "Generation methods: ${model.supportedGenerationMethods.sorted().joinToString()}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          } else {
            Text("Generation methods: not reported", style = MaterialTheme.typography.bodySmall)
          }
          model.pricing.notes?.let { Text("Pricing notes: $it", style = MaterialTheme.typography.bodySmall) }
          model.availabilityNotes?.let { Text("Availability note: $it", style = MaterialTheme.typography.bodySmall) }
          model.capabilitySourceUrl?.let {
            Text("Capability source: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
      HorizontalDivider()
    }
  }

  pendingModel?.let { model ->
    AlertDialog(
      onDismissRequest = { pendingModel = null },
      title = { Text(if (model.pricing.classification == PricingClass.PAID) "Paid model" else "Unknown pricing") },
      text = {
        Text(
          if (model.pricing.classification == PricingClass.PAID) {
            "This model is classified as Paid. Your provider may charge for input or output tokens. Continue only if you accept those possible charges."
          } else {
            "The provider did not supply reliable pricing information for this model. It may require a funded account or incur charges. Continue only if you accept that uncertainty."
          }
        )
      },
      confirmButton = {
        Button(onClick = {
          pendingModel = null
          onModelSelected(model, true)
        }) { Text("I understand — continue") }
      },
      dismissButton = {
        TextButton(onClick = { pendingModel = null }) { Text("Cancel") }
      },
    )
  }
}


/** Human-readable catalog facts; UNKNOWN is shown explicitly rather than treated as unsupported. */
private fun modelCapabilitySummary(model: CloudModel): List<String> = buildList {
  val capabilities = model.capabilities
  add("Input: ${capabilities.inputModalities.sortedBy { it.name }.joinToString { it.name.lowercase() }.ifEmpty { "not reported" }}")
  add("Output: ${capabilities.outputModalities.sortedBy { it.name }.joinToString { it.name.lowercase() }.ifEmpty { "not reported" }}")
  add(
    "Streaming: ${capabilities.streaming.label()} • Function calling: ${capabilities.functionCalling.label()} • Structured output: ${capabilities.structuredOutput.label()}"
  )
  add("Context window: ${capabilities.contextWindowTokens?.let { "$it tokens" } ?: "not reported"}")
  add("Maximum output: ${capabilities.maxOutputTokens?.let { "$it tokens" } ?: "not reported"}")
  val inputPrice = model.pricing.inputUsdPerMillionTokens
  val outputPrice = model.pricing.outputUsdPerMillionTokens
  add(
    "Listed price per 1M tokens: input ${inputPrice?.let(::formatUsd) ?: "not reported"} • output ${outputPrice?.let(::formatUsd) ?: "not reported"}"
  )
  add(
    "Funded account: " + when (model.pricing.requiresFundedAccount) {
      true -> "required"
      false -> "not required"
      null -> "requirement not reported"
    }
  )
}

private fun CapabilitySupport.label(): String = when (this) {
  CapabilitySupport.SUPPORTED -> "supported"
  CapabilitySupport.UNSUPPORTED -> "not supported"
  CapabilitySupport.UNKNOWN -> "not reported"
}

private fun formatUsd(value: Double): String =
  "$" + java.text.DecimalFormat("0.######").format(value)

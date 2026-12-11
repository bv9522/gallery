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
      val metadataKey = "${model.provider}:${model.id}"
      val detailsExpanded = metadataKey in expandedMetadata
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
        AssistChip(
          onClick = {
            expandedMetadata = if (detailsExpanded) expandedMetadata - metadataKey else expandedMetadata + metadataKey
          },
          label = { Text(if (detailsExpanded) "Details ▾" else "Details ▸") },
          modifier = Modifier.testTag("model_details_${model.id}"),
        )
        if (detailsExpanded) ModelMetadataDetails(model)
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


@Composable
private fun ModelMetadataDetails(model: CloudModel) {
  val capabilities = model.capabilities
  Column(
    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, end = 8.dp, bottom = 8.dp)
      .testTag("model_metadata_${model.id}"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    MetadataGroup("Provider & identity") {
      MetadataLine("Provider", model.provider.displayLabel())
      MetadataLine("Provider attribution", model.providerAttribution ?: "Not reported")
      MetadataLine("Display name", model.displayName)
      MetadataLine("Exact model ID", model.id)
      MetadataLine("Description", model.description ?: "Not reported")
    }
    MetadataGroup("Family & type") {
      MetadataLine("Family", model.family ?: "Unknown")
      MetadataLine("Series", model.modelSeries ?: "Unknown")
      MetadataLine("Model type", model.modelType.displayLabel())
      MetadataLine("Gallery chat compatibility", model.chatCompatibility.displayLabel())
      MetadataLine("Provider catalog availability", model.availability.displayLabel())
    }
    MetadataGroup("Capabilities") {
      MetadataLine("Input modalities", capabilities.inputModalities.sortedBy { it.name }
        .joinToString { it.displayLabel() }.ifEmpty { "Not reported" })
      MetadataLine("Output modalities", capabilities.outputModalities.sortedBy { it.name }
        .joinToString { it.displayLabel() }.ifEmpty { "Not reported" })
      MetadataLine("Streaming support", capabilities.streaming.label())
      MetadataLine("Function calling support", capabilities.functionCalling.label())
      MetadataLine("Structured output support", capabilities.structuredOutput.label())
      MetadataLine("Thinking levels", capabilities.thinkingLevels.sortedBy { it.name }
        .joinToString { it.name.lowercase().replaceFirstChar(Char::uppercase) }.ifEmpty { "Not reported" })
      MetadataLine("Context window", capabilities.contextWindowTokens?.let { "$it tokens" } ?: "Unknown")
      MetadataLine("Maximum output", capabilities.maxOutputTokens?.let { "$it tokens" } ?: "Unknown")
      MetadataLine("Supported generation methods", when {
        model.supportedGenerationMethods.isNotEmpty() -> model.supportedGenerationMethods.sorted().joinToString()
        model.generationMethodsReported -> "None reported"
        else -> "Not reported"
      })
    }
    MetadataGroup("Pricing") {
      MetadataLine("Pricing classification", model.pricing.classification.displayLabel())
      MetadataLine("Input price", model.pricing.inputUsdPerMillionTokens?.let { "${formatUsd(it)} per 1M tokens" } ?: "Not reported")
      MetadataLine("Output price", model.pricing.outputUsdPerMillionTokens?.let { "${formatUsd(it)} per 1M tokens" } ?: "Not reported")
      MetadataLine("Funded account requirement", when (model.pricing.requiresFundedAccount) {
        true -> "Required"
        false -> "Not required"
        null -> "Unknown"
      })
      MetadataLine("Pricing note", model.pricing.notes ?: "Not reported")
      MetadataLine("Pricing source", model.pricing.sourceUrl ?: "Not reported")
    }
    MetadataGroup("Availability & sources") {
      MetadataLine("Availability note", model.availabilityNotes ?: "Not reported")
      MetadataLine("Availability source", model.availabilitySourceUrl ?: "Not reported")
      MetadataLine("Capability documentation", model.capabilitySourceUrl ?: "Not reported; no exact-model capability source is registered")
    }
  }
}

@Composable
private fun MetadataGroup(title: String, content: @Composable () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    content()
  }
}

@Composable
private fun MetadataLine(label: String, value: String) {
  Text("$label: $value", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun CloudProvider.displayLabel() = when (this) {
  CloudProvider.GEMINI_DEVELOPER -> "Google Gemini API"
  CloudProvider.OPENROUTER -> "OpenRouter"
}

private fun com.google.ai.edge.gallery.data.cloud.CloudModelAvailability.displayLabel() = when (this) {
  com.google.ai.edge.gallery.data.cloud.CloudModelAvailability.AVAILABLE -> "Available"
  com.google.ai.edge.gallery.data.cloud.CloudModelAvailability.UNAVAILABLE -> "Unavailable"
  com.google.ai.edge.gallery.data.cloud.CloudModelAvailability.UNKNOWN -> "Unknown"
}

private fun CloudChatCompatibility.displayLabel() = when (this) {
  CloudChatCompatibility.CHAT_COMPATIBLE -> "Chat-compatible"
  CloudChatCompatibility.SPECIALIZED -> "Specialized workflow"
  CloudChatCompatibility.UNKNOWN -> "Unknown"
}

private fun com.google.ai.edge.gallery.data.cloud.CloudModelType.displayLabel() = when (this) {
  com.google.ai.edge.gallery.data.cloud.CloudModelType.TEXT -> "Text"
  com.google.ai.edge.gallery.data.cloud.CloudModelType.MULTIMODAL -> "Multimodal"
  com.google.ai.edge.gallery.data.cloud.CloudModelType.IMAGE -> "Image"
  com.google.ai.edge.gallery.data.cloud.CloudModelType.AUDIO -> "Audio"
  com.google.ai.edge.gallery.data.cloud.CloudModelType.VIDEO -> "Video"
  com.google.ai.edge.gallery.data.cloud.CloudModelType.EMBEDDING -> "Embedding"
  com.google.ai.edge.gallery.data.cloud.CloudModelType.SPECIALIZED -> "Specialized"
  com.google.ai.edge.gallery.data.cloud.CloudModelType.UNKNOWN -> "Unknown"
}

private fun com.google.ai.edge.gallery.data.cloud.ModelModality.displayLabel() =
  name.lowercase().replaceFirstChar(Char::uppercase)

private fun PricingClass.displayLabel() = when (this) {
  PricingClass.FREE -> "Free"
  PricingClass.PAID -> "Paid"
  PricingClass.UNKNOWN -> "Unknown"
}

private fun CapabilitySupport.label(): String = when (this) {
  CapabilitySupport.SUPPORTED -> "supported"
  CapabilitySupport.UNSUPPORTED -> "not supported"
  CapabilitySupport.UNKNOWN -> "not reported"
}

private fun formatUsd(value: Double): String =
  "$" + java.text.DecimalFormat("0.######").format(value)

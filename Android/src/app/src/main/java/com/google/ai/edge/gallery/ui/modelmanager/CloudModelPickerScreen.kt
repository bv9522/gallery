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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
  var showAllModels by remember { mutableStateOf(false) }
  val visibleModels = remember(models, showAllModels) {
    if (showAllModels) models
    else models.filter { it.chatCompatibility == CloudChatCompatibility.CHAT_COMPATIBLE }
  }

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    TextButton(onClick = { showAllModels = !showAllModels }) {
      Text(if (showAllModels) "Show chat-compatible models only" else "Show all models")
    }
    Text(
      if (showAllModels) "Showing ${visibleModels.size} of ${models.size} catalog models. Specialized and unknown entries may not support chat."
      else "Showing ${visibleModels.size} chat-compatible models. Specialized and unknown entries are hidden.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      items(visibleModels, key = { "${it.provider}:${it.id}" }) { model ->
        Column(
          modifier = Modifier.fillMaxWidth().clickable(
            enabled = model.availability == com.google.ai.edge.gallery.data.cloud.CloudModelAvailability.AVAILABLE,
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
            "Chat availability: " + when (model.availability) {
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
          model.pricing.notes?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        HorizontalDivider()
      }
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

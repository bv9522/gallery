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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.AssistChip
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.google.ai.edge.gallery.data.cloud.CloudEvidenceField
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudCapabilityDiscoveryEngine
import com.google.ai.edge.gallery.data.cloud.CloudGalleryInterface
import com.google.ai.edge.gallery.data.cloud.CloudInterfaceEligibility
import com.google.ai.edge.gallery.data.cloud.ModelModality
import com.google.ai.edge.gallery.data.cloud.CloudModelCatalogViewModel
import com.google.ai.edge.gallery.data.cloud.CloudModelPickerMode
import com.google.ai.edge.gallery.data.cloud.CloudEmbeddingModelProjection
import com.google.ai.edge.gallery.data.cloud.OpenRouterImageCatalogProjection
import com.google.ai.edge.gallery.data.cloud.isEmbeddingProvider
import com.google.ai.edge.gallery.data.cloud.isVideoMomentEligible
import com.google.ai.edge.gallery.data.cloud.CloudModelAvailability
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.CloudPickerChangeManifest
import com.google.ai.edge.gallery.data.cloud.CloudPickerManifestEntry
import com.google.ai.edge.gallery.data.cloud.CapabilitySupport
import com.google.ai.edge.gallery.data.cloud.CloudOperation
import com.google.ai.edge.gallery.data.cloud.CloudOperationProjection
import com.google.ai.edge.gallery.data.cloud.CloudOperationSupport
import com.google.ai.edge.gallery.data.cloud.CloudPricingEvidenceSource
import com.google.ai.edge.gallery.data.cloud.PricingClass
import com.google.ai.edge.gallery.data.cloud.cloudEvidenceObservationIsFresh
import com.google.ai.edge.gallery.data.cloud.cloudRegistryEvidenceFreshnessLabel
import com.google.ai.edge.gallery.data.cloud.pricingEvidenceObservedAtEpochMillis

internal data class CloudPickerExcludedModel(
  val model: CloudModel,
  val eligibility: CloudInterfaceEligibility,
)

/**
 * Shared provider-native Cloud Picker for interface models and independent embedding providers.
 * Cached catalogs are shown on subsequent launches/provider switches; network refresh is explicit
 * except on first key setup. Paid and Unknown entries require explicit first-use acknowledgement.
 */
@Composable
fun CloudModelPickerScreen(
  onBack: () -> Unit,
  onModelSelected: (CloudModel, Boolean) -> Unit,
  interfaceId: CloudGalleryInterface = CloudGalleryInterface.AI_CHAT,
  pickerMode: CloudModelPickerMode = CloudModelPickerMode.INTERFACE_MODEL,
  onEmbeddingModelSelected: ((com.google.ai.edge.gallery.data.cloud.CloudEmbeddingModelChoice, Boolean) -> Unit)? = null,
  modifier: Modifier = Modifier,
  viewModel: CloudModelCatalogViewModel = hiltViewModel(),
  pickerStateViewModel: CloudModelPickerUiStateViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsState()
  var provider by remember { mutableStateOf(CloudProvider.GEMINI_DEVELOPER) }
  var apiKey by remember(provider) { mutableStateOf("") }
  var showRebuildConfirmation by remember { mutableStateOf(false) }

  val snapshot = state.snapshots[provider]
  val imageCatalogForPicker = state.openRouterImageCatalog.takeIf {
    provider == CloudProvider.OPENROUTER &&
      interfaceId == CloudGalleryInterface.ASK_IMAGE &&
      provider in state.configuredProviders
  }
  val modelsForPicker = remember(
    snapshot?.models, imageCatalogForPicker, provider, interfaceId,
  ) {
    if (provider == CloudProvider.OPENROUTER && interfaceId == CloudGalleryInterface.ASK_IMAGE) {
      OpenRouterImageCatalogProjection.mergeModels(snapshot?.models.orEmpty(), imageCatalogForPicker)
    } else {
      snapshot?.models.orEmpty()
    }
  }
  val capabilityDiscovery = remember { CloudCapabilityDiscoveryEngine() }
  val modelEligibility = remember(modelsForPicker, interfaceId, capabilityDiscovery) {
    modelsForPicker.map { model ->
      model to capabilityDiscovery.discoverInterface(model, interfaceId)
    }
  }
  val compatibleModels = modelEligibility.filter { it.second.eligible }.map { it.first }
  val excludedImageModels = remember(modelEligibility, interfaceId) {
    if (interfaceId != CloudGalleryInterface.ASK_IMAGE) emptyList() else {
      modelEligibility.filter { (model, eligibility) ->
        !eligibility.eligible && (
          ModelModality.IMAGE in model.capabilities.inputModalities ||
            ModelModality.IMAGE in model.capabilities.outputModalities ||
            model.modelType.name in setOf("IMAGE", "EMBEDDING")
          )
      }.map { (model, eligibility) -> CloudPickerExcludedModel(model, eligibility) }
        .sortedBy { it.model.displayName.lowercase() }
    }
  }
  val embeddingChoices = remember(
    provider, snapshot?.models, state.openRouterEmbeddingCatalog,
  ) {
    when (provider) {
      CloudProvider.GEMINI_DEVELOPER ->
        CloudEmbeddingModelProjection.fromGeminiCatalog(snapshot)
      CloudProvider.OPENROUTER ->
        CloudEmbeddingModelProjection.fromOpenRouterCatalog(state.openRouterEmbeddingCatalog)
    }
  }
  val selectableEmbeddingModels = embeddingChoices
    .filter { choice ->
      if (pickerMode == CloudModelPickerMode.VIDEO_MOMENT_EMBEDDING_PROVIDER) {
        choice.isVideoMomentEligible()
      } else {
        choice.galleryAdapterReady && !choice.catalogIsStale
      }
    }
    .map { it.model }
  val configured = provider in state.configuredProviders
  val loading = provider in state.loadingProviders
  val activeCatalogLoading = when {
    pickerMode.isEmbeddingProvider && provider == CloudProvider.OPENROUTER ->
      state.loadingOpenRouterEmbeddingCatalog
    interfaceId == CloudGalleryInterface.ASK_IMAGE && provider == CloudProvider.OPENROUTER ->
      loading || state.loadingOpenRouterImageCatalog
    else -> loading
  }
  val imageCatalogStale = imageCatalogForPicker?.isStale == true
  val pickerCatalogStale = snapshot?.isStale == true || imageCatalogStale
  val pickerCatalogTimestamp = listOfNotNull(
    snapshot?.fetchedAtEpochMillis,
    imageCatalogForPicker?.retrievedAtEpochMillis,
  ).maxOrNull()

  Column(
    modifier = modifier.fillMaxSize().padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(
      if (pickerMode.isEmbeddingProvider) "Choose an embedding model" else "Choose a cloud model",
      style = MaterialTheme.typography.headlineSmall,
    )
    Text(
      if (pickerMode == CloudModelPickerMode.VIDEO_MOMENT_EMBEDDING_PROVIDER) {
        "Choose the Cloud embedding model used for Video Moment indexing and search. Local media is transmitted only after your explicit consent."
      } else if (pickerMode.isEmbeddingProvider) {
        "Choose a separate provider for Gallery-managed vector embeddings. This does not change the conversational model."
      } else {
        "Cloud models are separate from local Gemma downloads. Provider API usage and pricing depend on the selected model and account."
      },
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      CloudProvider.entries.forEach { item ->
        Button(onClick = { provider = item }, enabled = provider != item && !state.rebuildingRegistry) {
          Text(if (item == CloudProvider.GEMINI_DEVELOPER) "Gemini" else "OpenRouter")
        }
      }
    }
    if (
      !configured &&
        !(
          pickerMode == CloudModelPickerMode.VIDEO_MOMENT_EMBEDDING_PROVIDER &&
            provider == CloudProvider.OPENROUTER
        )
    ) {
      Text(
        if (pickerMode.isEmbeddingProvider) {
          "Add an API key to load this provider's live embedding catalog."
        } else {
          "Add an API key to load this provider's live model catalog."
        },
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
        enabled = apiKey.isNotBlank() && !state.rebuildingRegistry,
        onClick = {
          viewModel.saveApiKey(provider, apiKey.trim())
          apiKey = ""
          when {
            pickerMode.isEmbeddingProvider && provider == CloudProvider.OPENROUTER ->
              viewModel.refreshOpenRouterEmbeddingCatalog()
            interfaceId == CloudGalleryInterface.ASK_IMAGE && provider == CloudProvider.OPENROUTER -> {
              viewModel.refresh(provider)
              viewModel.refreshOpenRouterImageCatalog()
            }
            else -> viewModel.refresh(provider)
          }
          if (pickerMode == CloudModelPickerMode.INTERFACE_MODEL &&
            provider == CloudProvider.OPENROUTER
          ) viewModel.refreshOpenRouterUsage()
        },
      ) { Text(if (pickerMode.isEmbeddingProvider) "Save key and load embedding catalog" else "Save key and load catalog") }
    } else {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = {
            when {
              pickerMode.isEmbeddingProvider && provider == CloudProvider.OPENROUTER ->
                viewModel.refreshOpenRouterEmbeddingCatalog()
              interfaceId == CloudGalleryInterface.ASK_IMAGE && provider == CloudProvider.OPENROUTER -> {
                viewModel.refresh(provider)
                viewModel.refreshOpenRouterImageCatalog()
              }
              else -> viewModel.refresh(provider)
            }
          },
          enabled = !activeCatalogLoading && !state.rebuildingRegistry,
          modifier = Modifier.testTag("refresh_cloud_catalog"),
        ) {
          Text(
            if (pickerMode.isEmbeddingProvider &&
              provider == CloudProvider.OPENROUTER && state.loadingOpenRouterEmbeddingCatalog
            ) "Refreshing embeddings…"
            else if (activeCatalogLoading) "Refreshing…" else "Refresh"
          )
        }
        Button(
          onClick = { showRebuildConfirmation = true },
          enabled = !state.rebuildingRegistry && state.configuredProviders.isNotEmpty(),
          modifier = Modifier.testTag("rebuild_cloud_registry"),
        ) {
          Text(if (state.rebuildingRegistry) "Rebuilding…" else "Rebuild")
        }
        TextButton(
          onClick = { viewModel.clearApiKey(provider) },
          enabled = !state.rebuildingRegistry,
        ) { Text("Remove key") }
      }
    }
    if (state.rebuildingRegistry) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator()
        Text("Rebuilding the Registry and refreshing configured providers…")
      }
    }
    state.registryRebuildMessage?.let {
      Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
    state.registryRebuildError?.let {
      Text("Registry rebuild failed: $it", color = MaterialTheme.colorScheme.error)
    }
    state.errors[provider]?.let {
      Text("Catalog error: $it", color = MaterialTheme.colorScheme.error)
    }
    if (interfaceId == CloudGalleryInterface.ASK_IMAGE && provider == CloudProvider.OPENROUTER) {
      state.openRouterImageCatalogError?.let {
        Text("Images API catalog error: $it", color = MaterialTheme.colorScheme.error)
      }
    }
    state.manifestActionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    state.activeManifest?.let { manifest ->
      CloudPickerChangeSummary(
        manifest = manifest,
        onDismiss = { viewModel.dismissManifest(manifest.manifestId) },
        onAcknowledge = { viewModel.acknowledgeManifest(manifest.manifestId) },
        actionsEnabled = !state.savingManifestAction,
      )
    } ?: state.recentManifests.firstOrNull { !it.isAcknowledged }?.let { manifest ->
      TextButton(
        onClick = { viewModel.reopenRecentManifest() },
        modifier = Modifier.testTag("reopen_cloud_change_summary"),
      ) {
        Text("Show recent catalog changes (${manifest.addedCount + manifest.changedCount + manifest.disappearedCount + manifest.reappearedCount})")
      }
    }
    if (pickerMode.isEmbeddingProvider) {
      val embeddingCatalogStale = provider == CloudProvider.OPENROUTER &&
        state.openRouterEmbeddingCatalog?.isStale == true
      if (embeddingCatalogStale) {
        Text(
          "Showing the last successful embedding catalog. Refresh is required before selecting a model.",
          color = MaterialTheme.colorScheme.error,
        )
      }
      state.openRouterEmbeddingCatalogError?.takeIf {
        provider == CloudProvider.OPENROUTER
      }?.let { Text("Embedding catalog error: $it", color = MaterialTheme.colorScheme.error) }
      Text(
        "${embeddingChoices.size} exact embedding models • " +
          if (provider == CloudProvider.GEMINI_DEVELOPER) "Gemini model catalog" else "Dedicated OpenRouter embedding catalog",
      )
      if (
        pickerMode == CloudModelPickerMode.VIDEO_MOMENT_EMBEDDING_PROVIDER &&
          provider == CloudProvider.OPENROUTER
      ) {
        Text(
          "OpenRouter's current image embedding path accepts already-hosted HTTPS image URLs, " +
            "not Gallery's locally extracted frame bytes. Gallery will not upload frames to a " +
            "public hosting service, so OpenRouter is not currently eligible for Video Moment.",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodyMedium,
        )
      } else if (selectableEmbeddingModels.isNotEmpty() && configured) {
        CloudModelPickerModelList(
          models = selectableEmbeddingModels,
          onModelSelected = { selectedModel, costAcknowledged ->
            val choice = embeddingChoices.firstOrNull {
              it.model.provider == selectedModel.provider && it.model.id == selectedModel.id
            }
            if (choice != null && onEmbeddingModelSelected != null) {
              onEmbeddingModelSelected(choice, costAcknowledged)
            } else {
              onModelSelected(selectedModel, costAcknowledged)
            }
          },
          stateHolder = pickerStateViewModel.stateHolder,
        )
      } else if (embeddingChoices.any { !it.galleryAdapterReady }) {
        Text(
          "Embedding models are identified, but Gallery's embedding adapter remains unavailable until its revision-bound validation passes.",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodyMedium,
        )
      } else if (embeddingCatalogStale) {
        Text("Refresh the dedicated embedding catalog before selecting a model.")
      } else if (!configured) {
        Text("Configure this provider's API key to load its embedding models.")
      } else if (provider == CloudProvider.OPENROUTER &&
        state.loadingOpenRouterEmbeddingCatalog
      ) {
        CircularProgressIndicator()
      } else {
        Text(
          "No exact-model embedding entries currently meet Gallery's supported input and endpoint requirements.",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Text(
        "Embedding models are selected independently from the conversational model. Account access, input consent, and cost acknowledgement are checked separately before the first embedding request.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      if (snapshot != null || modelsForPicker.isNotEmpty()) {
        if (pickerCatalogStale) {
          val staleReason = listOfNotNull(
            snapshot?.refreshError,
            imageCatalogForPicker?.refreshError,
            state.openRouterImageCatalogError.takeIf {
              interfaceId == CloudGalleryInterface.ASK_IMAGE && provider == CloudProvider.OPENROUTER
            },
          ).firstOrNull().orEmpty()
          Text(
            if (staleReason.isBlank()) {
              "Showing cached catalog evidence. Refresh before relying on Ask Image capabilities."
            } else {
              "Showing cached catalog evidence. Refresh failed: $staleReason"
            },
            color = MaterialTheme.colorScheme.error,
          )
        }
        if (interfaceId == CloudGalleryInterface.ASK_IMAGE && provider == CloudProvider.OPENROUTER) {
          Text(
            "OpenRouter Ask Image uses its dedicated Images API catalog and per-provider endpoint records. Image pricing is per image, not token-based chat pricing.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        val refreshedAt = pickerCatalogTimestamp ?: 0L
        Text("${compatibleModels.size} compatible models • ${modelsForPicker.size} catalog models • refreshed ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(refreshedAt))}")
        if (compatibleModels.isNotEmpty()) {
          CloudModelPickerModelList(
            models = compatibleModels,
            onModelSelected = onModelSelected,
            stateHolder = pickerStateViewModel.stateHolder,
            interfaceId = interfaceId,
            excludedModels = excludedImageModels,
          )
        } else {
          Text(
            "No models in this provider catalog currently meet Gallery's verified ${interfaceId.name.lowercase().replace('_', ' ')} requirements.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
          )
          if (interfaceId == CloudGalleryInterface.ASK_IMAGE) {
            AskImageExcludedModelSection(excludedImageModels)
          }
        }
      } else if (activeCatalogLoading) {
        CircularProgressIndicator()
      } else if (configured) {
        Text("No catalog loaded yet. Refresh to try again.")
      } else {
        Unit
      }
    }
    if (pickerMode == CloudModelPickerMode.INTERFACE_MODEL &&
      provider == CloudProvider.OPENROUTER
    ) {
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
    TextButton(onClick = onBack, enabled = !state.rebuildingRegistry) { Text("Back") }
  }

  if (showRebuildConfirmation) {
    AlertDialog(
      onDismissRequest = { showRebuildConfirmation = false },
      title = { Text("Rebuild Cloud Model Registry?") },
      text = {
        Text(
          "This restores the validated bundled Registry baseline, then refreshes every configured " +
            "provider using its saved API key. API credentials and cached catalogs are preserved. " +
            "Historical Registry field history, resolver runs, compressed snapshots, discoveries, changes, " +
            "model-presence state, research tasks, observation versions, and change manifests are retained. " +
            "Current Registry records, review cases, and proposals " +
            "are reset to the bundled baseline.",
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showRebuildConfirmation = false
            viewModel.rebuildRegistry()
          },
          enabled = !state.rebuildingRegistry,
        ) { Text("Rebuild") }
      },
      dismissButton = {
        TextButton(onClick = { showRebuildConfirmation = false }) { Text("Cancel") }
      },
    )
  }
}

@Composable
internal fun CloudPickerChangeSummary(
  manifest: CloudPickerChangeManifest,
  onDismiss: () -> Unit,
  onAcknowledge: () -> Unit,
  actionsEnabled: Boolean = true,
) {
  var expanded by remember(manifest.manifestId) { mutableStateOf(false) }
  Card(modifier = Modifier.fillMaxWidth().testTag("cloud_change_summary")) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Text("Catalog changes", style = MaterialTheme.typography.titleMedium)
      Text(
        listOfNotNull(
          manifest.addedCount.takeIf { it > 0 }?.let { "$it added" },
          manifest.changedCount.takeIf { it > 0 }?.let { "$it changed" },
          manifest.disappearedCount.takeIf { it > 0 }?.let { "$it disappeared" },
          manifest.reappearedCount.takeIf { it > 0 }?.let { "$it returned" },
        ).joinToString(" • "),
        style = MaterialTheme.typography.bodyMedium,
      )
      TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.testTag("cloud_change_summary_toggle"),
      ) { Text(if (expanded) "Hide details ▾" else "Show details ▸") }
      if (expanded) {
        Column(
          modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          manifest.entries.forEach { entry -> ChangeManifestEntryDetails(entry) }
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(
          onClick = onDismiss,
          enabled = actionsEnabled,
          modifier = Modifier.testTag("dismiss_cloud_change_summary"),
        ) { Text("Dismiss") }
        TextButton(
          onClick = onAcknowledge,
          enabled = actionsEnabled,
          modifier = Modifier.testTag("acknowledge_cloud_change_summary"),
        ) { Text("Mark reviewed") }
      }
    }
  }
}

@Composable
private fun ChangeManifestEntryDetails(entry: CloudPickerManifestEntry) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(start = 8.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text("${entry.category.lowercase().replace('_', ' ')} • ${entry.provider.displayLabel()}", style = MaterialTheme.typography.labelLarge)
    Text(entry.exactModelId, style = MaterialTheme.typography.bodySmall)
    entry.fieldChanges.forEach { change ->
      val previous = change.previousValueJson?.takeIf(String::isNotBlank)
      val current = change.currentValueJson?.takeIf(String::isNotBlank)
      if (previous != null || current != null) {
        Text(
          "${change.fieldPath}: ${previous ?: "—"} → ${current ?: "—"}",
          style = MaterialTheme.typography.bodySmall,
        )
      }
      if (change.sourceUrl.isNotBlank()) {
        Text("Source: ${change.sourceUrl}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
      }
    }
    if (entry.unresolvedFields.isNotEmpty()) {
      Text("Unresolved: ${entry.unresolvedFields.sorted().joinToString()}", style = MaterialTheme.typography.labelSmall)
    }
    entry.sourceReferences.filter(String::isNotBlank).distinct().forEach { source ->
      Text("Evidence: $source", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
  }
}

/**
 * Stateless catalog-list boundary so model-selection and cost-acknowledgement behavior can be
 * exercised with deterministic catalog data, without Hilt, credentials, or provider requests.
 */
@Composable
internal fun CloudModelPickerModelList(
  models: List<CloudModel>,
  stateHolder: CloudModelPickerUiStateHolder = remember { CloudModelPickerUiStateHolder() },
  interfaceId: CloudGalleryInterface = CloudGalleryInterface.AI_CHAT,
  excludedModels: List<CloudPickerExcludedModel> = emptyList(),
  onModelSelected: (CloudModel, Boolean) -> Unit,
) {
  var pendingModel by remember { mutableStateOf<CloudModel?>(null) }
  var expandedMetadata by remember { mutableStateOf(emptySet<String>()) }
  val pickerState = stateHolder.state
  val currentModels = currentCloudPickerModels(models)
  val filterOptions = remember(currentModels) { cloudPickerFilterOptions(currentModels) }
  val visibleModels = remember(currentModels, pickerState.filterState) {
    filterAndSortCloudModels(currentModels, pickerState.filterState)
  }
  val filtersActive = pickerState.filterState.selected.isNotEmpty()

  LazyColumn(
    modifier = Modifier.testTag("cloud_picker_list"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item {
      TextButton(
        onClick = { stateHolder.update { it.copy(filterSectionExpanded = !it.filterSectionExpanded) } },
        modifier = Modifier.fillMaxWidth().testTag("filter_section_toggle"),
      ) {
        Text(
          "Filter & Search  ${if (pickerState.filterSectionExpanded) "▾" else "▸"}",
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }
    if (pickerState.filterSectionExpanded) {
      item {
        OutlinedTextField(
          value = pickerState.filterState.query,
          onValueChange = { stateHolder.update { state -> state.copy(filterState = state.filterState.copy(query = it)) } },
          label = { Text("Search name or model ID") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("cloud_picker_search"),
        )
      }
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Sort", style = MaterialTheme.typography.labelLarge)
          FilterChip(
            selected = pickerState.filterState.sortOrder == CloudPickerSortOrder.A_TO_Z,
            onClick = { stateHolder.update { state -> state.copy(filterState = state.filterState.copy(sortOrder = CloudPickerSortOrder.A_TO_Z)) } },
            label = { Text("A–Z") },
          )
          FilterChip(
            selected = pickerState.filterState.sortOrder == CloudPickerSortOrder.Z_TO_A,
            onClick = { stateHolder.update { state -> state.copy(filterState = state.filterState.copy(sortOrder = CloudPickerSortOrder.Z_TO_A)) } },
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
                stateHolder.update { state ->
                  val expanded = state.expandedCategories
                  state.copy(expandedCategories = if (category in expanded) expanded - category else expanded + category)
                }
              },
              modifier = Modifier.fillMaxWidth().height(40.dp).testTag("filter_category_${category.name}"),
            ) {
              Text(
                "${category.label()}  ${if (category in pickerState.expandedCategories) "▾" else "▸"}",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.fillMaxWidth(),
              )
            }
            if (category in pickerState.expandedCategories) {
              LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp)
                  .testTag("filter_options_${category.name}"),
              ) {
                items(options, key = { "${category.name}:${it.facet}:${it.value}" }) { option ->
                  val selected = option in pickerState.filterState.selected
                  FilterChip(
                    selected = selected,
                    onClick = {
                      stateHolder.update { state -> state.copy(filterState = toggleCloudPickerFilter(state.filterState, option)) }
                    },
                    label = { Text(option.label) },
                    modifier = Modifier.testTag(
                      "filter_option_${category.name}_${option.value.replace(':', '_').replace('|', '_')}"
                    ),
                  )
                }
              }
            }
          }
        }
      }
    }
    if (pickerState.filterState.selected.isNotEmpty() || pickerState.filterState.query.isNotBlank()) {
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          if (pickerState.filterState.selected.isNotEmpty()) {
            Text("Active:", style = MaterialTheme.typography.labelSmall)
            LazyRow(
              modifier = Modifier.weight(1f).testTag("active_filters"),
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              items(pickerState.filterState.selected.toList(), key = { "${it.category}:${it.facet}:${it.value}" }) { active ->
                FilterChip(
                  selected = true,
                  onClick = { stateHolder.update { state -> state.copy(filterState = state.filterState.copy(selected = state.filterState.selected - active)) } },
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
          TextButton(onClick = { stateHolder.update { it.copy(filterState = CloudPickerFilterState()) } }) { Text("Clear all") }
        }
      }
    }
    item {
      Text(
        if (filtersActive || pickerState.filterState.query.isNotBlank()) "${visibleModels.size} matching models"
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
        AssistChip(
          onClick = {
            expandedMetadata = if (detailsExpanded) expandedMetadata - metadataKey else expandedMetadata + metadataKey
          },
          label = { Text(if (detailsExpanded) "Details ▾" else "Details ▸") },
          modifier = Modifier.testTag("model_details_${model.id}"),
        )
        if (detailsExpanded) ModelMetadataDetails(model, interfaceId)
      }
      HorizontalDivider()
    }
    if (interfaceId == CloudGalleryInterface.ASK_IMAGE && excludedModels.isNotEmpty()) {
      item(key = "ask_image_excluded_models") {
        AskImageExcludedModelSection(excludedModels)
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


@Composable
private fun AskImageExcludedModelSection(models: List<CloudPickerExcludedModel>) {
  var expanded by remember(models) { mutableStateOf(false) }
  Card(
    modifier = Modifier.fillMaxWidth().testTag("ask_image_excluded_models"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Text(
        "Models not eligible for Ask Image (${models.size})",
        style = MaterialTheme.typography.titleSmall,
      )
      Text(
        "These catalog entries advertise or resemble image capabilities, but Gallery could not verify a complete supported Ask Image operation. Expand a model to see the exact operation and evidence gaps.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.testTag("ask_image_excluded_models_toggle"),
      ) {
        Text(if (expanded) "Hide eligibility details ▾" else "Show eligibility details ▸")
      }
      if (expanded) {
        Column(
          modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          models.take(50).forEach { excluded ->
            Column(
              modifier = Modifier.fillMaxWidth().testTag("ask_image_excluded_${excluded.model.id}"),
              verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
              Text(excluded.model.displayName, style = MaterialTheme.typography.labelLarge)
              Text(excluded.model.id, style = MaterialTheme.typography.bodySmall)
              excluded.eligibility.operationResults.forEach { operation ->
                Text(
                  "${operation.operation.displayLabel()}: ${if (operation.eligible) "Supported" else "Not established"}",
                  style = MaterialTheme.typography.bodySmall,
                )
                if (!operation.eligible) {
                  operation.reasons.take(3).forEach { reason ->
                    Text(
                      "• $reason",
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          }
          if (models.size > 50) {
            Text(
              "Showing the first 50 of ${models.size} excluded image-related models.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ModelMetadataDetails(
  model: CloudModel,
  interfaceId: CloudGalleryInterface,
) {
  val capabilities = model.capabilities
  val interfaceEligibility = remember(model, interfaceId) {
    CloudCapabilityDiscoveryEngine().discoverInterface(model, interfaceId)
  }
  val interfaceLabel = when (interfaceId) {
    CloudGalleryInterface.AI_CHAT -> "AI Chat"
    CloudGalleryInterface.AGENT_CHAT -> "Agent Chat"
    CloudGalleryInterface.ASK_IMAGE -> "Ask Image"
    CloudGalleryInterface.AUDIO_SCRIBE -> "Audio Scribe"
    CloudGalleryInterface.VIDEO_MOMENT -> "Video Moment"
  }
  val freshnessNowEpochMillis = remember(model.provider, model.id) { System.currentTimeMillis() }
  Column(
    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, end = 8.dp, bottom = 8.dp)
      .testTag("model_metadata_${model.id}"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    MetadataGroup("Provider & identity") {
      MetadataLine("Provider", model.provider.displayLabel())
      model.providerAttribution?.let { MetadataLine("Provider attribution", it) }
      MetadataLine("Exact model ID", model.id)
      model.description?.let { MetadataLine("Description", it) }
    }
    MetadataGroup("Family & type") {
      model.family?.let { MetadataLine("Family", it) }
      model.modelSeries?.let { MetadataLine("Model series", it) }
      MetadataLine("Model type", model.modelType.displayLabel())
      MetadataLine("Gallery chat compatibility", model.chatCompatibility.displayLabel())
      MetadataLine("Provider catalog availability", model.availability.displayLabel())
      model.availabilityObservedAtEpochMillis?.let { observedAt ->
        MetadataLine("Provider lifecycle observed", java.text.DateFormat.getDateTimeInstance().format(java.util.Date(observedAt)))
      }
      val lifecycleFresh = cloudEvidenceObservationIsFresh(
        model.availabilityObservedAtEpochMillis,
        freshnessNowEpochMillis,
        CloudEvidenceField.LIFECYCLE,
      )
      val lifecycleConflict = model.availabilityNotes
        ?.contains("Conflicting Registry lifecycle evidence", ignoreCase = true) == true
      MetadataLine("Lifecycle freshness", when {
        lifecycleConflict -> "CONFLICTING"
        !lifecycleFresh -> "STALE OR UNVERIFIED"
        model.availability == CloudModelAvailability.UNKNOWN -> "NOT ESTABLISHED"
        else -> "CURRENT"
      })
    }
    MetadataGroup("Capabilities") {
      capabilities.inputModalities.sortedBy { it.ordinal }.takeIf { it.isNotEmpty() }?.let { modalities ->
        MetadataLine("Input modalities", modalities.joinToString { it.displayLabel() })
      }
      capabilities.outputModalities.sortedBy { it.ordinal }.takeIf { it.isNotEmpty() }?.let { modalities ->
        MetadataLine("Output modalities", modalities.joinToString { it.displayLabel() })
      }
      MetadataLine("Streaming support", capabilities.streaming.label())
      MetadataLine("Function calling support", capabilities.functionCalling.label())
      MetadataLine("Structured output support", capabilities.structuredOutput.label())
      capabilities.thinkingLevels.sortedBy { it.name }.takeIf { it.isNotEmpty() }?.let { levels ->
        MetadataLine("Thinking levels", levels.joinToString { it.name.lowercase().replaceFirstChar(Char::uppercase) })
      }
      capabilities.contextWindowTokens?.let { MetadataLine("Context window", "$it tokens") }
      capabilities.maxOutputTokens?.let { MetadataLine("Maximum output", "$it tokens") }
      model.supportedGenerationMethods.sorted().takeIf { it.isNotEmpty() }?.let { methods ->
        MetadataLine("Supported generation methods", methods.joinToString())
      }
    }
    MetadataGroup("$interfaceLabel operation eligibility") {
      MetadataLine("Interface eligibility", if (interfaceEligibility.eligible) "Eligible" else "Not eligible")
      interfaceEligibility.operationResults.forEach { operation ->
        MetadataLine(
          operation.operation.displayLabel(),
          if (operation.eligible) "Supported by verified model, provider route, and tested Gallery adapter"
          else "Not established",
        )
        if (!operation.eligible) {
          operation.reasons.forEach { reason -> MetadataLine("Exclusion reason", reason) }
        }
      }
      interfaceEligibility.reasons.takeIf { it.isNotEmpty() && !interfaceEligibility.eligible }?.forEach { reason ->
        MetadataLine("Eligibility summary", reason)
      }
    }
    MetadataGroup("Gallery operation evidence") {
      val evidenceIdentityMatches = model.operationEvidenceModelIdentity == null ||
        model.operationEvidenceModelIdentity == "${model.provider}:${model.id}"
      val currentEvidence = if (evidenceIdentityMatches) {
        CloudOperationProjection.project(model).operationSupport
      } else {
        emptyMap()
      }
      CloudOperation.entries.forEach { operation ->
        val support = if (evidenceIdentityMatches) {
          currentEvidence[operation] ?: CloudOperationSupport()
        } else {
          CloudOperationSupport(evidenceNote = "Evidence belongs to a different exact model identity.")
        }
        MetadataLine(
          operation.displayLabel(),
          "Gallery ${if (support.gallerySupported) "supported" else "not established"} · " +
            "Provider ${support.providerAdvertises.label()} · Model ${support.modelEvidence.label()} · " +
            "Adapter ${support.galleryAdapter.label()} · Account ${support.accountAccess.label()}",
        )
        support.providerEvidenceSources.forEach { MetadataLine("Provider API source", it) }
        support.modelEvidenceSources.forEach { MetadataLine("Exact-model evidence", it) }
        support.galleryAdapterEvidence?.let { MetadataLine("Gallery adapter evidence", it) }
        support.accountAccessEvidenceSources.forEach { MetadataLine("Account-access evidence", it) }
        support.evidenceNote?.let { MetadataLine("Evidence note", it) }
      }
      if (!evidenceIdentityMatches) MetadataLine("Operation evidence", "Stale exact-model evidence; refresh the catalog.")
    }
    MetadataGroup("Pricing") {
      MetadataLine("Pricing classification", model.pricing.classification.displayLabel())
      MetadataLine("Pricing evidence source", when (model.pricingEvidenceSource) {
        CloudPricingEvidenceSource.PROVIDER_CATALOG -> "Provider catalog"
        CloudPricingEvidenceSource.REGISTRY -> "Registry exact-model evidence"
        CloudPricingEvidenceSource.NONE -> "Not established"
      })
      val pricingObservedAt = model.pricingEvidenceObservedAtEpochMillis()
      pricingObservedAt?.let { observedAt ->
        MetadataLine("Pricing evidence observed", java.text.DateFormat.getDateTimeInstance().format(java.util.Date(observedAt)))
      }
      val pricingFresh = cloudEvidenceObservationIsFresh(
        pricingObservedAt,
        freshnessNowEpochMillis,
        CloudEvidenceField.PRICING,
      )
      val pricingConflict = model.pricing.notes
        ?.contains("Conflicting pricing evidence", ignoreCase = true) == true
      MetadataLine("Pricing freshness", when {
        pricingConflict -> "CONFLICTING"
        model.pricing.classification == PricingClass.UNKNOWN && !pricingFresh -> "STALE OR UNVERIFIED"
        model.pricing.classification == PricingClass.UNKNOWN -> "NOT ESTABLISHED"
        pricingFresh -> "CURRENT"
        else -> "STALE OR UNVERIFIED"
      })
      model.pricing.inputUsdPerMillionTokens?.let { MetadataLine("Input price", "${formatUsd(it)} per 1M tokens") }
      model.pricing.outputUsdPerMillionTokens?.let { MetadataLine("Output price", "${formatUsd(it)} per 1M tokens") }
      model.pricing.requiresFundedAccount?.let { required ->
        MetadataLine("Funded account requirement", if (required) "Required" else "Not required")
      }
      model.pricing.notes?.let { MetadataLine("Pricing note", it) }
      model.pricing.sourceUrl?.let { MetadataLine("Pricing source", it) }
    }
    MetadataGroup("Availability & sources") {
      model.availabilityNotes?.let { MetadataLine("Availability note", it) }
      model.availabilitySourceUrl?.let { MetadataLine("Availability source", it) }
      model.capabilitySourceUrl?.let { MetadataLine("Capability documentation", it) }
    }
    model.registryMetadata?.let { registry ->
      MetadataGroup("Registry evidence (separate from access/runtime)") {
        MetadataLine("Stable Registry record", registry.stableRecordId)
        MetadataLine("Registry confidence / review", "${registry.confidence} / ${registry.reviewStatus}")
        MetadataLine("Registry observation", java.text.DateFormat.getDateTimeInstance().format(java.util.Date(registry.observedAtEpochMillis)))
        MetadataLine("Provider catalog listing", registry.catalogListingState)
        MetadataLine("Provider API capabilities", registry.providerApiCapabilitiesJson)
        MetadataLine("Gallery adapter support", registry.galleryAdapterSupport)
        MetadataLine("Account access", registry.accountAccess)
        MetadataLine("Unresolved Registry fields", registry.unresolvedFields.sorted().joinToString().ifEmpty { "None recorded" })
        registry.fieldEvidence.toSortedMap().forEach { (field, evidence) ->
          val freshness = cloudRegistryEvidenceFreshnessLabel(
            field,
            evidence,
            registry.observedAtEpochMillis,
            freshnessNowEpochMillis,
          )
          val observation = evidence.observedAtEpochMillis?.let { observedAt ->
            " · observed ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(observedAt))}"
          }.orEmpty()
          MetadataLine("$field evidence", "$freshness$observation · ${evidence.status} (${evidence.confidence}): ${evidence.note}")
          evidence.sources.filter(String::isNotBlank).forEach { source -> MetadataLine("$field source", source) }
        }
        registry.fieldEvidence["__registry_sources"]?.sources?.forEach { source ->
          MetadataLine("Registry source reference", source)
        }
      }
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

private fun CloudOperation.displayLabel() = name.lowercase().split('_')
  .joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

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
  CapabilitySupport.UNKNOWN -> "unknown"
}

private fun formatUsd(value: Double): String =
  "$" + java.text.DecimalFormat("0.######").format(value)

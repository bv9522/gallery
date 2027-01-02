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

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.google.ai.edge.gallery.data.cloud.CloudChatCompatibility
import com.google.ai.edge.gallery.data.cloud.CloudEffectiveTier
import com.google.ai.edge.gallery.data.cloud.resolveCloudEffectiveTier
import com.google.ai.edge.gallery.data.cloud.CloudAccountVerificationStatus
import com.google.ai.edge.gallery.data.cloud.CloudCreditPurchaseHistory
import com.google.ai.edge.gallery.data.cloud.CloudPaidTierAccess
import com.google.ai.edge.gallery.data.cloud.CloudPaidUsageReadiness
import com.google.ai.edge.gallery.data.cloud.CloudEvidenceField
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelCatalogViewModel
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
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope

/**
 * Provider-native cloud model picker shown before chat launch. Cached catalogs are shown on
 * subsequent launches/provider switches; network refresh is explicit except on first key setup.
 * Verified Free routes select directly; Paid or unresolved routes require explicit tier/cost acknowledgement.
 */
@Composable
fun CloudModelPickerScreen(
  onBack: () -> Unit,
  onModelSelected: (CloudModel, Boolean) -> Unit,
  modifier: Modifier = Modifier,
  /** The caller supplies interface-eligible models; the Picker UI remains interface-agnostic. */
  modelEligibility: (CloudModel) -> Boolean = { true },
  viewModel: CloudModelCatalogViewModel = hiltViewModel(),
  pickerStateViewModel: CloudModelPickerUiStateViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsState()
  val context = LocalContext.current
  val googleAuthorizationClient = remember(context) { Identity.getAuthorizationClient(context) }
  val googleCloudReadOnlyScopes = remember { REQUIRED_GOOGLE_CLOUD_READ_ONLY_SCOPES.map { scope -> Scope(scope) } }
  var googleAuthorizationInProgress by remember { mutableStateOf(false) }
  val googleCloudAuthorizationLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.StartIntentSenderForResult(),
  ) { result ->
    googleAuthorizationInProgress = false
    if (result.resultCode == Activity.RESULT_OK && result.data != null) {
      try {
        val authorization = googleAuthorizationClient.getAuthorizationResultFromIntent(result.data!!)
        if (hasRequiredGoogleCloudReadOnlyScopes(authorization.grantedScopes)) {
          val accessToken = authorization.accessToken
          if (!accessToken.isNullOrBlank()) viewModel.verifyGeminiCloudProject(accessToken)
          else viewModel.reportGoogleCloudAuthorizationError("Google authorization returned no access token.")
        } else {
          viewModel.reportGoogleCloudAuthorizationError("Google Cloud read-only access was not granted.")
        }
      } catch (error: ApiException) {
        viewModel.reportGoogleCloudAuthorizationError("Google Cloud authorization failed (code ${error.statusCode}).")
      } catch (_: Exception) {
        viewModel.reportGoogleCloudAuthorizationError("Google Cloud authorization result could not be processed.")
      }
    }
  }
  val provider = pickerStateViewModel.stateHolder.state.provider
  var apiKey by remember(provider) { mutableStateOf("") }
  var showRebuildConfirmation by remember { mutableStateOf(false) }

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
        Button(
          onClick = {
            pickerStateViewModel.stateHolder.update { current -> current.copy(provider = item) }
          },
          enabled = provider != item && !state.rebuildingRegistry,
        ) {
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
        enabled = apiKey.isNotBlank() && !state.rebuildingRegistry,
        onClick = {
          viewModel.saveApiKey(provider, apiKey.trim())
          apiKey = ""
          viewModel.refresh(provider)
          viewModel.refreshAccountEntitlement(provider)
        },
      ) { Text("Save key and load catalog") }
    } else {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = { viewModel.refresh(provider); viewModel.refreshAccountEntitlement(provider) },
          enabled = !loading && !state.rebuildingRegistry,
          modifier = Modifier.testTag("refresh_cloud_catalog"),
        ) {
          Text(if (loading) "Refreshing…" else "Refresh")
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
    if (provider == CloudProvider.GEMINI_DEVELOPER && configured) {
      Text(
        "Removing the Gemini API key clears Gallery's local project evidence. It does not revoke Google OAuth consent; manage that separately in your Google Account.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Button(
        onClick = {
          googleAuthorizationInProgress = true
          val request = AuthorizationRequest.builder()
            .setRequestedScopes(googleCloudReadOnlyScopes)
            .build()
          googleAuthorizationClient.authorize(request)
            .addOnSuccessListener { authorization ->
              if (authorization.hasResolution()) {
                val pendingIntent = authorization.pendingIntent
                if (pendingIntent != null) {
                  googleCloudAuthorizationLauncher.launch(
                    IntentSenderRequest.Builder(pendingIntent.intentSender).build(),
                  )
                } else {
                  googleAuthorizationInProgress = false
                  viewModel.reportGoogleCloudAuthorizationError("Google did not provide a consent resolution.")
                }
              } else if (hasRequiredGoogleCloudReadOnlyScopes(authorization.grantedScopes)) {
                googleAuthorizationInProgress = false
                val accessToken = authorization.accessToken
                if (!accessToken.isNullOrBlank()) viewModel.verifyGeminiCloudProject(accessToken)
                else viewModel.reportGoogleCloudAuthorizationError("Google authorization returned no access token.")
              } else {
                googleAuthorizationInProgress = false
                viewModel.reportGoogleCloudAuthorizationError("Google Cloud read-only access was not granted.")
              }
            }
            .addOnFailureListener { error ->
              googleAuthorizationInProgress = false
              viewModel.reportGoogleCloudAuthorizationError(
                "Google Cloud authorization is unavailable: ${error.message ?: "request failed"}"
              )
            }
        },
        enabled = !googleAuthorizationInProgress && CloudProvider.GEMINI_DEVELOPER !in state.loadingAccountEntitlements && !state.rebuildingRegistry,
        modifier = Modifier.testTag("verify_gemini_cloud_billing"),
      ) { Text(if (googleAuthorizationInProgress) "Waiting for Google…" else "Verify Google Cloud billing") }
      Text(
        "Optional, read-only Google authorization. Gallery checks the project that owns this API key; it never enables billing or spends money.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (provider in state.loadingAccountEntitlements) {
      Text("Checking provider account evidence…", style = MaterialTheme.typography.bodySmall)
    }
    state.accountEntitlements[provider]?.let { evidence ->
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text("Account entitlement", style = MaterialTheme.typography.titleSmall)
          Text("API-key verification: ${evidence.verificationStatus.displayLabel()}")
          Text("Paid model access: ${evidence.paidTierAccess.displayLabel()}")
          Text("Paid usage readiness: ${evidence.paidUsageReadiness.displayLabel()}")
          if (evidence.accountLabel != null) Text("Project / account: ${evidence.accountLabel}")
          if (evidence.projectBillingEnabled != null) {
            Text("Google Cloud billing: ${if (evidence.projectBillingEnabled) "Enabled" else "Disabled"}")
          }
          if (evidence.generativeLanguageApiEnabled != null) {
            Text("Generative Language API: ${if (evidence.generativeLanguageApiEnabled) "Enabled" else "Disabled"}")
          }
          if (evidence.apiKeyAllowedForGenerativeLanguage != null) {
            Text("API key restriction: ${if (evidence.apiKeyAllowedForGenerativeLanguage) "Allows Gemini" else "Blocks Gemini"}")
          }
          if (evidence.creditPurchaseHistory != CloudCreditPurchaseHistory.UNKNOWN) {
            Text("Credit purchase history: ${evidence.creditPurchaseHistory.name.lowercase().replace('_', ' ')}")
          }
          if (evidence.keySpendRemainingUsd != null) {
            Text("Remaining API-key spend limit: ${formatUsd(evidence.keySpendRemainingUsd)}")
          }
          if (evidence.effectiveBudgetRemainingUsd != null) {
            Text("Remaining effective budget: ${formatUsd(evidence.effectiveBudgetRemainingUsd)}")
          }
          Text(evidence.explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Text(
            if (evidence.isFreshAt(System.currentTimeMillis())) "Checked ${java.text.DateFormat.getTimeInstance().format(java.util.Date(evidence.checkedAtEpochMillis))} (fresh)"
            else "Account evidence is stale; it cannot authorize Paid usage.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
    state.accountEntitlementErrors[provider]?.let {
      Text("Account verification unavailable: $it", color = MaterialTheme.colorScheme.error)
    }
    if (configured) {
      Row(
        modifier = Modifier.fillMaxWidth().testTag("paid_usage_consent_$provider"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Checkbox(
          checked = provider in state.paidUsageEnabledProviders,
          onCheckedChange = { enabled -> viewModel.setPaidUsageEnabled(provider, enabled) },
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text("Allow paid usage for this provider", style = MaterialTheme.typography.bodyMedium)
          Text(
            "Off by default. This permits paid model routes only after account access is verified; model-level cost acknowledgement is still required. Separate paid add-ons and provider fallbacks remain disabled.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (provider == CloudProvider.OPENROUTER) {
            Text(
              "Gallery disables known add-ons per request. OpenRouter account-level \"Prevent overrides\" settings can still force them; Gallery cannot inspect that setting.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
    state.errors[provider]?.let {
      Text("Catalog error: $it", color = MaterialTheme.colorScheme.error)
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
    snapshot?.let {
      if (it.isStale) {
        Text(
          "Showing the last successful catalog. Refresh failed: ${it.refreshError.orEmpty()}",
          color = MaterialTheme.colorScheme.error,
        )
      }
      val eligibleModels = remember(
        it.models,
        state.accountEntitlements[provider],
        state.paidUsageEnabledProviders,
        state.credentialFingerprints[provider],
        modelEligibility,
      ) {
        it.models.map { model ->
          model.copy(
            selectedAccountEntitlement = state.accountEntitlements[provider],
            paidUsageEnabled = provider in state.paidUsageEnabledProviders,
            selectedCredentialFingerprint = state.credentialFingerprints[provider],
          )
        }.filter(modelEligibility)
      }
      Text("${eligibleModels.size} eligible models • refreshed ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.fetchedAtEpochMillis))}")
      if (eligibleModels.isEmpty()) {
        Text(
          "No models in this provider catalog have verified support for this interface yet.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      CloudModelPickerModelList(
        models = eligibleModels,
        onModelSelected = { selectedModel, acknowledged ->
          viewModel.selectModelForChat(selectedModel)
          onModelSelected(selectedModel, acknowledged)
        },
        stateHolder = pickerStateViewModel.stateHolder,
      )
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
            Text("Remaining API-key spend limit: ${formatUsd(it)}", style = MaterialTheme.typography.bodySmall)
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

private fun CloudAccountVerificationStatus.displayLabel(): String = when (this) {
  CloudAccountVerificationStatus.VERIFIED -> "Verified"
  CloudAccountVerificationStatus.REJECTED -> "Rejected"
  CloudAccountVerificationStatus.UNKNOWN -> "Unknown"
}

private fun CloudPaidTierAccess.displayLabel(): String = when (this) {
  CloudPaidTierAccess.ENABLED -> "Enabled"
  CloudPaidTierAccess.DISABLED -> "Disabled"
  CloudPaidTierAccess.UNKNOWN -> "Unknown"
}

private fun CloudPaidUsageReadiness.displayLabel(): String = when (this) {
  CloudPaidUsageReadiness.READY -> "Ready"
  CloudPaidUsageReadiness.BLOCKED -> "Blocked"
  CloudPaidUsageReadiness.UNKNOWN -> "Unknown"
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
      val tierDecision = resolveCloudEffectiveTier(
        model = model,
        entitlement = model.selectedAccountEntitlement,
        exactModelAccountAccess = CapabilitySupport.UNKNOWN,
        paidUsageEnabled = model.paidUsageEnabled,
        requireExactModelAccountAccess = false,
      )
      Column(
        modifier = Modifier.fillMaxWidth().testTag("cloud_model_${model.id}").clickable(
          enabled = model.availability != com.google.ai.edge.gallery.data.cloud.CloudModelAvailability.UNAVAILABLE,
        ) {
          val tierLockedModel = model.copy(selectedEffectiveTier = tierDecision.tier)
          if (tierDecision.tier == CloudEffectiveTier.FREE && tierDecision.mayDispatch) {
            onModelSelected(tierLockedModel, false)
          } else {
            pendingModel = tierLockedModel
          }
        }.padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Text(model.displayName, style = MaterialTheme.typography.titleMedium)
        Text(
          when (tierDecision.tier) {
            CloudEffectiveTier.FREE -> "Effective tier: Free"
            CloudEffectiveTier.PAID -> "Effective tier: Paid • first-use cost acknowledgement required"
            CloudEffectiveTier.UNKNOWN -> "Effective tier: Not currently authorized"
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
    val tier = resolveCloudEffectiveTier(
      model = model,
      entitlement = model.selectedAccountEntitlement,
      exactModelAccountAccess = CapabilitySupport.UNKNOWN,
      paidUsageEnabled = model.paidUsageEnabled,
      requireExactModelAccountAccess = false,
    )
    AlertDialog(
      onDismissRequest = { pendingModel = null },
      title = {
        Text(if (tier.tier == CloudEffectiveTier.PAID) "Paid model" else "Tier not currently authorized")
      },
      text = {
        Text(
          when (tier.tier) {
            CloudEffectiveTier.PAID ->
              "Paid access is verified and paid usage is enabled. This route may incur charges. Continue only if you accept those costs."
            CloudEffectiveTier.FREE ->
              "Gallery will use the documented free route. It will not silently upgrade this request to a paid route."
            CloudEffectiveTier.UNKNOWN ->
              "${tier.explanation} Selecting this model does not authorize paid usage; dispatch remains blocked until the required evidence and consent are available."
          }
        )
      },
      confirmButton = {
        Button(
          onClick = {
            pendingModel = null
            onModelSelected(model, true)
          },
          enabled = tier.mayDispatch,
        ) { Text("I understand — continue") }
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

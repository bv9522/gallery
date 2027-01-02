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

package com.google.ai.edge.gallery.data.cloud

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CloudCatalogUiState(
  val snapshots: Map<CloudProvider, CloudCatalogSnapshot> = emptyMap(),
  val loadingProviders: Set<CloudProvider> = emptySet(),
  val configuredProviders: Set<CloudProvider> = emptySet(),
  val errors: Map<CloudProvider, String> = emptyMap(),
  val openRouterUsage: OpenRouterUsageSnapshot? = null,
  val loadingOpenRouterUsage: Boolean = false,
  val openRouterUsageError: String? = null,
  val accountEntitlements: Map<CloudProvider, CloudAccountEntitlementSnapshot> = emptyMap(),
  val loadingAccountEntitlements: Set<CloudProvider> = emptySet(),
  val accountEntitlementErrors: Map<CloudProvider, String> = emptyMap(),
  val paidUsageEnabledProviders: Set<CloudProvider> = emptySet(),
  val credentialFingerprints: Map<CloudProvider, String> = emptyMap(),
  /** Exact enriched model selected in the Picker; survives the navigation route's ID-only args. */
  val selectedChatModel: CloudModel? = null,
  val recentManifests: List<CloudPickerChangeManifest> = emptyList(),
  val activeManifest: CloudPickerChangeManifest? = null,
  val savingManifestAction: Boolean = false,
  val manifestActionError: String? = null,
  val rebuildingRegistry: Boolean = false,
  val registryRebuildMessage: String? = null,
  val registryRebuildError: String? = null,
)

/**
 * A key-only Gemini authentication refresh cannot replace a still-current project billing
 * observation. Preserve the stronger OAuth-derived evidence until it expires or the key changes.
 */
internal fun shouldPreserveFreshGeminiProjectBillingEvidence(
  evidence: CloudAccountEntitlementSnapshot?,
  nowEpochMillis: Long,
): Boolean =
  evidence?.provider == CloudProvider.GEMINI_DEVELOPER &&
    evidence.projectBillingEnabled != null &&
    evidence.isFreshAt(nowEpochMillis)

@HiltViewModel
class CloudModelCatalogViewModel @Inject constructor(
  private val catalogRepository: CloudModelCatalogRepository,
  private val credentialStore: CloudCredentialStore,
  private val openRouterUsageRepository: OpenRouterUsageRepository,
  private val accountEntitlementRepository: CloudAccountEntitlementRepository,
  private val googleCloudGeminiBillingRepository: GoogleCloudGeminiBillingRepository,
  private val registry: CloudModelRegistryRepository,
) : ViewModel() {
  private val _uiState = MutableStateFlow(
    CloudCatalogUiState(
      configuredProviders = CloudProvider.entries.filterTo(mutableSetOf()) {
        credentialStore.getApiKey(it) != null
      },
      paidUsageEnabledProviders = CloudProvider.entries.filterTo(mutableSetOf()) {
        credentialStore.getApiKey(it) != null && credentialStore.isPaidUsageEnabled(it)
      },
      credentialFingerprints = CloudProvider.entries.mapNotNull { provider ->
        credentialStore.getApiKey(provider)?.let { provider to cloudCredentialFingerprint(it) }
      }.toMap()
    )
  )
  val uiState: StateFlow<CloudCatalogUiState> = _uiState.asStateFlow()
  private val refreshJobs = mutableMapOf<CloudProvider, Job>()
  private val credentialVersions = mutableMapOf<CloudProvider, Long>()
  private var explicitlyReopenedManifestId: String? = null
  private var openRouterUsageJob: Job? = null

  private fun advanceCredentialVersion(provider: CloudProvider) {
    credentialVersions[provider] = (credentialVersions[provider] ?: 0L) + 1L
  }

  init {
    viewModelScope.launch { refreshRegistryManifests() }
    // Restore cached catalogs immediately; startup and provider switching do not fetch the network.
    _uiState.value.configuredProviders.forEach { provider ->
      viewModelScope.launch {
        val cached = catalogRepository.readCached(provider) ?: return@launch
        _uiState.update { state ->
          if (provider in state.snapshots) state else state.copy(snapshots = state.snapshots + (provider to cached))
        }
        refreshRegistryManifests()
      }
    }
  }

  fun saveApiKey(provider: CloudProvider, apiKey: String) {
    advanceCredentialVersion(provider)
    refreshJobs.remove(provider)?.cancel()
    if (provider == CloudProvider.OPENROUTER) openRouterUsageJob?.cancel()
    credentialStore.setApiKey(provider, apiKey)
    // A replacement credential may belong to a different account/project. Never carry the
    // previous account's paid-spending consent to the new credential.
    credentialStore.setPaidUsageEnabled(provider, false)
    _uiState.update { state ->
      state.copy(
        paidUsageEnabledProviders = state.paidUsageEnabledProviders - provider,
        credentialFingerprints = state.credentialFingerprints +
          (provider to cloudCredentialFingerprint(apiKey.trim())),
        configuredProviders = state.configuredProviders + provider,
        loadingProviders = state.loadingProviders - provider,
        errors = state.errors - provider,
        loadingOpenRouterUsage = if (provider == CloudProvider.OPENROUTER) false else state.loadingOpenRouterUsage,
        accountEntitlements = state.accountEntitlements - provider,
        loadingAccountEntitlements = state.loadingAccountEntitlements - provider,
        accountEntitlementErrors = state.accountEntitlementErrors - provider,
      )
    }
  }

  fun clearApiKey(provider: CloudProvider) {
    advanceCredentialVersion(provider)
    refreshJobs.remove(provider)?.cancel()
    if (provider == CloudProvider.OPENROUTER) openRouterUsageJob?.cancel()
    credentialStore.clearApiKey(provider)
    viewModelScope.launch { catalogRepository.clearCached(provider) }
    _uiState.update { state ->
      state.copy(
        paidUsageEnabledProviders = state.paidUsageEnabledProviders - provider,
        credentialFingerprints = state.credentialFingerprints - provider,
        configuredProviders = state.configuredProviders - provider,
        loadingProviders = state.loadingProviders - provider,
        snapshots = state.snapshots - provider,
        errors = state.errors - provider,
        openRouterUsage = if (provider == CloudProvider.OPENROUTER) null else state.openRouterUsage,
        openRouterUsageError = if (provider == CloudProvider.OPENROUTER) null else state.openRouterUsageError,
        loadingOpenRouterUsage = if (provider == CloudProvider.OPENROUTER) false else state.loadingOpenRouterUsage,
        accountEntitlements = state.accountEntitlements - provider,
        loadingAccountEntitlements = state.loadingAccountEntitlements - provider,
        accountEntitlementErrors = state.accountEntitlementErrors - provider,
      )
    }
  }

  /** Retains the exact tier/entitlement-bound model while navigation carries only provider + ID. */
  fun selectModelForChat(model: CloudModel) {
    if (model.provider !in _uiState.value.configuredProviders) return
    _uiState.update { it.copy(selectedChatModel = model) }
  }

  /** Persists explicit provider-scoped paid-usage consent. It never changes entitlement evidence. */
  fun setPaidUsageEnabled(provider: CloudProvider, enabled: Boolean) {
    if (provider !in _uiState.value.configuredProviders) return
    credentialStore.setPaidUsageEnabled(provider, enabled)
    _uiState.update { state ->
      state.copy(
        paidUsageEnabledProviders = if (enabled) {
          state.paidUsageEnabledProviders + provider
        } else {
          state.paidUsageEnabledProviders - provider
        },
      )
    }
  }

  fun refresh(provider: CloudProvider) {
    refreshProviderAndGetJob(provider)
  }

  private fun refreshProviderAndGetJob(provider: CloudProvider): Job? {
    refreshJobs[provider]?.takeIf { it.isActive }?.let { return it }
    val requestedCredentialVersion = credentialVersions[provider] ?: 0L
    val requestedApiKey = credentialStore.getApiKey(provider)
    val job = viewModelScope.launch {
      _uiState.update { it.copy(loadingProviders = it.loadingProviders + provider, errors = it.errors - provider) }
      try {
        val snapshot = catalogRepository.refresh(provider)
        // A key change cancels this job. Keep this guard as a second line of defense against
        // a late response updating the screen after credentials have been replaced.
        if (!isCloudCatalogRefreshCurrent(
            requestedCredentialVersion,
            credentialVersions[provider] ?: 0L,
            requestedApiKey,
            credentialStore.getApiKey(provider),
          )
        ) return@launch
        val manifest = snapshot.changeManifestId?.let { id ->
          runCatching { registry.recentPickerManifests().firstOrNull { it.manifestId == id } }.getOrNull()
        }
        _uiState.update { state ->
          val recent = if (manifest != null) {
            (listOf(manifest) + state.recentManifests.filterNot { it.manifestId == manifest.manifestId }).take(10)
          } else state.recentManifests
          state.copy(
            snapshots = state.snapshots + (provider to snapshot),
            configuredProviders = state.configuredProviders + provider,
            errors = state.errors - provider,
            activeManifest = selectPickerManifestAfterRefresh(
              manifests = recent,
              refreshedManifest = manifest,
              activeManifestId = state.activeManifest?.manifestId,
              eligibleManifestIds = snapshot.changeManifestId?.let(::setOf).orEmpty(),
              explicitlyReopenedManifestId = explicitlyReopenedManifestId,
            ),
            recentManifests = recent,
          )
        }
        refreshRegistryManifests()
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        if (isCloudCatalogRefreshCurrent(
            requestedCredentialVersion,
            credentialVersions[provider] ?: 0L,
            requestedApiKey,
            credentialStore.getApiKey(provider),
          )
        ) {
          _uiState.update { state ->
            val previous = state.snapshots[provider]
            state.copy(
              snapshots = if (previous == null) state.snapshots else state.snapshots + (
                provider to previous.copy(isStale = true, refreshError = error.message)
              ),
              errors = state.errors + (provider to (error.message ?: "Catalog refresh failed.")),
            )
          }
        }
      } finally {
        if (isCloudCatalogRefreshCurrent(
            requestedCredentialVersion,
            credentialVersions[provider] ?: 0L,
            requestedApiKey,
            credentialStore.getApiKey(provider),
          )
        ) {
          _uiState.update { it.copy(loadingProviders = it.loadingProviders - provider) }
        }
      }
    }
    refreshJobs[provider] = job
    job.invokeOnCompletion {
      if (refreshJobs[provider] === job) refreshJobs.remove(provider)
    }
    return job
  }


  /** Refreshes provider account evidence; it never makes inference calls or grants spending consent. */
  fun refreshAccountEntitlement(provider: CloudProvider) {
    if (provider == CloudProvider.OPENROUTER) {
      refreshOpenRouterUsage()
      return
    }
    // A key-only Gemini check cannot refresh OAuth-derived project billing evidence. Preserve
    // a still-fresh project snapshot rather than replacing its Paid/Disabled result with Unknown.
    val existingGeminiEvidence = _uiState.value.accountEntitlements[provider]
    if (shouldPreserveFreshGeminiProjectBillingEvidence(existingGeminiEvidence, System.currentTimeMillis())) return
    if (provider in _uiState.value.loadingAccountEntitlements) return
    val requestedCredentialVersion = credentialVersions[provider] ?: 0L
    val requestedApiKey = credentialStore.getApiKey(provider)
    viewModelScope.launch {
      _uiState.update { it.copy(loadingAccountEntitlements = it.loadingAccountEntitlements + provider,
        accountEntitlementErrors = it.accountEntitlementErrors - provider) }
      try {
        val evidence = accountEntitlementRepository.refreshGemini()
        if (isCloudCatalogRefreshCurrent(requestedCredentialVersion, credentialVersions[provider] ?: 0L,
            requestedApiKey, credentialStore.getApiKey(provider))) {
          _uiState.update { it.copy(accountEntitlements = it.accountEntitlements + (provider to evidence)) }
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        if (isCloudCatalogRefreshCurrent(requestedCredentialVersion, credentialVersions[provider] ?: 0L,
            requestedApiKey, credentialStore.getApiKey(provider))) {
          _uiState.update { it.copy(accountEntitlementErrors = it.accountEntitlementErrors +
            (provider to (error.message ?: "Account verification failed."))) }
        }
      } finally {
        if (isCloudCatalogRefreshCurrent(requestedCredentialVersion, credentialVersions[provider] ?: 0L,
            requestedApiKey, credentialStore.getApiKey(provider))) {
          _uiState.update { it.copy(loadingAccountEntitlements = it.loadingAccountEntitlements - provider) }
        }
      }
    }
  }

  /** Uses the user's explicitly granted, read-only Google Cloud scope to verify the key-owning project. */
  fun verifyGeminiCloudProject(oauthAccessToken: String) {
    val provider = CloudProvider.GEMINI_DEVELOPER
    val apiKey = credentialStore.getApiKey(provider)
    if (apiKey.isNullOrBlank()) {
      _uiState.update { it.copy(accountEntitlementErrors = it.accountEntitlementErrors +
        (provider to "Add a Gemini API key before verifying its Google Cloud project.")) }
      return
    }
    if (provider in _uiState.value.loadingAccountEntitlements) return
    val requestedCredentialVersion = credentialVersions[provider] ?: 0L
    viewModelScope.launch {
      _uiState.update { it.copy(loadingAccountEntitlements = it.loadingAccountEntitlements + provider,
        accountEntitlementErrors = it.accountEntitlementErrors - provider) }
      try {
        val evidence = googleCloudGeminiBillingRepository.verifyProject(apiKey, oauthAccessToken)
        if (isCloudCatalogRefreshCurrent(requestedCredentialVersion, credentialVersions[provider] ?: 0L,
            apiKey, credentialStore.getApiKey(provider))) {
          _uiState.update { it.copy(accountEntitlements = it.accountEntitlements + (provider to evidence)) }
          if (evidence.verificationStatus == CloudAccountVerificationStatus.UNKNOWN) {
            _uiState.update { it.copy(accountEntitlementErrors = it.accountEntitlementErrors +
              (provider to evidence.explanation)) }
          }
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        if (isCloudCatalogRefreshCurrent(requestedCredentialVersion, credentialVersions[provider] ?: 0L,
            apiKey, credentialStore.getApiKey(provider))) {
          _uiState.update { it.copy(accountEntitlementErrors = it.accountEntitlementErrors +
            (provider to (error.message ?: "Google Cloud project verification failed."))) }
        }
      } finally {
        if (isCloudCatalogRefreshCurrent(requestedCredentialVersion, credentialVersions[provider] ?: 0L,
            apiKey, credentialStore.getApiKey(provider))) {
          _uiState.update { it.copy(loadingAccountEntitlements = it.loadingAccountEntitlements - provider) }
        }
      }
    }
  }

  fun reportGoogleCloudAuthorizationError(message: String) {
    _uiState.update { it.copy(accountEntitlementErrors = it.accountEntitlementErrors +
      (CloudProvider.GEMINI_DEVELOPER to message.take(300))) }
  }

  fun refreshOpenRouterUsage() {
    if (openRouterUsageJob?.isActive == true) return
    val requestedCredentialVersion = credentialVersions[CloudProvider.OPENROUTER] ?: 0L
    val requestedApiKey = credentialStore.getApiKey(CloudProvider.OPENROUTER)
    val job = viewModelScope.launch {
      _uiState.update { it.copy(loadingOpenRouterUsage = true, openRouterUsageError = null,
        loadingAccountEntitlements = it.loadingAccountEntitlements + CloudProvider.OPENROUTER,
        accountEntitlementErrors = it.accountEntitlementErrors - CloudProvider.OPENROUTER) }
      try {
        val usage = openRouterUsageRepository.refresh()
        if (isCloudCatalogRefreshCurrent(
            requestedCredentialVersion,
            credentialVersions[CloudProvider.OPENROUTER] ?: 0L,
            requestedApiKey,
            credentialStore.getApiKey(CloudProvider.OPENROUTER),
          )
        ) {
          _uiState.update { state -> state.copy(openRouterUsage = usage, openRouterUsageError = null,
            accountEntitlements = usage.accountEntitlement?.let { state.accountEntitlements + (CloudProvider.OPENROUTER to it) } ?: state.accountEntitlements,
            accountEntitlementErrors = state.accountEntitlementErrors - CloudProvider.OPENROUTER) }
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        if (isCloudCatalogRefreshCurrent(
            requestedCredentialVersion,
            credentialVersions[CloudProvider.OPENROUTER] ?: 0L,
            requestedApiKey,
            credentialStore.getApiKey(CloudProvider.OPENROUTER),
          )
        ) {
          _uiState.update { state -> state.copy(openRouterUsageError = error.message ?: "Usage refresh failed.",
            accountEntitlementErrors = state.accountEntitlementErrors + (CloudProvider.OPENROUTER to (error.message ?: "Account verification failed."))) }
        }
      } finally {
        if (isCloudCatalogRefreshCurrent(
            requestedCredentialVersion,
            credentialVersions[CloudProvider.OPENROUTER] ?: 0L,
            requestedApiKey,
            credentialStore.getApiKey(CloudProvider.OPENROUTER),
          )
        ) {
          _uiState.update { it.copy(loadingOpenRouterUsage = false,
            loadingAccountEntitlements = it.loadingAccountEntitlements - CloudProvider.OPENROUTER) }
        }
      }
    }
    openRouterUsageJob = job
    job.invokeOnCompletion {
      if (openRouterUsageJob === job) openRouterUsageJob = null
    }
  }

  /**
   * Rebuild the canonical Registry baseline, then fetch each currently configured provider.
   * Existing credentials and provider caches are untouched by the baseline reset. Resolver
   * history is preserved by the repository; refreshed catalogs append/deduplicate new evidence.
   */
  fun rebuildRegistry() {
    if (_uiState.value.rebuildingRegistry) return
    val providers = _uiState.value.configuredProviders.sortedBy { it.ordinal }
    if (providers.isEmpty()) return
    val jobsToCancel = refreshJobs.values.toList()
    jobsToCancel.forEach { it.cancel() }
    refreshJobs.clear()
    _uiState.update {
      it.copy(
        rebuildingRegistry = true,
        registryRebuildMessage = null,
        registryRebuildError = null,
        loadingProviders = it.loadingProviders - providers.toSet(),
      )
    }
    viewModelScope.launch {
      try {
        jobsToCancel.joinAll()
        val rebuildResult = withContext(Dispatchers.IO) { registry.rebuildFromBundledBaseline() }
        // Re-project each cached provider snapshot against the rebuilt canonical baseline before
        // attempting network refresh, so a failed fetch cannot leave old Registry metadata visible.
        providers.forEach { provider ->
          val cached = withContext(Dispatchers.IO) { catalogRepository.readCached(provider) }
          if (cached != null) {
            _uiState.update { state ->
              state.copy(snapshots = state.snapshots + (provider to cached))
            }
          }
          // Credentials may have been removed by an external lifecycle event while rebuilding.
          if (credentialStore.getApiKey(provider) != null) {
            refreshProviderAndGetJob(provider)?.join()
          }
        }
        refreshRegistryManifests()
        _uiState.update {
          it.copy(
            registryRebuildMessage =
              "Registry rebuilt with ${rebuildResult.rebuiltRecords} bundled records. Preserved " +
                "${rebuildResult.preservedHistoryEvents} field-history events, " +
                "${rebuildResult.preservedResolverSnapshots} catalog snapshots, and " +
                "${rebuildResult.preservedResolverManifests} change manifests. Refresh was attempted " +
                "for ${providers.size} configured provider(s); any catalog errors are shown below.",
          )
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        _uiState.update {
          it.copy(registryRebuildError = error.message ?: "Could not rebuild the Cloud Model Registry.")
        }
      } finally {
        _uiState.update { it.copy(rebuildingRegistry = false) }
      }
    }
  }

  fun dismissManifest(manifestId: String) = persistManifestAction(manifestId, acknowledge = false)

  fun acknowledgeManifest(manifestId: String) = persistManifestAction(manifestId, acknowledge = true)

  private fun persistManifestAction(manifestId: String, acknowledge: Boolean) {
    if (_uiState.value.savingManifestAction) return
    _uiState.update { it.copy(savingManifestAction = true, manifestActionError = null) }
    viewModelScope.launch {
      try {
        val committed = if (acknowledge) registry.acknowledgePickerManifest(manifestId)
          else registry.dismissPickerManifest(manifestId)
        if (explicitlyReopenedManifestId == manifestId) explicitlyReopenedManifestId = null
        _uiState.update { state ->
          val recent = state.recentManifests.map { if (it.manifestId == manifestId) committed else it }
          state.copy(
            recentManifests = recent,
            activeManifest = selectPickerManifestForLifecycle(
              recent,
              activeManifestId = state.activeManifest?.manifestId?.takeUnless { it == manifestId },
              eligibleManifestIds = state.snapshots.values.mapNotNull { it.changeManifestId }
                .filter { it != manifestId }.toSet(),
              explicitlyReopenedManifestId = explicitlyReopenedManifestId,
            ),
          )
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        val action = if (acknowledge) "acknowledgement" else "dismissal"
        _uiState.update { it.copy(manifestActionError = "Could not save the change summary $action. Try again.") }
      } finally {
        _uiState.update { it.copy(savingManifestAction = false) }
      }
    }
  }

  fun reopenRecentManifest() {
    _uiState.update { state ->
      val reopened = selectRecentPickerManifestForReopen(state.recentManifests)
      explicitlyReopenedManifestId = reopened?.manifestId
      state.copy(activeManifest = reopened)
    }
  }

  private suspend fun refreshRegistryManifests() {
    val manifests = runCatching { registry.recentPickerManifests() }.getOrNull() ?: return
    _uiState.update { state ->
      val activeId = state.activeManifest?.manifestId
      val lastInPicker = state.snapshots.values.mapNotNull { it.changeManifestId }.toSet()
      val active = selectPickerManifestForLifecycle(
        manifests, activeId, lastInPicker, explicitlyReopenedManifestId,
      )
      state.copy(recentManifests = manifests, activeManifest = active)
    }
  }
}


internal fun isCloudCatalogRefreshCurrent(
  requestedCredentialVersion: Long,
  currentCredentialVersion: Long,
  requestedApiKey: String?,
  currentApiKey: String?,
): Boolean =
  requestedCredentialVersion == currentCredentialVersion && requestedApiKey == currentApiKey

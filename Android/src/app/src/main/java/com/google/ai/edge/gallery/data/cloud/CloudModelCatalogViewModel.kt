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
  val openRouterEmbeddingCatalog: OpenRouterEmbeddingCatalogSnapshot? = null,
  val loadingOpenRouterEmbeddingCatalog: Boolean = false,
  val openRouterEmbeddingCatalogError: String? = null,
  val openRouterImageCatalog: OpenRouterImageCatalogSnapshot? = null,
  val loadingOpenRouterImageCatalog: Boolean = false,
  val openRouterImageCatalogError: String? = null,
  val recentManifests: List<CloudPickerChangeManifest> = emptyList(),
  val activeManifest: CloudPickerChangeManifest? = null,
  val savingManifestAction: Boolean = false,
  val manifestActionError: String? = null,
  val rebuildingRegistry: Boolean = false,
  val registryRebuildMessage: String? = null,
  val registryRebuildError: String? = null,
)

@HiltViewModel
class CloudModelCatalogViewModel @Inject constructor(
  private val catalogRepository: CloudModelCatalogRepository,
  private val embeddingCatalogRepository: OpenRouterEmbeddingCatalogRepository,
  private val imageCatalogRepository: OpenRouterImageCatalogRepository,
  private val credentialStore: CloudCredentialStore,
  private val openRouterUsageRepository: OpenRouterUsageRepository,
  private val registry: CloudModelRegistryRepository,
) : ViewModel() {
  private val _uiState = MutableStateFlow(
    CloudCatalogUiState(
      configuredProviders = CloudProvider.entries.filterTo(mutableSetOf()) {
        credentialStore.getApiKey(it) != null
      }
    )
  )
  val uiState: StateFlow<CloudCatalogUiState> = _uiState.asStateFlow()
  private val refreshJobs = mutableMapOf<CloudProvider, Job>()
  private val credentialVersions = mutableMapOf<CloudProvider, Long>()
  private var explicitlyReopenedManifestId: String? = null
  private var openRouterUsageJob: Job? = null
  private var openRouterEmbeddingCatalogJob: Job? = null
  private var openRouterImageCatalogJob: Job? = null

  private fun advanceCredentialVersion(provider: CloudProvider) {
    credentialVersions[provider] = (credentialVersions[provider] ?: 0L) + 1L
  }

  init {
    viewModelScope.launch { refreshRegistryManifests() }
    // Restore cached catalogs immediately; startup and provider switching do not fetch the network.
    if (CloudProvider.OPENROUTER in _uiState.value.configuredProviders) {
      viewModelScope.launch {
        embeddingCatalogRepository.readCached()?.let { cached ->
          _uiState.update { it.copy(openRouterEmbeddingCatalog = cached) }
        }
      }
      viewModelScope.launch {
        imageCatalogRepository.readCached()?.let { cached ->
          _uiState.update { it.copy(openRouterImageCatalog = cached) }
        }
      }
    }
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
    if (provider == CloudProvider.OPENROUTER) {
      openRouterUsageJob?.cancel()
      openRouterEmbeddingCatalogJob?.cancel()
      openRouterImageCatalogJob?.cancel()
    }
    credentialStore.setApiKey(provider, apiKey)
    _uiState.update { state ->
      state.copy(
        configuredProviders = state.configuredProviders + provider,
        loadingProviders = state.loadingProviders - provider,
        errors = state.errors - provider,
        loadingOpenRouterUsage = if (provider == CloudProvider.OPENROUTER) false else state.loadingOpenRouterUsage,
        loadingOpenRouterEmbeddingCatalog = if (provider == CloudProvider.OPENROUTER) false else state.loadingOpenRouterEmbeddingCatalog,
        openRouterEmbeddingCatalogError = if (provider == CloudProvider.OPENROUTER) null else state.openRouterEmbeddingCatalogError,
        openRouterImageCatalog = if (provider == CloudProvider.OPENROUTER) state.openRouterImageCatalog?.copy(isStale = true) else state.openRouterImageCatalog,
        loadingOpenRouterImageCatalog = if (provider == CloudProvider.OPENROUTER) false else state.loadingOpenRouterImageCatalog,
        openRouterImageCatalogError = if (provider == CloudProvider.OPENROUTER) null else state.openRouterImageCatalogError,
      )
    }
  }

  fun clearApiKey(provider: CloudProvider) {
    advanceCredentialVersion(provider)
    refreshJobs.remove(provider)?.cancel()
    if (provider == CloudProvider.OPENROUTER) {
      openRouterUsageJob?.cancel()
      openRouterEmbeddingCatalogJob?.cancel()
      openRouterImageCatalogJob?.cancel()
    }
    credentialStore.clearApiKey(provider)
    if (provider == CloudProvider.OPENROUTER) {
      viewModelScope.launch { embeddingCatalogRepository.clearCached() }
      viewModelScope.launch { imageCatalogRepository.clearCached() }
    }
    viewModelScope.launch { catalogRepository.clearCached(provider) }
    _uiState.update { state ->
      state.copy(
        configuredProviders = state.configuredProviders - provider,
        loadingProviders = state.loadingProviders - provider,
        snapshots = state.snapshots - provider,
        errors = state.errors - provider,
        openRouterUsage = if (provider == CloudProvider.OPENROUTER) null else state.openRouterUsage,
        openRouterUsageError = if (provider == CloudProvider.OPENROUTER) null else state.openRouterUsageError,
        loadingOpenRouterUsage = if (provider == CloudProvider.OPENROUTER) false else state.loadingOpenRouterUsage,
        openRouterEmbeddingCatalog = if (provider == CloudProvider.OPENROUTER) null else state.openRouterEmbeddingCatalog,
        loadingOpenRouterEmbeddingCatalog = if (provider == CloudProvider.OPENROUTER) false else state.loadingOpenRouterEmbeddingCatalog,
        openRouterEmbeddingCatalogError = if (provider == CloudProvider.OPENROUTER) null else state.openRouterEmbeddingCatalogError,
        openRouterImageCatalog = if (provider == CloudProvider.OPENROUTER) null else state.openRouterImageCatalog,
        loadingOpenRouterImageCatalog = if (provider == CloudProvider.OPENROUTER) false else state.loadingOpenRouterImageCatalog,
        openRouterImageCatalogError = if (provider == CloudProvider.OPENROUTER) null else state.openRouterImageCatalogError,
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


  /** Refreshes the dedicated embedding catalog without touching the OpenRouter chat snapshot. */
  fun refreshOpenRouterEmbeddingCatalog() {
    if (openRouterEmbeddingCatalogJob?.isActive == true) return
    val requestedCredentialVersion = credentialVersions[CloudProvider.OPENROUTER] ?: 0L
    val requestedApiKey = credentialStore.getApiKey(CloudProvider.OPENROUTER)
    val job = viewModelScope.launch {
      _uiState.update { it.copy(loadingOpenRouterEmbeddingCatalog = true, openRouterEmbeddingCatalogError = null) }
      try {
        val snapshot = embeddingCatalogRepository.refresh()
        if (isCloudCatalogRefreshCurrent(
            requestedCredentialVersion,
            credentialVersions[CloudProvider.OPENROUTER] ?: 0L,
            requestedApiKey,
            credentialStore.getApiKey(CloudProvider.OPENROUTER),
          )
        ) {
          _uiState.update {
            it.copy(
              openRouterEmbeddingCatalog = snapshot,
              openRouterEmbeddingCatalogError = null,
              configuredProviders = it.configuredProviders + CloudProvider.OPENROUTER,
            )
          }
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
          _uiState.update { state ->
            state.copy(
              openRouterEmbeddingCatalog = state.openRouterEmbeddingCatalog?.copy(
                isStale = true,
                refreshError = error.message ?: "Embedding catalog refresh failed.",
              ),
              openRouterEmbeddingCatalogError = error.message ?: "Embedding catalog refresh failed.",
            )
          }
        }
      } finally {
        if (isCloudCatalogRefreshCurrent(
            requestedCredentialVersion,
            credentialVersions[CloudProvider.OPENROUTER] ?: 0L,
            requestedApiKey,
            credentialStore.getApiKey(CloudProvider.OPENROUTER),
          )
        ) {
          _uiState.update { it.copy(loadingOpenRouterEmbeddingCatalog = false) }
        }
      }
    }
    openRouterEmbeddingCatalogJob = job
    job.invokeOnCompletion {
      if (openRouterEmbeddingCatalogJob === job) openRouterEmbeddingCatalogJob = null
    }
  }

  /** Refreshes the dedicated Images API model and provider-endpoint catalog. */
  fun refreshOpenRouterImageCatalog() {
    if (openRouterImageCatalogJob?.isActive == true) return
    val requestedCredentialVersion = credentialVersions[CloudProvider.OPENROUTER] ?: 0L
    val requestedApiKey = credentialStore.getApiKey(CloudProvider.OPENROUTER)
    val job = viewModelScope.launch {
      _uiState.update {
        it.copy(loadingOpenRouterImageCatalog = true, openRouterImageCatalogError = null)
      }
      try {
        val snapshot = imageCatalogRepository.refresh()
        if (isCloudCatalogRefreshCurrent(
            requestedCredentialVersion,
            credentialVersions[CloudProvider.OPENROUTER] ?: 0L,
            requestedApiKey,
            credentialStore.getApiKey(CloudProvider.OPENROUTER),
          )
        ) {
          _uiState.update {
            it.copy(
              openRouterImageCatalog = snapshot,
              openRouterImageCatalogError = null,
              configuredProviders = it.configuredProviders + CloudProvider.OPENROUTER,
            )
          }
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
          _uiState.update { state ->
            state.copy(
              openRouterImageCatalog = state.openRouterImageCatalog?.copy(
                isStale = true,
                refreshError = error.message ?: "Images API catalog refresh failed.",
              ),
              openRouterImageCatalogError = error.message ?: "Images API catalog refresh failed.",
            )
          }
        }
      } finally {
        if (isCloudCatalogRefreshCurrent(
            requestedCredentialVersion,
            credentialVersions[CloudProvider.OPENROUTER] ?: 0L,
            requestedApiKey,
            credentialStore.getApiKey(CloudProvider.OPENROUTER),
          )
        ) {
          _uiState.update { it.copy(loadingOpenRouterImageCatalog = false) }
        }
      }
    }
    openRouterImageCatalogJob = job
    job.invokeOnCompletion {
      if (openRouterImageCatalogJob === job) openRouterImageCatalogJob = null
    }
  }

  fun refreshOpenRouterUsage() {
    if (openRouterUsageJob?.isActive == true) return
    val requestedCredentialVersion = credentialVersions[CloudProvider.OPENROUTER] ?: 0L
    val requestedApiKey = credentialStore.getApiKey(CloudProvider.OPENROUTER)
    val job = viewModelScope.launch {
      _uiState.update { it.copy(loadingOpenRouterUsage = true, openRouterUsageError = null) }
      try {
        val usage = openRouterUsageRepository.refresh()
        if (isCloudCatalogRefreshCurrent(
            requestedCredentialVersion,
            credentialVersions[CloudProvider.OPENROUTER] ?: 0L,
            requestedApiKey,
            credentialStore.getApiKey(CloudProvider.OPENROUTER),
          )
        ) {
          _uiState.update { it.copy(openRouterUsage = usage, openRouterUsageError = null) }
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
          _uiState.update { it.copy(openRouterUsageError = error.message ?: "Usage refresh failed.") }
        }
      } finally {
        if (isCloudCatalogRefreshCurrent(
            requestedCredentialVersion,
            credentialVersions[CloudProvider.OPENROUTER] ?: 0L,
            requestedApiKey,
            credentialStore.getApiKey(CloudProvider.OPENROUTER),
          )
        ) {
          _uiState.update { it.copy(loadingOpenRouterUsage = false) }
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

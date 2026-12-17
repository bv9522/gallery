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
import kotlinx.coroutines.launch

data class CloudCatalogUiState(
  val snapshots: Map<CloudProvider, CloudCatalogSnapshot> = emptyMap(),
  val loadingProviders: Set<CloudProvider> = emptySet(),
  val configuredProviders: Set<CloudProvider> = emptySet(),
  val errors: Map<CloudProvider, String> = emptyMap(),
  val openRouterUsage: OpenRouterUsageSnapshot? = null,
  val loadingOpenRouterUsage: Boolean = false,
  val openRouterUsageError: String? = null,
  val recentManifests: List<CloudPickerChangeManifest> = emptyList(),
  val activeManifest: CloudPickerChangeManifest? = null,
)

@HiltViewModel
class CloudModelCatalogViewModel @Inject constructor(
  private val catalogRepository: CloudModelCatalogRepository,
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

  private fun advanceCredentialVersion(provider: CloudProvider) {
    credentialVersions[provider] = (credentialVersions[provider] ?: 0L) + 1L
  }

  init {
    viewModelScope.launch { refreshRegistryManifests() }
    // Restore last-known catalogs immediately as stale data while fresh provider data is pending.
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
    _uiState.update { state ->
      state.copy(
        configuredProviders = state.configuredProviders + provider,
        loadingProviders = state.loadingProviders - provider,
        errors = state.errors - provider,
        loadingOpenRouterUsage = if (provider == CloudProvider.OPENROUTER) false else state.loadingOpenRouterUsage,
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
        configuredProviders = state.configuredProviders - provider,
        loadingProviders = state.loadingProviders - provider,
        snapshots = state.snapshots - provider,
        errors = state.errors - provider,
        openRouterUsage = if (provider == CloudProvider.OPENROUTER) null else state.openRouterUsage,
        openRouterUsageError = if (provider == CloudProvider.OPENROUTER) null else state.openRouterUsageError,
        loadingOpenRouterUsage = if (provider == CloudProvider.OPENROUTER) false else state.loadingOpenRouterUsage,
      )
    }
  }

  fun refresh(provider: CloudProvider) {
    if (refreshJobs[provider]?.isActive == true) return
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
          val recent = if (manifest != null && state.recentManifests.none { it.manifestId == manifest.manifestId }) {
            (listOf(manifest) + state.recentManifests).take(10)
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

  fun refreshAll() {
    CloudProvider.entries.forEach(::refresh)
    refreshOpenRouterUsage()
  }

  fun dismissManifest(manifestId: String) {
    viewModelScope.launch {
      if (explicitlyReopenedManifestId == manifestId) explicitlyReopenedManifestId = null
      runCatching { registry.dismissPickerManifest(manifestId) }
      val persisted = runCatching { registry.recentPickerManifests().firstOrNull { it.manifestId == manifestId } }.getOrNull()
      _uiState.update { state ->
        val dismissed = state.recentManifests.map {
          if (it.manifestId == manifestId) {
            if (persisted != null) persisted else it.copy(dismissedAtEpochMillis = System.currentTimeMillis())
          } else it
        }
        state.copy(
          recentManifests = dismissed,
          activeManifest = selectPickerManifestForLifecycle(
            dismissed,
            activeManifestId = null,
            eligibleManifestIds = state.snapshots.values.mapNotNull { it.changeManifestId }
              .filter { it != manifestId }.toSet(),
          ),
        )
      }
      refreshRegistryManifests()
    }
  }

  fun acknowledgeManifest(manifestId: String) {
    viewModelScope.launch {
      if (explicitlyReopenedManifestId == manifestId) explicitlyReopenedManifestId = null
      runCatching { registry.acknowledgePickerManifest(manifestId) }
      val persisted = runCatching { registry.recentPickerManifests().firstOrNull { it.manifestId == manifestId } }.getOrNull()
      _uiState.update { state ->
        val acknowledged = state.recentManifests.map {
          if (it.manifestId == manifestId) {
            if (persisted != null) persisted else it.copy(acknowledgedAtEpochMillis = System.currentTimeMillis())
          } else it
        }
        state.copy(
          recentManifests = acknowledged,
          activeManifest = selectPickerManifestForLifecycle(
            acknowledged,
            activeManifestId = null,
            eligibleManifestIds = state.snapshots.values.mapNotNull { it.changeManifestId }
              .filter { it != manifestId }.toSet(),
          ),
        )
      }
      refreshRegistryManifests()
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

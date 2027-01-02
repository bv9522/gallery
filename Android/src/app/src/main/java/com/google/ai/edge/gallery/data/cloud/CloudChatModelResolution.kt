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

/** Route state for a cloud chat launched from a provider catalog selection. */
sealed interface CloudChatModelResolution {
  data class Ready(val model: CloudModel) : CloudChatModelResolution

  data object Loading : CloudChatModelResolution

  data class Failed(val message: String) : CloudChatModelResolution
}

/**
 * Resolves a route's provider-qualified model from the catalog state retained by the picker.
 * A catalog error is reported only when no last-known model is available.
 */
fun resolveCloudChatModel(
  state: CloudCatalogUiState,
  provider: CloudProvider?,
  modelId: String,
): CloudChatModelResolution {
  if (provider == null || modelId.isBlank()) {
    return CloudChatModelResolution.Failed("The requested cloud chat could not be opened.")
  }

  // The Picker stores the enriched model before navigation. The route arguments intentionally
  // contain only provider and exact ID, so prefer this retained object to avoid dropping its
  // effective tier, credential fingerprint, paid-consent snapshot, and account evidence.
  val selected = state.selectedChatModel
    ?.takeIf { it.provider == provider && it.id == modelId }
  if (selected != null) return CloudChatModelResolution.Ready(selected)

  val model = state.snapshots[provider]?.models?.firstOrNull { it.id == modelId }
  if (model != null) return CloudChatModelResolution.Ready(model)

  val error = state.errors[provider]
  return if (error != null) {
    CloudChatModelResolution.Failed("Cloud model details could not be loaded: $error")
  } else {
    CloudChatModelResolution.Loading
  }
}

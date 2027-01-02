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

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** Picker presentation state retained by the picker navigation back-stack entry. */
internal data class CloudModelPickerUiState(
  val provider: CloudProvider = CloudProvider.GEMINI_DEVELOPER,
  val filterState: CloudPickerFilterState = defaultCloudPickerFilterState(),
  val filterSectionExpanded: Boolean = false,
  val expandedCategories: Set<CloudPickerFilterCategory> = emptySet(),
)

@Stable
internal class CloudModelPickerUiStateHolder(
  initialState: CloudModelPickerUiState = CloudModelPickerUiState(),
) {
  var state by mutableStateOf(initialState)
    private set

  fun update(transform: (CloudModelPickerUiState) -> CloudModelPickerUiState) {
    state = transform(state)
  }
}

/**
 * Hilt scopes this ViewModel to the Cloud picker NavBackStackEntry. It therefore survives while a
 * chat destination is above the picker and is cleared when the picker destination is removed.
 */
@HiltViewModel
class CloudModelPickerUiStateViewModel @Inject constructor() : ViewModel() {
  internal val stateHolder = CloudModelPickerUiStateHolder()
}

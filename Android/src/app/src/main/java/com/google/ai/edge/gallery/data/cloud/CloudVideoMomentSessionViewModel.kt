/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */

package com.google.ai.edge.gallery.data.cloud

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CloudVideoMomentSessionUiState(
  val isCreating: Boolean = false,
  val activeModelIdentity: String? = null,
  val error: String? = null,
)

/**
 * Owns the currently selected Cloud Video Moment session independently from the local Gemma model.
 *
 * A newly created session is held as pending until the screen has switched the shared index. This
 * ordering lets the ViewModel cancel work against the previous index before that index is closed.
 */
@HiltViewModel
class CloudVideoMomentSessionViewModel @Inject constructor(
  private val sessionFactory: CloudVideoMomentIndexSessionFactory,
) : ViewModel() {
  private val _uiState = MutableStateFlow(CloudVideoMomentSessionUiState())
  val uiState = _uiState.asStateFlow()

  private var creationJob: Job? = null
  private var activeSession: CloudVideoMomentIndexSession? = null
  private var pendingSession: CloudVideoMomentIndexSession? = null

  fun createSession(
    choice: CloudEmbeddingModelChoice,
    paidOrUnknownCostAcknowledged: Boolean,
    onReady: (CloudVideoMomentIndexSession) -> Unit,
  ) {
    creationJob?.cancel()
    pendingSession?.close()
    pendingSession = null
    _uiState.update { it.copy(isCreating = true, error = null) }
    creationJob = viewModelScope.launch {
      try {
        when (
          val result = sessionFactory.create(
            choice = choice,
            authorization = CloudVideoMomentAuthorization(
              mediaTransmissionConsented = true,
              paidOrUnknownCostAcknowledged = paidOrUnknownCostAcknowledged,
            ),
          )
        ) {
          is CloudVideoMomentIndexSessionResult.Ready -> {
            pendingSession = result.session
            _uiState.update { it.copy(isCreating = false, error = null) }
            onReady(result.session)
          }
          is CloudVideoMomentIndexSessionResult.Rejected -> {
            _uiState.update { it.copy(isCreating = false, error = result.explanation) }
          }
        }
      } catch (cancelled: CancellationException) {
        _uiState.update { it.copy(isCreating = false) }
        throw cancelled
      } catch (failure: Exception) {
        pendingSession?.close()
        pendingSession = null
        _uiState.update {
          it.copy(
            isCreating = false,
            error = failure.message ?: "Could not create the Cloud Video Moment session.",
          )
        }
      }
    }
  }

  /** Commits a pending session after the shared Video Moment ViewModel has switched indexes. */
  fun activate(session: CloudVideoMomentIndexSession) {
    if (pendingSession !== session) return
    val previous = activeSession
    activeSession = session
    pendingSession = null
    _uiState.update { it.copy(activeModelIdentity = session.modelIdentity, error = null) }
    if (previous !== session) previous?.close()
  }

  /** Closes a candidate session if the shared index could not be switched to it. */
  fun discardPending(session: CloudVideoMomentIndexSession, explanation: String) {
    if (pendingSession === session) {
      pendingSession = null
      session.close()
    }
    _uiState.update { it.copy(error = explanation) }
  }

  /** Releases Cloud resources after the shared Video Moment ViewModel has switched to Local. */
  fun release() {
    creationJob?.cancel()
    creationJob = null
    val pending = pendingSession
    val active = activeSession
    pendingSession = null
    activeSession = null
    _uiState.value = CloudVideoMomentSessionUiState()
    pending?.close()
    if (active !== pending) active?.close()
  }

  override fun onCleared() {
    creationJob?.cancel()
    val pending = pendingSession
    val active = activeSession
    pendingSession = null
    activeSession = null
    pending?.close()
    if (active !== pending) active?.close()
    super.onCleared()
  }
}

/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */

package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality
import com.google.ai.edge.gallery.services.semanticretrieval.VideoMomentIndex
import com.google.ai.edge.gallery.services.semanticretrieval.VideoMomentIndexCreator
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/**
 * Explicit authorization for a Video Moment session that sends locally held media to a Cloud
 * embedding provider. There are deliberately no default values: callers must obtain fresh user
 * consent and, when applicable, a separate cost acknowledgement for each new session.
 */
data class CloudVideoMomentAuthorization(
  val mediaTransmissionConsented: Boolean,
  val paidOrUnknownCostAcknowledged: Boolean,
)

/** A Cloud embedding index and the exact model identity that owns its isolated vector space. */
class CloudVideoMomentIndexSession internal constructor(
  val modelIdentity: String,
  val index: VideoMomentIndex,
) : AutoCloseable {
  override fun close() = index.close()
}

sealed interface CloudVideoMomentIndexSessionResult {
  data class Ready(val session: CloudVideoMomentIndexSession) :
    CloudVideoMomentIndexSessionResult

  data class Rejected(val explanation: String) : CloudVideoMomentIndexSessionResult
}

/**
 * Preflights and creates a Cloud-backed Video Moment index.
 *
 * The existing VideoMomentFinderViewModel already owns the media pipeline: it extracts sampled
 * frames and optional audio windows locally, then calls VideoMomentIndex. This factory connects
 * that same pipeline to a Cloud provider without uploading the source video as a whole or creating
 * public media URLs. Provider adapters serialize only the per-window media parts and enforce their
 * own request-size and modality limits.
 *
 * Account eligibility is checked only after local catalog/adapter/credential/consent/cost gates
 * pass. That check is a non-inference catalog request; no media or embedding request is sent until
 * the returned session's index is actually used.
 */
@Singleton
class CloudVideoMomentIndexSessionFactory @Inject constructor(
  private val credentials: CloudCredentialStore,
  private val accountChecker: CloudRuntimeAccountEligibilityChecker,
  private val geminiFactory: GeminiEmbeddingProviderFactory,
  private val openRouterFactory: OpenRouterEmbeddingProviderFactory,
  private val indexCreator: VideoMomentIndexCreator,
) {
  suspend fun create(
    choice: CloudEmbeddingModelChoice,
    authorization: CloudVideoMomentAuthorization,
  ): CloudVideoMomentIndexSessionResult {
    if (!choice.isVideoMomentEligible()) {
      return CloudVideoMomentIndexSessionResult.Rejected(
        "This Cloud embedding model cannot accept locally extracted Video Moment frames.",
      )
    }

    val provider = try {
      when (choice.catalogSource) {
        CloudEmbeddingCatalogSource.GEMINI_MODEL_CATALOG -> {
          require(choice.model.provider == CloudProvider.GEMINI_DEVELOPER) {
            "The selected catalog does not match the Gemini provider."
          }
          geminiFactory.create(choice.model)
        }
        CloudEmbeddingCatalogSource.OPENROUTER_EMBEDDING_CATALOG -> {
          require(choice.model.provider == CloudProvider.OPENROUTER) {
            "The selected catalog does not match the OpenRouter provider."
          }
          val exactCatalogModel = requireNotNull(choice.openRouterModel) {
            "The exact OpenRouter embedding catalog record is missing."
          }
          require(exactCatalogModel.id == choice.model.id) {
            "The OpenRouter embedding catalog record belongs to a different model."
          }
          openRouterFactory.create(exactCatalogModel)
        }
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      return CloudVideoMomentIndexSessionResult.Rejected(
        failure.message ?: "The selected Cloud embedding provider could not be initialized.",
      )
    }

    // Video Moment's frame extractor produces local JPEG bytes. OpenRouter's remote-image URL
    // support is not a valid substitute, and Gallery must never upload frames to an arbitrary
    // hosting service to work around that limitation.
    if (EmbeddingModality.TEXT !in provider.capabilities.inputModalities ||
      EmbeddingModality.IMAGE !in provider.capabilities.inputModalities ||
      !provider.capabilities.supportsLocalImageBytes
    ) {
      return CloudVideoMomentIndexSessionResult.Rejected(
        "This Cloud embedding model cannot accept locally extracted Video Moment frames.",
      )
    }

    val resolution = CloudEmbeddingSelectionResolver.resolve(
      choice = choice,
      credentials = credentials,
      accountChecker = accountChecker,
      consent = if (authorization.mediaTransmissionConsented) {
        CapabilitySupport.SUPPORTED
      } else {
        CapabilitySupport.UNSUPPORTED
      },
      paidOrUnknownCostAcknowledged = authorization.paidOrUnknownCostAcknowledged,
    )
    if (resolution is CloudEmbeddingSelectionResolution.Rejected) {
      return CloudVideoMomentIndexSessionResult.Rejected(resolution.explanation)
    }

    return try {
      CloudVideoMomentIndexSessionResult.Ready(
        CloudVideoMomentIndexSession(
          modelIdentity = choice.exactIdentity,
          index = indexCreator.create(provider),
        ),
      )
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      CloudVideoMomentIndexSessionResult.Rejected(
        failure.message ?: "Gallery could not create the Cloud Video Moment index.",
      )
    }
  }
}

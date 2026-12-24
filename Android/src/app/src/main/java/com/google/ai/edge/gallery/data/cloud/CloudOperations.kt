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

/** General cross-modal capability groups shown in the shared Cloud Picker. */
enum class CloudCapabilityGroup {
  ANALYSIS,
  EDITING,
  GENERATION,
}

/** Stable Gallery operation identifiers; provider endpoint names are deliberately not operation IDs. */
enum class CloudOperation(
  val capabilityGroups: Set<CloudCapabilityGroup>,
  val inputModality: ModelModality?,
) {
  TEXT_CONVERSATION(setOf(CloudCapabilityGroup.ANALYSIS, CloudCapabilityGroup.GENERATION), null),
  TEXT_ANALYSIS(setOf(CloudCapabilityGroup.ANALYSIS), null),
  TEXT_GENERATION(setOf(CloudCapabilityGroup.GENERATION), null),
  IMAGE_UNDERSTANDING(setOf(CloudCapabilityGroup.ANALYSIS), ModelModality.IMAGE),
  IMAGE_EDITING(setOf(CloudCapabilityGroup.EDITING), ModelModality.IMAGE),
  IMAGE_GENERATION(setOf(CloudCapabilityGroup.GENERATION), null),
  AUDIO_TRANSCRIPTION(setOf(CloudCapabilityGroup.ANALYSIS), ModelModality.AUDIO),
  AUDIO_EDITING(setOf(CloudCapabilityGroup.EDITING), ModelModality.AUDIO),
  AUDIO_GENERATION(setOf(CloudCapabilityGroup.GENERATION), null),
  VIDEO_ANALYSIS(setOf(CloudCapabilityGroup.ANALYSIS), ModelModality.VIDEO),
  DOCUMENT_ANALYSIS(setOf(CloudCapabilityGroup.ANALYSIS), ModelModality.FILE),
  VIDEO_EDITING(setOf(CloudCapabilityGroup.EDITING), ModelModality.VIDEO),
  VIDEO_GENERATION(setOf(CloudCapabilityGroup.GENERATION), null),
  EMBEDDINGS(emptySet(), ModelModality.EMBEDDING),
}

/** Four independent facts; provider catalog claims do not imply Gallery execution. */
data class CloudOperationSupport(
  val providerAdvertises: CapabilitySupport = CapabilitySupport.UNKNOWN,
  val modelEvidence: CapabilitySupport = CapabilitySupport.UNKNOWN,
  val galleryAdapter: CapabilitySupport = CapabilitySupport.UNKNOWN,
  val accountAccess: CapabilitySupport = CapabilitySupport.UNKNOWN,
  val providerEvidenceSources: List<String> = emptyList(),
  val modelEvidenceSources: List<String> = emptyList(),
  val galleryAdapterEvidence: String? = null,
  val accountAccessEvidenceSources: List<String> = emptyList(),
  val evidenceNote: String? = null,
) {
  /** Capability discovery depends on verified model evidence and a complete Gallery adapter. */
  val gallerySupported: Boolean
    get() = providerAdvertises == CapabilitySupport.SUPPORTED &&
      modelEvidence == CapabilitySupport.SUPPORTED &&
      galleryAdapter == CapabilitySupport.SUPPORTED

  /** Runtime execution additionally requires account eligibility. */
  val executable: Boolean
    get() = gallerySupported && accountAccess == CapabilitySupport.SUPPORTED
}

/** Projects normalized operations from the existing exact-model CloudModel record. */
internal object CloudOperationProjection {
  fun project(model: CloudModel): CloudModel = model.copy(
    operationSupport = CloudOperation.entries.associateWith { operation -> support(model, operation) },
    operationEvidenceModelIdentity = "${model.provider}:${model.id}",
  )

  private fun support(model: CloudModel, operation: CloudOperation): CloudOperationSupport {
    val adapter = galleryAdapterSupport(model.provider, operation)
    val advertised = providerAdvertisement(model.provider, operation)
    val modelEvidence = modelEvidence(model, operation)
    val modelEvidenceSources = buildList {
      model.capabilitySourceUrl?.let(::add)
      model.registryMetadata?.fieldEvidence?.get("modalities_context_api_methods")
        ?.sources.orEmpty().forEach(::add)
      model.registryMetadata?.fieldEvidence?.get("primary_task_and_experiences")
        ?.sources.orEmpty().forEach(::add)
    }.distinct()
    return CloudOperationSupport(
      providerAdvertises = advertised.support,
      modelEvidence = modelEvidence,
      galleryAdapter = adapter,
      accountAccess = registryAccountAccess(model.registryMetadata?.accountAccess),
      providerEvidenceSources = advertised.sources,
      modelEvidenceSources = modelEvidenceSources,
      galleryAdapterEvidence = galleryAdapterEvidence(model.provider, operation).takeIf { adapter == CapabilitySupport.SUPPORTED },
      accountAccessEvidenceSources = model.registryMetadata?.fieldEvidence?.get("account_access")?.sources.orEmpty(),
      evidenceNote = when {
        modelEvidence == CapabilitySupport.UNKNOWN -> "Exact-model operation evidence is unknown."
        adapter == CapabilitySupport.UNSUPPORTED -> "Gallery has no complete adapter for this operation."
        modelEvidence == CapabilitySupport.UNSUPPORTED -> "Exact-model evidence does not establish the required modalities."
        else -> null
      },
    )
  }

  private fun modelEvidence(model: CloudModel, operation: CloudOperation): CapabilitySupport {
    val input = model.capabilities.inputModalities
    val output = model.capabilities.outputModalities
    return when (operation) {
      CloudOperation.TEXT_CONVERSATION,
      CloudOperation.TEXT_ANALYSIS,
      CloudOperation.TEXT_GENERATION -> textToTextEvidence(model)
      CloudOperation.IMAGE_UNDERSTANDING -> inputToTextEvidence(model, ModelModality.IMAGE)
      CloudOperation.AUDIO_TRANSCRIPTION -> inputToTextEvidence(model, ModelModality.AUDIO)
      CloudOperation.VIDEO_ANALYSIS -> inputToTextEvidence(model, ModelModality.VIDEO)
      CloudOperation.DOCUMENT_ANALYSIS -> inputToTextEvidence(model, ModelModality.FILE)
      CloudOperation.IMAGE_EDITING -> inputToOutputEvidence(input, output, ModelModality.IMAGE)
      CloudOperation.AUDIO_EDITING -> inputToOutputEvidence(input, output, ModelModality.AUDIO)
      CloudOperation.VIDEO_EDITING -> inputToOutputEvidence(input, output, ModelModality.VIDEO)
      CloudOperation.IMAGE_GENERATION -> inputToOutputEvidence(input, output, ModelModality.IMAGE, allowTextInput = true)
      CloudOperation.AUDIO_GENERATION -> inputToOutputEvidence(input, output, ModelModality.AUDIO, allowTextInput = true)
      CloudOperation.VIDEO_GENERATION -> inputToOutputEvidence(input, output, ModelModality.VIDEO, allowTextInput = true)
      CloudOperation.EMBEDDINGS -> when {
        ModelModality.EMBEDDING in output && ModelModality.TEXT in input -> CapabilitySupport.SUPPORTED
        input.isEmpty() && output.isEmpty() -> CapabilitySupport.UNKNOWN
        else -> CapabilitySupport.UNSUPPORTED
      }
    }
  }

  private fun textToTextEvidence(model: CloudModel): CapabilitySupport {
    val input = model.capabilities.inputModalities
    val output = model.capabilities.outputModalities
    if (input.isEmpty() || output.isEmpty()) return CapabilitySupport.UNKNOWN
    if (ModelModality.TEXT !in input || ModelModality.TEXT !in output) return CapabilitySupport.UNSUPPORTED
    return when (model.provider) {
      CloudProvider.GEMINI_DEVELOPER -> when {
        !model.generationMethodsReported -> CapabilitySupport.UNKNOWN
        "generateContent" in model.supportedGenerationMethods -> CapabilitySupport.SUPPORTED
        else -> CapabilitySupport.UNSUPPORTED
      }
      // OpenRouter's exact model catalog supplies modalities and routes listed text models
      // through its documented Chat Completions adapter.
      CloudProvider.OPENROUTER -> CapabilitySupport.SUPPORTED
    }
  }

  private fun inputToTextEvidence(model: CloudModel, modality: ModelModality): CapabilitySupport {
    val input = model.capabilities.inputModalities
    val output = model.capabilities.outputModalities
    if (input.isEmpty() || output.isEmpty()) return CapabilitySupport.UNKNOWN
    if (modality !in input || ModelModality.TEXT !in output) return CapabilitySupport.UNSUPPORTED
    return when (model.provider) {
      CloudProvider.GEMINI_DEVELOPER -> when {
        !model.generationMethodsReported -> CapabilitySupport.UNKNOWN
        "generateContent" in model.supportedGenerationMethods -> CapabilitySupport.SUPPORTED
        else -> CapabilitySupport.UNSUPPORTED
      }
      CloudProvider.OPENROUTER -> CapabilitySupport.SUPPORTED
    }
  }

  private fun inputToOutputEvidence(
    input: Set<ModelModality>,
    output: Set<ModelModality>,
    modality: ModelModality,
    allowTextInput: Boolean = false,
  ): CapabilitySupport {
    if (input.isEmpty() || output.isEmpty()) return CapabilitySupport.UNKNOWN
    val acceptsInput = modality in input || (allowTextInput && ModelModality.TEXT in input)
    return if (acceptsInput && modality in output) CapabilitySupport.SUPPORTED else CapabilitySupport.UNSUPPORTED
  }

  private data class ProviderAdvertisement(
    val support: CapabilitySupport,
    val sources: List<String>,
  )

  private fun providerAdvertisement(provider: CloudProvider, operation: CloudOperation): ProviderAdvertisement {
    val (support, sources) = when (provider) {
      CloudProvider.GEMINI_DEVELOPER -> when (operation) {
        CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
        CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.AUDIO_TRANSCRIPTION, CloudOperation.VIDEO_ANALYSIS,
        CloudOperation.DOCUMENT_ANALYSIS -> CapabilitySupport.SUPPORTED to listOf(GEMINI_GENERATE_CONTENT_DOC)
        CloudOperation.IMAGE_EDITING, CloudOperation.IMAGE_GENERATION ->
          CapabilitySupport.SUPPORTED to listOf(GEMINI_IMAGE_GENERATION_DOC)
        CloudOperation.AUDIO_GENERATION -> CapabilitySupport.SUPPORTED to listOf(GEMINI_SPEECH_GENERATION_DOC)
        CloudOperation.VIDEO_GENERATION -> CapabilitySupport.SUPPORTED to listOf(GEMINI_VIDEO_GENERATION_DOC)
        CloudOperation.AUDIO_EDITING, CloudOperation.VIDEO_EDITING -> CapabilitySupport.UNKNOWN to emptyList()
        CloudOperation.EMBEDDINGS -> CapabilitySupport.SUPPORTED to listOf(GEMINI_EMBEDDINGS_DOC)
      }
      CloudProvider.OPENROUTER -> when (operation) {
        CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
        CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.IMAGE_GENERATION, CloudOperation.DOCUMENT_ANALYSIS ->
          CapabilitySupport.SUPPORTED to listOf(OPENROUTER_CHAT_COMPLETION_DOC)
        CloudOperation.IMAGE_EDITING -> CapabilitySupport.UNKNOWN to emptyList()
        CloudOperation.AUDIO_TRANSCRIPTION, CloudOperation.AUDIO_GENERATION ->
          CapabilitySupport.SUPPORTED to listOf(OPENROUTER_MULTIMODAL_DOC)
        CloudOperation.AUDIO_EDITING -> CapabilitySupport.UNKNOWN to emptyList()
        CloudOperation.VIDEO_ANALYSIS -> CapabilitySupport.SUPPORTED to listOf(OPENROUTER_MULTIMODAL_DOC)
        CloudOperation.VIDEO_EDITING, CloudOperation.VIDEO_GENERATION, CloudOperation.EMBEDDINGS ->
          CapabilitySupport.UNKNOWN to emptyList()
      }
    }
    return ProviderAdvertisement(support, sources)
  }

  private fun galleryAdapterEvidence(provider: CloudProvider, operation: CloudOperation): String =
    when (provider) {
      CloudProvider.GEMINI_DEVELOPER ->
        "Gemini GenerateContent request serializer, transport, and text/tool response parser are implemented."
      CloudProvider.OPENROUTER -> when (operation) {
        CloudOperation.DOCUMENT_ANALYSIS ->
          "OpenRouter Chat Completions file-part serializer, transport, and text response parser are implemented."
        CloudOperation.IMAGE_UNDERSTANDING ->
          "OpenRouter Chat Completions image-part serializer, transport, and text response parser are implemented."
        else -> "OpenRouter Chat Completions text request, transport, and text/tool response parser are implemented."
      }
    }

  private const val GEMINI_GENERATE_CONTENT_DOC = "https://ai.google.dev/api/generate-content"
  private const val GEMINI_IMAGE_GENERATION_DOC = "https://ai.google.dev/gemini-api/docs/image-generation"
  private const val GEMINI_SPEECH_GENERATION_DOC = "https://ai.google.dev/gemini-api/docs/speech-generation"
  private const val GEMINI_VIDEO_GENERATION_DOC = "https://ai.google.dev/gemini-api/docs/video"
  private const val GEMINI_EMBEDDINGS_DOC = "https://ai.google.dev/api/embeddings"
  private const val OPENROUTER_CHAT_COMPLETION_DOC = "https://openrouter.ai/docs/api/api-reference/chat/create-a-chat-completion"
  private const val OPENROUTER_MULTIMODAL_DOC = "https://openrouter.ai/docs/guides/overview/multimodal/overview"

  /** Gallery adapter support reflects implemented serialization, transport, response and rendering. */
  private fun galleryAdapterSupport(provider: CloudProvider, operation: CloudOperation): CapabilitySupport =
    when (provider) {
      CloudProvider.GEMINI_DEVELOPER -> when (operation) {
        CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
        CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.AUDIO_TRANSCRIPTION, CloudOperation.VIDEO_ANALYSIS,
        CloudOperation.DOCUMENT_ANALYSIS -> CapabilitySupport.SUPPORTED
        else -> CapabilitySupport.UNSUPPORTED
      }
      CloudProvider.OPENROUTER -> when (operation) {
        CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
        CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.DOCUMENT_ANALYSIS -> CapabilitySupport.SUPPORTED
        else -> CapabilitySupport.UNSUPPORTED
      }
    }

  private fun registryAccountAccess(value: String?): CapabilitySupport = when (value?.uppercase()) {
    "SUPPORTED", "ELIGIBLE", "AUTHORIZED", "ACCOUNT_ACCESS_SUPPORTED" -> CapabilitySupport.SUPPORTED
    "UNSUPPORTED", "INELIGIBLE", "DENIED", "ACCOUNT_ACCESS_UNSUPPORTED" -> CapabilitySupport.UNSUPPORTED
    else -> CapabilitySupport.UNKNOWN
  }
}

/** Capability Picker groups expose only operations with positive exact-model and adapter evidence. */
fun CloudModel.supportsCapabilityGroup(group: CloudCapabilityGroup): Boolean {
  val identity = "$provider:$id"
  if (operationEvidenceModelIdentity != null && operationEvidenceModelIdentity != identity) return false
  // Re-derive from current exact-model metadata rather than trusting a copied/stale projection.
  val evidence = CloudOperationProjection.project(this).operationSupport
  return CloudOperation.entries.any { operation ->
    group in operation.capabilityGroups && evidence[operation]?.gallerySupported == true
  }
}

fun CloudModel.supportsAnyCapability(groups: Set<CloudCapabilityGroup>): Boolean =
  groups.isEmpty() || groups.any(::supportsCapabilityGroup)

/** Account and consent checks are supplied by the execution path, not inferred from model type. */
data class CloudOperationAccess(
  val credential: CapabilitySupport,
  val accountEligibility: CapabilitySupport,
  val consent: CapabilitySupport = CapabilitySupport.SUPPORTED,
)

sealed interface CloudOperationResolution {
  data class Resolved(val provider: CloudProvider, val operation: CloudOperation) : CloudOperationResolution
  data class Rejected(val explanation: String) : CloudOperationResolution
}

/** One authoritative preflight used before either streaming or non-streaming dispatch. */
object CloudOperationResolver {
  fun resolve(
    model: CloudModel,
    operation: CloudOperation,
    adapterProvider: CloudProvider,
    access: CloudOperationAccess,
    paidOrUnknownAcknowledged: Boolean,
  ): CloudOperationResolution {
    if (model.provider != adapterProvider) {
      return CloudOperationResolution.Rejected(
        "${model.provider} model '${model.id}' cannot be sent through the $adapterProvider adapter.",
      )
    }
    if (model.id.isBlank()) {
      return CloudOperationResolution.Rejected("A provider model ID is required before dispatch.")
    }
    val currentIdentity = "${model.provider}:${model.id}"
    if (model.operationEvidenceModelIdentity != null && model.operationEvidenceModelIdentity != currentIdentity) {
      return CloudOperationResolution.Rejected(
        "Operation evidence belongs to a different exact provider/model identity. Refresh the catalog before dispatch.",
      )
    }
    val support = CloudOperationProjection.project(model).operationSupport[operation]
      ?: CloudOperationSupport(evidenceNote = "No normalized operation evidence is available for this exact model.")
    when {
      support.providerAdvertises != CapabilitySupport.SUPPORTED -> return CloudOperationResolution.Rejected(
        "The ${model.provider} API does not establish support for ${operation.label()} on this model.",
      )
      support.modelEvidence != CapabilitySupport.SUPPORTED -> return CloudOperationResolution.Rejected(
        "${model.displayName} has no verified model-specific evidence for ${operation.label()}; choose a verified operation or another model.",
      )
      support.galleryAdapter != CapabilitySupport.SUPPORTED -> return CloudOperationResolution.Rejected(
        "Gallery has no executable ${model.provider} adapter for ${operation.label()} yet. No request was sent.",
      )
      access.credential != CapabilitySupport.SUPPORTED -> return CloudOperationResolution.Rejected(
        "Configure a valid ${model.provider} credential before using ${operation.label()}. No request was sent.",
      )
      access.accountEligibility != CapabilitySupport.SUPPORTED -> return CloudOperationResolution.Rejected(
        "Account access for ${model.displayName} is not verified as eligible for ${operation.label()}. No request was sent.",
      )
      access.consent != CapabilitySupport.SUPPORTED -> return CloudOperationResolution.Rejected(
        "Required consent is not available for ${operation.label()}. No request was sent.",
      )
      model.pricing.classification != PricingClass.FREE && !paidOrUnknownAcknowledged ->
        return CloudOperationResolution.Rejected(
          "First-use cost acknowledgement is required before using ${model.displayName}. No request was sent.",
        )
    }
    return CloudOperationResolution.Resolved(model.provider, operation)
  }
}

/** Provider-specific endpoint mapping. Only operations with a complete current Gallery adapter map. */
internal fun cloudOperationEndpoint(
  provider: CloudProvider,
  operation: CloudOperation,
  modelId: String,
  streaming: Boolean,
): String? = when (provider) {
  CloudProvider.GEMINI_DEVELOPER -> when (operation) {
    CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
    CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.AUDIO_TRANSCRIPTION, CloudOperation.VIDEO_ANALYSIS,
    CloudOperation.DOCUMENT_ANALYSIS ->
      "https://generativelanguage.googleapis.com/v1beta/models/$modelId:" +
        if (streaming) "streamGenerateContent?alt=sse" else "generateContent"
    else -> null
  }
  CloudProvider.OPENROUTER -> when (operation) {
    CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
    CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.DOCUMENT_ANALYSIS ->
      "https://openrouter.ai/api/v1/chat/completions"
    else -> null
  }
}

internal fun CloudOperation.label(): String = when (this) {
  CloudOperation.TEXT_CONVERSATION -> "text conversation"
  CloudOperation.TEXT_ANALYSIS -> "text analysis"
  CloudOperation.TEXT_GENERATION -> "text generation"
  CloudOperation.IMAGE_UNDERSTANDING -> "image understanding"
  CloudOperation.IMAGE_EDITING -> "image editing"
  CloudOperation.IMAGE_GENERATION -> "image generation"
  CloudOperation.AUDIO_TRANSCRIPTION -> "audio understanding/transcription"
  CloudOperation.AUDIO_EDITING -> "audio editing"
  CloudOperation.AUDIO_GENERATION -> "speech/audio generation"
  CloudOperation.VIDEO_ANALYSIS -> "video understanding/analysis"
  CloudOperation.DOCUMENT_ANALYSIS -> "document/PDF analysis"
  CloudOperation.VIDEO_EDITING -> "video editing"
  CloudOperation.VIDEO_GENERATION -> "video generation"
  CloudOperation.EMBEDDINGS -> "embeddings"
}

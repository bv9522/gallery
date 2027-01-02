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

import com.google.ai.edge.gallery.data.Model

/** Cloud inference providers supported by Gallery. */
enum class CloudProvider {
  GEMINI_DEVELOPER,
  OPENROUTER,
}

/**
 * Published-rate classification only. It is not documented free-tier availability, account
 * entitlement, effective tier, or user spending consent. Selection/routing policy must combine
 * these independent facts; this value alone never authorizes a paid request.
 */
enum class PricingClass {
  FREE,
  PAID,
  UNKNOWN,
}

/** A provider capability can be absent, present, or not reported by the provider. */
enum class CapabilitySupport {
  SUPPORTED,
  UNSUPPORTED,
  UNKNOWN,
}

enum class ModelModality {
  TEXT,
  IMAGE,
  AUDIO,
  VIDEO,
  /** PDF document input; OpenRouter routes PDFs through its documented file-part parser. */
  FILE,
  /** Vector embedding output; distinct from user-facing text generation. */
  EMBEDDING,
}

enum class CloudThinkingLevel {
  LOW,
  MEDIUM,
  HIGH,
}

enum class CloudModelAvailability {
  AVAILABLE,
  UNAVAILABLE,
  UNKNOWN,
}

enum class CloudChatCompatibility {
  CHAT_COMPATIBLE,
  SPECIALIZED,
  UNKNOWN,
}

/** Normalized primary task taxonomy; Unknown is retained internally, never shown as a picker choice. */
enum class CloudModelType {
  TEXT,
  MULTIMODAL,
  IMAGE,
  AUDIO,
  VIDEO,
  EMBEDDING,
  SPECIALIZED,
  /** The available catalog evidence does not establish a primary model task. */
  UNKNOWN,
}

/** Provenance of the currently projected pricing observation. */
enum class CloudPricingEvidenceSource {
  NONE,
  PROVIDER_CATALOG,
  REGISTRY,
}

/** Whether authoritative provider evidence documents a free usage tier for this exact model. */
enum class CloudFreeTierAvailability {
  AVAILABLE,
  NOT_AVAILABLE,
  UNKNOWN,
}

/** Independent evidence for free-tier availability; it is not account entitlement. */
data class CloudFreeTierEvidence(
  val availability: CloudFreeTierAvailability = CloudFreeTierAvailability.UNKNOWN,
  val qualification: String? = null,
  val sourceUrl: String? = null,
  val observedAtEpochMillis: Long? = null,
  val confidence: String? = null,
)

/** Published pricing facts normalized from provider/Registry evidence; common token rates are USD per million tokens. */

data class CloudModelPricing(
  val classification: PricingClass,
  val inputUsdPerMillionTokens: Double? = null,
  val outputUsdPerMillionTokens: Double? = null,
  val notes: String? = null,
  val sourceUrl: String? = null,
  /** Null means the provider did not disclose whether a funded account is required. */
  val requiresFundedAccount: Boolean? = null,
  /** Observation time for this pricing evidence from its actual source, not another source. */
  val observedAtEpochMillis: Long? = null,
  /** Documented free-tier availability is independent of the published paid-rate classification. */
  val freeTierEvidence: CloudFreeTierEvidence = CloudFreeTierEvidence(),
  /** Provider-native pricing mode, retained without assuming all providers use token billing. */
  val pricingMode: String? = null,
  /** Currency code for normalized numeric rates, when the source declares one. */
  val currencyCode: String? = "USD",
  /** Exact provider-specific rate dimensions/units not represented by input/output token rates. */
  val otherRatesJson: String? = null,
  /** Source-declared effective period; retained verbatim to avoid timezone/date reinterpretation. */
  val effectiveFrom: String? = null,
  val effectiveUntil: String? = null,
  /** Confidence assigned to the exact pricing evidence by the Registry/research process. */
  val evidenceConfidence: String? = null,
  /** Complete source pricing object, retained verbatim for fields not yet normalized by Gallery. */
  val sourceDetailsJson: String? = null,
)

/** Capabilities used to decide whether a model can handle a particular chat operation. */
data class CloudModelCapabilities(
  // Empty means the provider did not report the modality; never infer text support by default.
  val inputModalities: Set<ModelModality> = emptySet(),
  val outputModalities: Set<ModelModality> = emptySet(),
  val streaming: CapabilitySupport = CapabilitySupport.UNKNOWN,
  val functionCalling: CapabilitySupport = CapabilitySupport.UNKNOWN,
  val structuredOutput: CapabilitySupport = CapabilitySupport.UNKNOWN,
  /** Exact documented levels accepted by this model; empty means unreported/not offered. */
  val thinkingLevels: Set<CloudThinkingLevel> = emptySet(),
  val contextWindowTokens: Long? = null,
  val maxOutputTokens: Long? = null,
)

/** Android document-picker MIME filters for explicitly supported media inputs. */
internal fun CloudModelCapabilities.attachmentMimeTypes(): List<String> = buildList {
  if (ModelModality.IMAGE in inputModalities) add("image/*")
  if (ModelModality.AUDIO in inputModalities) add("audio/*")
  if (ModelModality.VIDEO in inputModalities) add("video/*")
  if (ModelModality.FILE in inputModalities) add("application/pdf")
}

/**
 * Provider-native model identity and normalized catalog metadata.
 *
 * [id] is the exact canonical ID returned by the provider. Do not rewrite it into a display alias
 * before making requests.
 */
data class CloudModel(
  val provider: CloudProvider,
  val id: String,
  val displayName: String,
  /** Timestamp of the provider-catalog response underlying normalized model facts. */
  val providerCatalogObservedAtEpochMillis: Long? = null,
  val description: String? = null,
  val providerAttribution: String? = null,
  val pricing: CloudModelPricing = CloudModelPricing(PricingClass.UNKNOWN),
  /** Observation time for the active pricing evidence source; never inherited across sources. */
  val pricingObservedAtEpochMillis: Long? = null,
  /** Whether the projected price came from the provider catalog or exact-model Registry evidence. */
  val pricingEvidenceSource: CloudPricingEvidenceSource = CloudPricingEvidenceSource.NONE,
  val capabilities: CloudModelCapabilities = CloudModelCapabilities(),
  val availability: CloudModelAvailability = CloudModelAvailability.UNKNOWN,
  /** Provider catalog observation time for availability/lifecycle, not account entitlement. */
  val availabilityObservedAtEpochMillis: Long? = null,
  /** Provider-reported generation methods; absent catalog metadata remains empty. */
  val supportedGenerationMethods: Set<String> = emptySet(),
  /** Distinguishes an omitted methods field from an explicitly reported empty list. */
  val generationMethodsReported: Boolean = false,
  /** Documentation sources for normalized capability metadata, when known. */
  val capabilitySourceUrl: String? = null,
  val availabilitySourceUrl: String? = null,
  /** Provider documentation note for availability/deprecation, when known. */
  val availabilityNotes: String? = null,
  /** A documented family label, or null when the provider ID does not identify one safely. */
  val family: String? = null,
  /** A maintained provider product series such as Flash, Pro, Nano, or Super when identifiable. */
  val modelSeries: String? = null,
  /** Gallery workflow classification; provider capability alone does not imply Gallery support. */
  val modelType: CloudModelType = CloudModelType.UNKNOWN,
  /** Requires explicit evidence for Gallery-supported inputs and a response modality Gallery can render. */
  val chatCompatibility: CloudChatCompatibility = CloudChatCompatibility.UNKNOWN,
  /** Registry provenance only; does not imply runtime support or account entitlement. */
  val registryMetadata: CloudRegistryPickerMetadata? = null,
  /** Normalized operation evidence, projected from this exact provider/model record. */
  val operationSupport: Map<CloudOperation, CloudOperationSupport> = emptyMap(),
  /** Identity that owns [operationSupport]; prevents copied evidence from joining to another ID. */
  val operationEvidenceModelIdentity: String? = null,
  /** Runtime-only account evidence attached by the Picker before this model enters a chat. */
  val selectedAccountEntitlement: CloudAccountEntitlementSnapshot? = null,
  /** Provider-scoped explicit spending consent captured with this chat model selection. */
  val paidUsageEnabled: Boolean = false,
  /** Tier locked by the Picker; dispatch must never silently upgrade a selected Free route. */
  val selectedEffectiveTier: CloudEffectiveTier? = null,
  /** One-way fingerprint of the credential whose entitlement snapshot accompanied this selection. */
  val selectedCredentialFingerprint: String? = null,
)

/** Last successful provider catalog snapshot, including cache freshness metadata. */
data class CloudCatalogSnapshot(
  val provider: CloudProvider,
  val models: List<CloudModel>,
  val fetchedAtEpochMillis: Long,
  val isStale: Boolean = false,
  val refreshError: String? = null,
  /** Stable ID of a newly generated change manifest; not used for model selection. */
  val changeManifestId: String? = null,
)

/**
 * Provider-neutral selection passed from the model picker toward chat.
 *
 * Local Gemma keeps the existing [Model] object and inference lifecycle. Cloud models are kept
 * outside the local Model/download/initialization lifecycle.
 */
sealed interface ChatModelSelection {
  data class Local(val model: Model) : ChatModelSelection

  data class Cloud(val model: CloudModel) : ChatModelSelection
}

/**
 * Stable identity for a conversation's selected inference model.
 *
 * The provider and canonical model ID are stored separately from the display label. Local models
 * use the reserved provider key "local" and their existing Gallery model name.
 */
data class ChatModelIdentity(
  val provider: String,
  val modelId: String,
  val displayName: String,
) {
  init {
    require(provider.isNotBlank()) { "Conversation model provider must not be blank." }
    require(modelId.isNotBlank()) { "Conversation model ID must not be blank." }
  }

  /** Collision-safe key for in-memory chat state. */
  val storageKey: String
    get() = "$provider:$modelId"
}

/** Provider-neutral identity for either a local or cloud chat selection. */
val ChatModelSelection.identity: ChatModelIdentity
  get() = when (this) {
    is ChatModelSelection.Local ->
      ChatModelIdentity(provider = "local", modelId = model.name, displayName = model.displayName.ifEmpty { model.name })
    is ChatModelSelection.Cloud ->
      ChatModelIdentity(
        provider = model.provider.name.lowercase(),
        modelId = model.id,
        displayName = model.displayName,
      )
  }


/** OpenRouter free-model request quota for the current API key (counter resets at 00:00 UTC). */
data class OpenRouterFreeRequestQuota(
  val usedToday: Int,
  val dailyLimit: Int,
  val remainingToday: Int,
  val requestsPerMinuteLimit: Int = 20,
  val resetsAtUtc: String? = null,
)

/** Result of an account-level verification attempt; never inferred from catalog pricing. */
enum class CloudAccountVerificationStatus { VERIFIED, REJECTED, UNKNOWN }

enum class CloudPaidTierAccess { ENABLED, DISABLED, UNKNOWN }
enum class CloudPaidUsageReadiness { READY, BLOCKED, UNKNOWN }
enum class CloudCreditPurchaseHistory { HAS_PURCHASED_CREDITS, NO_PURCHASED_CREDITS, UNKNOWN }

data class CloudSpendBudgetEvidence(
  val scope: String,
  val limitUsd: Double? = null,
  val spendUsd: Double? = null,
  val remainingUsd: Double? = null,
  val resetInterval: String? = null,
  val resetsAt: String? = null,
)

data class CloudAccountEntitlementSnapshot(
  val provider: CloudProvider,
  val verificationStatus: CloudAccountVerificationStatus,
  val paidTierAccess: CloudPaidTierAccess = CloudPaidTierAccess.UNKNOWN,
  val paidUsageReadiness: CloudPaidUsageReadiness = CloudPaidUsageReadiness.UNKNOWN,
  val creditPurchaseHistory: CloudCreditPurchaseHistory = CloudCreditPurchaseHistory.UNKNOWN,
  /** Stable provider account/project identifier, null when the provider/API key cannot reveal it. */
  val accountIdentity: String? = null,
  /** Project billing status returned by Cloud Billing API; null means not verified. */
  val projectBillingEnabled: Boolean? = null,
  /** Generative Language API enablement returned by Service Usage API. */
  val generativeLanguageApiEnabled: Boolean? = null,
  /** Whether the API key's own API-target restrictions permit the Generative Language API. */
  val apiKeyAllowedForGenerativeLanguage: Boolean? = null,
  /** Provider display label for the credential; it is not treated as a stable account identifier. */
  val accountLabel: String? = null,
  val keySpendLimitUsd: Double? = null,
  val keySpendRemainingUsd: Double? = null,
  val effectiveBudgetRemainingUsd: Double? = null,
  val effectiveBudgetScope: String? = null,
  val applicableBudgets: List<CloudSpendBudgetEvidence> = emptyList(),
  /** Authenticated OpenRouter free-model quota; applies to :free variants and its free router. */
  val freeModelRequestsRemainingToday: Int? = null,
  val freeModelDailyRequestLimit: Int? = null,
  val freeModelQuotaObservedAtEpochMillis: Long? = null,
  val evidenceSourceUrl: String,
  val checkedAtEpochMillis: Long,
  val explanation: String,
) {
  fun isFreshAt(nowEpochMillis: Long, maxAgeMillis: Long = 24L * 60L * 60L * 1000L): Boolean =
    checkedAtEpochMillis <= nowEpochMillis && nowEpochMillis - checkedAtEpochMillis <= maxAgeMillis
}

/** Usage and quota metadata returned by OpenRouter's GET /api/v1/key endpoint. */
data class OpenRouterUsageSnapshot(
  val freeModelQuota: OpenRouterFreeRequestQuota?,
  val usageUsdToday: Double? = null,
  /** Remaining per-key spend cap, not account-wide credit balance. */
  val remainingCreditUsd: Double? = null,
  val accountEntitlement: CloudAccountEntitlementSnapshot? = null,
  val fetchedAtEpochMillis: Long,
)

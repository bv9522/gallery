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

/**
 * CAP-2 support evidence is deliberately independent across the exact model, provider route,
 * Gallery adapter, and runtime account entitlement. No layer inherits another layer's support.
 */
enum class CloudSupportState {
  VERIFIED,
  UNSUPPORTED,
  UNKNOWN,
  NOT_IMPLEMENTED,
  TEMPORARILY_UNAVAILABLE,
  ENTITLEMENT_BLOCKED,
}

enum class CloudAdapterImplementationState {
  IMPLEMENTED,
  PARTIAL,
  NOT_IMPLEMENTED,
  UNKNOWN,
}

/** One auditable evidence item; timestamps describe this item, not a neighboring evidence source. */
data class CloudSupportEvidence(
  val source: String,
  val description: String,
  val observedAtEpochMillis: Long? = null,
  val validUntilEpochMillis: Long? = null,
  val confidence: String? = null,
) {
  init {
    require(source.isNotBlank()) { "Evidence source must not be blank." }
    require(description.isNotBlank()) { "Evidence description must not be blank." }
    require(
      observedAtEpochMillis == null || validUntilEpochMillis == null ||
        validUntilEpochMillis >= observedAtEpochMillis,
    ) { "Evidence validity cannot end before its observation time." }
  }

  fun isFreshAt(nowEpochMillis: Long): Boolean =
    observedAtEpochMillis != null &&
      observedAtEpochMillis > 0L &&
      observedAtEpochMillis <= nowEpochMillis &&
      (validUntilEpochMillis == null || nowEpochMillis <= validUntilEpochMillis)
}

/** Exact identity prevents capability evidence from leaking between similarly named models. */
data class CloudExactModelOperationSupport(
  val provider: CloudProvider,
  val exactModelId: String,
  val operationId: String,
  val state: CloudSupportState,
  val evidence: List<CloudSupportEvidence> = emptyList(),
  val explanation: String,
) {
  init {
    require(exactModelId.isNotBlank())
    require(operationId.isNotBlank())
    require(explanation.isNotBlank())
  }

  val exactIdentity: String get() = "${provider.name.lowercase()}:$exactModelId"

  fun effectiveStateAt(nowEpochMillis: Long): CloudSupportState =
    if (state == CloudSupportState.VERIFIED &&
      (evidence.isEmpty() || evidence.none { it.isFreshAt(nowEpochMillis) })
    ) CloudSupportState.UNKNOWN else state
}

/** Provider endpoint/API surface evidence, optionally pinned to an exact model ID. */
data class CloudProviderRouteSupport(
  val route: CloudProviderRouteIdentity,
  val exactModelId: String? = null,
  val state: CloudSupportState,
  val endpoint: String? = null,
  val httpMethod: String = "POST",
  val requestContractId: String,
  val responseContractId: String,
  val evidence: List<CloudSupportEvidence> = emptyList(),
  val explanation: String,
) {
  init {
    require(exactModelId == null || exactModelId.isNotBlank())
    require(requestContractId.isNotBlank())
    require(responseContractId.isNotBlank())
    require(explanation.isNotBlank())
  }

  fun matches(provider: CloudProvider, modelId: String, operationId: String): Boolean =
    route.provider == provider && route.operationId == operationId &&
      (exactModelId == null || exactModelId == modelId)

  fun effectiveStateAt(nowEpochMillis: Long): CloudSupportState =
    if (state == CloudSupportState.VERIFIED &&
      (evidence.isEmpty() || evidence.none { it.isFreshAt(nowEpochMillis) })
    ) CloudSupportState.UNKNOWN else state
}

/** Test evidence records what was actually executed; declarations alone are not test evidence. */
data class CloudAdapterTestEvidence(
  val testId: String,
  val executedAtEpochMillis: Long,
  val passed: Boolean,
  val scope: String,
) {
  init {
    require(testId.isNotBlank())
    require(scope.isNotBlank())
  }
}

/** Concrete Gallery implementation for one provider route and semantic operation. */
data class CloudGalleryAdapterSupport(
  val provider: CloudProvider,
  val routeId: String,
  val operationId: String,
  val implementationState: CloudAdapterImplementationState,
  val requestSerializerId: String? = null,
  val responseParserId: String? = null,
  val mediaTransportId: String? = null,
  val lifecycleHandlerId: String? = null,
  val testEvidence: List<CloudAdapterTestEvidence> = emptyList(),
  val implementationEvidence: List<CloudSupportEvidence> = emptyList(),
  val explanation: String,
) {
  init {
    require(routeId.isNotBlank())
    require(operationId.isNotBlank())
    require(explanation.isNotBlank())
  }

  val hasConcreteImplementation: Boolean
    get() = implementationState == CloudAdapterImplementationState.IMPLEMENTED &&
      !requestSerializerId.isNullOrBlank() &&
      !responseParserId.isNullOrBlank()

  /** A declaration is not considered tested unless matching executed tests passed. */
  val hasPassingTestEvidence: Boolean
    get() = testEvidence.isNotEmpty() &&
      testEvidence.all { it.passed && it.scope == operationId }

  val hasFailedTestEvidence: Boolean
    get() = testEvidence.any { !it.passed && it.scope == operationId }

  fun matches(route: CloudProviderRouteIdentity): Boolean =
    provider == route.provider && routeId == route.routeId && operationId == route.operationId
}

/** Runtime entitlement is intentionally separate from technical capability and adapter support. */
data class CloudOperationEntitlementSupport(
  val provider: CloudProvider,
  val exactModelId: String,
  val operationId: String,
  val state: CloudSupportState,
  val checkedAtEpochMillis: Long? = null,
  val validUntilEpochMillis: Long? = null,
  val evidence: List<CloudSupportEvidence> = emptyList(),
  val explanation: String,
) {
  init {
    require(exactModelId.isNotBlank())
    require(operationId.isNotBlank())
    require(explanation.isNotBlank())
  }

  fun effectiveStateAt(nowEpochMillis: Long): CloudSupportState =
    if (state == CloudSupportState.VERIFIED &&
      (checkedAtEpochMillis == null || checkedAtEpochMillis > nowEpochMillis ||
        (validUntilEpochMillis != null && nowEpochMillis > validUntilEpochMillis) ||
        (evidence.isNotEmpty() && evidence.none { it.isFreshAt(nowEpochMillis) }))
    ) CloudSupportState.UNKNOWN else state
}

enum class CloudEffectiveOperationStatus {
  AVAILABLE,
  UNSUPPORTED,
  UNKNOWN,
  NOT_IMPLEMENTED,
  TEMPORARILY_UNAVAILABLE,
  ENTITLEMENT_BLOCKED,
}

/** Full explanation is retained so Picker and dispatch can explain each independent failed gate. */
data class CloudEffectiveOperationSupport(
  val provider: CloudProvider,
  val exactModelId: String,
  val operationId: String,
  val modelState: CloudSupportState,
  val providerRouteState: CloudSupportState,
  val adapterState: CloudAdapterImplementationState,
  val adapterHasConcreteImplementation: Boolean,
  val adapterHasPassingTestEvidence: Boolean,
  val entitlementState: CloudSupportState,
  val status: CloudEffectiveOperationStatus,
  val reasons: List<String>,
) {
  val available: Boolean get() = status == CloudEffectiveOperationStatus.AVAILABLE
}

/**
 * Pure CAP-2 resolver. It does not infer support from modality alone, create routes, or execute
 * adapters. It only joins explicit records for the same provider/model/operation/route identity.
 */
object CloudCapabilitySupportResolver {
  fun resolve(
    model: CloudExactModelOperationSupport,
    route: CloudProviderRouteSupport,
    adapter: CloudGalleryAdapterSupport,
    entitlement: CloudOperationEntitlementSupport,
    nowEpochMillis: Long,
  ): CloudEffectiveOperationSupport {
    val modelState = model.effectiveStateAt(nowEpochMillis)
    val routeState = route.effectiveStateAt(nowEpochMillis)
    val entitlementState = entitlement.effectiveStateAt(nowEpochMillis)
    val adapterMatches = adapter.matches(route.route)
    val modelMatches = model.provider == route.route.provider &&
      model.provider == entitlement.provider &&
      model.exactModelId == entitlement.exactModelId &&
      model.operationId == route.route.operationId &&
      model.operationId == entitlement.operationId &&
      (route.exactModelId == null || route.exactModelId == model.exactModelId)
    val adapterMatchesOperation = adapter.operationId == model.operationId

    val reasons = buildList {
      if (!modelMatches) add("Support records do not share the same exact provider/model/operation identity.")
      if (modelState != CloudSupportState.VERIFIED) add("Exact-model capability: $modelState. ${model.explanation}")
      if (routeState != CloudSupportState.VERIFIED) add("Provider route: $routeState. ${route.explanation}")
      if (!adapterMatches || !adapterMatchesOperation) add("Gallery adapter record does not match the selected provider route and operation.")
      if (adapter.implementationState != CloudAdapterImplementationState.IMPLEMENTED) {
        add("Gallery adapter implementation: ${adapter.implementationState}. ${adapter.explanation}")
      } else if (!adapter.hasConcreteImplementation) {
        add("Gallery adapter is marked implemented but lacks concrete serializer/parser identifiers.")
      }
      if (adapter.hasFailedTestEvidence) add("An executed adapter test failed for this exact operation.")
      else if (!adapter.hasPassingTestEvidence) add("No complete set of passing executed adapter test evidence is recorded.")
      if (entitlementState != CloudSupportState.VERIFIED) add("Account entitlement: $entitlementState. ${entitlement.explanation}")
    }

    val status = when {
      !modelMatches || !adapterMatches || !adapterMatchesOperation -> CloudEffectiveOperationStatus.UNKNOWN
      modelState == CloudSupportState.UNSUPPORTED || routeState == CloudSupportState.UNSUPPORTED ->
        CloudEffectiveOperationStatus.UNSUPPORTED
      modelState == CloudSupportState.TEMPORARILY_UNAVAILABLE ||
        routeState == CloudSupportState.TEMPORARILY_UNAVAILABLE ->
        CloudEffectiveOperationStatus.TEMPORARILY_UNAVAILABLE
      adapter.implementationState == CloudAdapterImplementationState.NOT_IMPLEMENTED ||
        adapter.implementationState == CloudAdapterImplementationState.PARTIAL ->
        CloudEffectiveOperationStatus.NOT_IMPLEMENTED
      adapter.implementationState == CloudAdapterImplementationState.UNKNOWN ->
        CloudEffectiveOperationStatus.UNKNOWN
      !adapter.hasConcreteImplementation || adapter.hasFailedTestEvidence ->
        CloudEffectiveOperationStatus.NOT_IMPLEMENTED
      !adapter.hasPassingTestEvidence -> CloudEffectiveOperationStatus.UNKNOWN
      modelState != CloudSupportState.VERIFIED || routeState != CloudSupportState.VERIFIED ->
        CloudEffectiveOperationStatus.UNKNOWN
      entitlementState == CloudSupportState.ENTITLEMENT_BLOCKED ||
        entitlementState == CloudSupportState.UNSUPPORTED ->
        CloudEffectiveOperationStatus.ENTITLEMENT_BLOCKED
      entitlementState == CloudSupportState.TEMPORARILY_UNAVAILABLE ->
        CloudEffectiveOperationStatus.TEMPORARILY_UNAVAILABLE
      entitlementState != CloudSupportState.VERIFIED -> CloudEffectiveOperationStatus.UNKNOWN
      else -> CloudEffectiveOperationStatus.AVAILABLE
    }

    return CloudEffectiveOperationSupport(
      provider = model.provider,
      exactModelId = model.exactModelId,
      operationId = model.operationId,
      modelState = modelState,
      providerRouteState = routeState,
      adapterState = adapter.implementationState,
      adapterHasConcreteImplementation = adapter.hasConcreteImplementation,
      adapterHasPassingTestEvidence = adapter.hasPassingTestEvidence,
      entitlementState = entitlementState,
      status = status,
      reasons = if (status == CloudEffectiveOperationStatus.AVAILABLE) {
        listOf("Exact model, provider route, concrete tested Gallery adapter, and runtime entitlement are verified.")
      } else reasons.distinct(),
    )
  }
}


/**
 * Route/adapter registry keyed by concrete route identity rather than provider + coarse operation.
 * Multiple endpoint variants can therefore coexist for the same semantic operation.
 */
class CloudCapabilitySupportRegistry(
  routes: Collection<CloudProviderRouteSupport>,
  adapters: Collection<CloudGalleryAdapterSupport>,
) {
  private val routesByIdentity = routes.associateBy { it.route }.also {
    require(it.size == routes.size) { "Duplicate provider route identities are not allowed." }
  }
  private val adaptersByRoute = adapters.associateBy {
    Triple(it.provider, it.routeId, it.operationId)
  }.also {
    require(it.size == adapters.size) { "Duplicate Gallery adapter route identities are not allowed." }
  }

  fun routesFor(
    provider: CloudProvider,
    exactModelId: String,
    operationId: String,
  ): List<CloudProviderRouteSupport> = routesByIdentity.values.filter {
    it.route.provider == provider &&
      it.route.operationId == operationId &&
      (it.exactModelId == null || it.exactModelId == exactModelId)
  }

  fun adapterFor(route: CloudProviderRouteIdentity): CloudGalleryAdapterSupport? =
    adaptersByRoute[Triple(route.provider, route.routeId, route.operationId)]

  fun allRoutes(): List<CloudProviderRouteSupport> = routesByIdentity.values.toList()
}

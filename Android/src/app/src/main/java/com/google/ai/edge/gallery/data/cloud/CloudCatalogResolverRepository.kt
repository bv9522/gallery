/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package com.google.ai.edge.gallery.data.cloud

import androidx.datastore.core.DataStore
import com.google.ai.edge.gallery.proto.CloudModelRegistryData
import com.google.ai.edge.gallery.proto.CloudResolverCatalogSnapshot
import com.google.ai.edge.gallery.proto.CloudResolverChange
import com.google.ai.edge.gallery.proto.CloudResolverChangeManifest
import com.google.ai.edge.gallery.proto.CloudResolverManifestModelChange
import com.google.ai.edge.gallery.proto.CloudResolverDiscovery
import com.google.ai.edge.gallery.proto.CloudResolverModelPresence
import com.google.ai.edge.gallery.proto.CloudResolverProviderRun
import com.google.ai.edge.gallery.proto.CloudResolverResearchTask
import com.google.ai.edge.gallery.proto.CloudResolverObservationVersion
import com.google.ai.edge.gallery.proto.CloudResolverRun
import com.google.protobuf.ByteString
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject

/** Durable, provider-independent run summary for future Registry UI consumers. */
data class CloudCatalogResolverRunReport(
  val runId: String,
  val status: CloudResolverStatus,
  val startedAtEpochMillis: Long,
  val completedAtEpochMillis: Long?,
  val providers: List<CloudCatalogResolverProviderReport>,
  val newModels: List<CloudResolverDiscovery>,
  val changes: List<CloudResolverChange>,
  val disappeared: List<CloudResolverChange>,
  val pendingResearch: List<CloudResolverResearchTask>,
)

data class CloudCatalogResolverProviderReport(
  val provider: CloudProvider,
  val status: CloudResolverStatus,
  val retrievalStatus: CloudResolverRetrievalStatus,
  val snapshotId: String?,
  val modelsExamined: Int,
  val unchangedModels: Int,
  val newModels: Int,
  val changedModels: Int,
  val disappearedModels: Int,
  val previousIdentityFingerprint: String?,
  val currentIdentityFingerprint: String?,
  val previousMetadataFingerprint: String?,
  val currentMetadataFingerprint: String?,
  val errorCode: String?,
  val errorMessage: String?,
)

/**
 * Resumable catalog resolver persisted atomically in the same Proto DataStore as the canonical
 * Registry. Network retrieval and parsing happen outside updateData; each provider's snapshot,
 * observations, discovery/change tasks, presence state, and checkpoint commit in one transaction.
 * Provider outcomes are independent and successful work is retained when another source fails.
 */
@Singleton
class CloudCatalogResolverRepository @Inject constructor(
  private val dataStore: DataStore<CloudModelRegistryData>,
  private val registry: CloudModelRegistryRepository,
  @javax.inject.Named("GeminiCloudCatalogResolver") private val gemini: CloudCatalogResolverSource,
  @javax.inject.Named("OpenRouterCloudCatalogResolver") private val openRouter: CloudCatalogResolverSource,
) {
  internal constructor(
    dataStore: DataStore<CloudModelRegistryData>,
    registry: CloudModelRegistryRepository,
    gemini: CloudCatalogResolverSource,
    openRouter: CloudCatalogResolverSource,
    clock: () -> Long,
  ) : this(dataStore, registry, gemini, openRouter) {
    testClock = clock
  }

  private var testClock: (() -> Long)? = null
  private fun now(): Long = testClock?.invoke() ?: System.currentTimeMillis()
  private val runMutex = Mutex()
  private val json = Json { explicitNulls = true; encodeDefaults = true }
  private val sources = listOf(gemini, openRouter)

  suspend fun runAll(): CloudCatalogResolverRunReport = startRun(sources)

  suspend fun runProvider(provider: CloudProvider): CloudCatalogResolverRunReport =
    startRun(listOf(sourceFor(provider)))

  /** Run the same durable checkpoint path but authenticate as the Picker. The consumer prepares
   * its catalog from the validated evidence before the Registry is allowed to commit it. */
  internal suspend fun runProviderForPicker(
    provider: CloudProvider,
    apiKey: String,
    prepareCatalog: (CloudCatalogFetchResult) -> Unit,
  ): CloudCatalogResolverRunReport = startRun(listOf(sourceFor(provider)), apiKey, prepareCatalog)

  private fun sourceFor(provider: CloudProvider): CloudCatalogResolverSource =
    sources.single { it.provider == provider }

  private suspend fun startRun(
    runSources: List<CloudCatalogResolverSource>,
    pickerApiKey: String? = null,
    prepareCatalog: (CloudCatalogFetchResult) -> Unit = {},
  ): CloudCatalogResolverRunReport = runMutex.withLock {
    registry.initialize()
    val id = UUID.randomUUID().toString()
    val now = System.currentTimeMillis()
    val run = CloudResolverRun.newBuilder()
      .setRunId(id)
      .setStartedAtEpochMillis(now)
      .setLastUpdatedAtEpochMillis(now)
      .setStatus(CloudResolverStatus.RUNNING.name)
      .setPickerAuthenticated(pickerApiKey != null)
      .addAllProviders(runSources.map { source ->
        CloudResolverProviderRun.newBuilder()
          .setProvider(source.provider.name)
          .setStatus(CloudResolverStatus.PENDING.name)
          .setRetrievalStatus(CloudResolverRetrievalStatus.PENDING.name)
          .setStartedAtEpochMillis(now)
          .setLastUpdatedAtEpochMillis(now)
          .build()
      })
      .build()
    dataStore.updateData { state ->
      requireInitialized(state)
      state.toBuilder().addResolverRuns(run).build()
    }
    executeRun(id, pickerApiKey, prepareCatalog)
  }

  /** Resume an existing run. Providers already checkpointed as complete are never fetched again. */
  suspend fun resume(runId: String): CloudCatalogResolverRunReport = runMutex.withLock {
    registry.initialize()
    executeRun(runId)
  }

  suspend fun getReport(runId: String): CloudCatalogResolverRunReport {
    val state = dataStore.data.first()
    requireInitialized(state)
    return report(state, state.resolverRunsList.singleOrNull { it.runId == runId }
      ?: throw NoSuchElementException("No resolver run $runId"))
  }

  suspend fun listReports(): List<CloudCatalogResolverRunReport> {
    val state = dataStore.data.first()
    requireInitialized(state)
    return state.resolverRunsList.sortedByDescending { it.startedAtEpochMillis }.map { report(state, it) }
  }

  /** Store researched evidence as a pending conclusion; Registry values remain untouched for review. */
  suspend fun completeResearch(
    taskId: String,
    resultJson: String,
    evidenceJson: String,
    unresolvedFieldsJson: String = "[]",
  ) {
    val result = Json.parseToJsonElement(resultJson)
    val evidence = Json.parseToJsonElement(evidenceJson)
    val unresolved = Json.parseToJsonElement(unresolvedFieldsJson)
    require(unresolved is JsonArray) { "unresolvedFieldsJson must be an array." }
    require(unresolved.all { it is JsonPrimitive && it.isString }) {
      "unresolvedFieldsJson must contain only field-name strings."
    }
    dataStore.updateData { state ->
      requireInitialized(state)
      val index = state.resolverResearchTasksList.indexOfFirst { it.taskId == taskId }
      if (index < 0) throw NoSuchElementException("No resolver research task $taskId")
      val old = state.resolverResearchTasksList[index]
      val unresolvedNames = unresolved.map { (it as JsonPrimitive).content }.toSet()
      require(unresolvedNames.all { it in old.fieldPathsList }) {
        "unresolvedFieldsJson contains fields outside this research task."
      }
      val updated = old.toBuilder()
        .setResultJson(json.encodeToString(JsonElement.serializer(), result))
        .setEvidenceJson(json.encodeToString(JsonElement.serializer(), evidence))
        .setUnresolvedFieldsJson(json.encodeToString(JsonElement.serializer(), unresolved))
        .setStatus(if (unresolved.isEmpty()) CloudResolverResearchStatus.COMPLETED.name else CloudResolverResearchStatus.PARTIALLY_COMPLETED.name)
        .setLastUpdatedAtEpochMillis(System.currentTimeMillis())
        .build()
      val builder = state.toBuilder().setResolverResearchTasks(index, updated)
      state.resolverDiscoveriesList.forEachIndexed { discoveryIndex, discovery ->
        if (discovery.researchTaskId == taskId) {
          builder.setResolverDiscoveries(discoveryIndex, discovery.toBuilder()
            .setResearchStatus(updated.status).build())
        }
      }
      state.resolverChangesList.forEachIndexed { changeIndex, change ->
        if (change.provider == old.provider && change.exactModelId == old.exactModelId &&
          change.snapshotId == old.snapshotId && change.fieldPath in old.fieldPathsList) {
          builder.setResolverChanges(changeIndex, change.toBuilder()
            .setResearchStatus(if (change.fieldPath in unresolvedNames) {
              CloudResolverResearchStatus.PARTIALLY_COMPLETED.name
            } else {
              CloudResolverResearchStatus.COMPLETED.name
            }).build())
        }
      }
      val updatedState = builder.build()
      val runIndex = updatedState.resolverRunsList.indexOfFirst { it.runId == old.runId }
      if (runIndex < 0) updatedState else {
        val run = updatedState.resolverRunsList[runIndex]
        updatedState.toBuilder().setResolverRuns(runIndex, run.toBuilder()
          .setReportJson(reportJson(updatedState, run)).build()).build()
      }
    }
  }

  private suspend fun executeRun(
    runId: String,
    pickerApiKey: String? = null,
    prepareCatalog: (CloudCatalogFetchResult) -> Unit = {},
  ): CloudCatalogResolverRunReport {
    var state = dataStore.data.first()
    requireInitialized(state)
    var run = state.resolverRunsList.singleOrNull { it.runId == runId }
      ?: throw NoSuchElementException("No resolver run $runId")
    check(run.providersCount > 0) { "Resolver run $runId has no provider checkpoints." }
    if (run.providersList.all { it.status == CloudResolverStatus.COMPLETED.name }) {
      if (run.status != CloudResolverStatus.COMPLETED.name || run.completedAtEpochMillis <= 0 || run.reportJson.isBlank()) {
        updateRunStatus(runId, CloudResolverStatus.COMPLETED)
        state = dataStore.data.first()
        run = state.resolverRunsList.single { it.runId == runId }
      }
      return report(state, run)
    }
    run.providersList.filter { it.status != CloudResolverStatus.COMPLETED.name }.forEach { providerRun ->
      val source = sources.singleOrNull { it.provider.name == providerRun.provider }
        ?: throw IllegalStateException("Unsupported resolver provider ${providerRun.provider}.")
      try {
        updateProvider(runId, source.provider) { it.toBuilder()
          .setStatus(CloudResolverStatus.RUNNING.name)
          .setRetrievalStatus(CloudResolverRetrievalStatus.RUNNING.name)
          .setLastUpdatedAtEpochMillis(System.currentTimeMillis()).build()
        }
        val fetched = if (run.pickerAuthenticated) source.retrieveForPicker(pickerApiKey) else source.retrieve()
        if (fetched.provider != source.provider) {
          throw CloudCatalogFetchException(source.provider, null, "INVALID_PROVIDER", "Catalog source returned a snapshot for a different provider.")
        }
        if (!fetched.isComplete) {
          throw CloudCatalogFetchException(source.provider, null, "INCOMPLETE_CATALOG", "Catalog source did not prove that the retrieved snapshot is complete.")
        }
        validateCompleteCatalog(source.provider, fetched.observations)
        if (run.pickerAuthenticated && pickerApiKey == null) fetched.toPickerCatalog()
        prepareCatalog(fetched)
        commitSuccessfulProvider(runId, fetched)
      } catch (cancelled: CancellationException) {
        withContext(NonCancellable) {
          updateProvider(runId, source.provider) {
            // Cancellation can arrive after the atomic checkpoint, before updateData returns.
            if (it.status == CloudResolverStatus.COMPLETED.name) return@updateProvider it
            it.toBuilder().setStatus(CloudResolverStatus.INTERRUPTED.name)
            .setRetrievalStatus(CloudResolverRetrievalStatus.PENDING.name)
            .setErrorCode("INTERRUPTED")
            .setErrorMessage("Catalog retrieval was interrupted; resume this provider to retry safely.")
            .setLastUpdatedAtEpochMillis(System.currentTimeMillis()).build()
          }
          updateRunStatus(runId, CloudResolverStatus.INTERRUPTED)
        }
        throw cancelled
      } catch (failure: Throwable) {
        if (failure is VirtualMachineError || failure is ThreadDeath || failure is LinkageError) throw failure
        val catalogFailure = failure as? CloudCatalogFetchException
        updateProvider(runId, source.provider) { old ->
          val unavailable = catalogFailure?.safeCode == "CREDENTIAL_UNAVAILABLE" || catalogFailure?.httpStatus in setOf(401, 403)
          old.toBuilder()
            .setStatus(if (unavailable) CloudResolverStatus.PROVIDER_UNAVAILABLE.name else CloudResolverStatus.FAILED.name)
            .setRetrievalStatus(if (unavailable) CloudResolverRetrievalStatus.PROVIDER_UNAVAILABLE.name else CloudResolverRetrievalStatus.FAILED.name)
            .setErrorCode(catalogFailure?.safeCode ?: "UNEXPECTED_ERROR")
            .setErrorMessage(catalogFailure?.message ?: "Catalog resolver failed (${failure::class.simpleName ?: "error"}).")
            .setLastUpdatedAtEpochMillis(System.currentTimeMillis()).build()
        }
      }
    }
    state = dataStore.data.first()
    run = state.resolverRunsList.single { it.runId == runId }
    val finalStatus = when {
      run.providersList.all { it.status == CloudResolverStatus.COMPLETED.name } -> CloudResolverStatus.COMPLETED
      run.providersList.any { it.status == CloudResolverStatus.COMPLETED.name } -> CloudResolverStatus.PARTIALLY_COMPLETED
      run.providersList.any { it.status == CloudResolverStatus.INTERRUPTED.name } -> CloudResolverStatus.INTERRUPTED
      run.providersList.all { it.status == CloudResolverStatus.PROVIDER_UNAVAILABLE.name } -> CloudResolverStatus.PROVIDER_UNAVAILABLE
      else -> CloudResolverStatus.FAILED
    }
    updateRunStatus(runId, finalStatus)
    state = dataStore.data.first()
    return report(state, state.resolverRunsList.single { it.runId == runId })
  }

  private suspend fun commitSuccessfulProvider(runId: String, fetched: CloudCatalogFetchResult) {
    val contentFingerprint = CloudCatalogFingerprint.snapshot(fetched.provider, fetched.rawResponsePages)
    val rawEnvelope = json.encodeToString(
      JsonObject.serializer(),
      buildJsonObject {
        put("pages", JsonArray(fetched.rawResponsePages.map(::JsonPrimitive)))
        put("provider", fetched.provider.name)
        put("retrieved_at_epoch_millis", fetched.retrievedAtEpochMillis)
      },
    ).toByteArray(Charsets.UTF_8)
    val compressed = ByteArrayOutputStream().use { output ->
      GZIPOutputStream(output).use { it.write(rawEnvelope) }
      output.toByteArray()
    }
    dataStore.updateData { original ->
      requireInitialized(original)
      val runIndex = original.resolverRunsList.indexOfFirst { it.runId == runId }
      if (runIndex < 0) throw NoSuchElementException("No resolver run $runId")
      val run = original.resolverRunsList[runIndex]
      val providerIndex = run.providersList.indexOfFirst { it.provider == fetched.provider.name }
      if (providerIndex < 0) throw IllegalStateException("Run $runId has no ${fetched.provider} state.")
      val previousRun = run.providersList[providerIndex]
      if (previousRun.status == CloudResolverStatus.COMPLETED.name) return@updateData original
      val priorSnapshot = latestSnapshot(original, fetched.provider)
      val existingSnapshot = original.resolverSnapshotsList.firstOrNull {
        it.provider == fetched.provider.name &&
          (if (it.contentFingerprint.isNotBlank()) it.contentFingerprint == contentFingerprint
           else legacySnapshotFingerprint(it) == contentFingerprint)
      }
      val snapshotId = existingSnapshot?.snapshotId ?: stableId("snapshot\u0000${fetched.provider.name}\u0000$contentFingerprint")
      val snapshotsById = original.resolverSnapshotsList.associateBy { it.snapshotId }
      val decodedSnapshots = mutableMapOf<String, Map<String, CloudCatalogObservation>>()
      fun observationsFrom(id: String): Map<String, CloudCatalogObservation> = decodedSnapshots.getOrPut(id) {
        snapshotsById[id]?.let(::observationsFromSnapshot).orEmpty()
      }
      val baseline = if (priorSnapshot != null) observationsFrom(priorSnapshot.snapshotId)
        else baselineObservations(original, fetched.provider)
      val priorIdentity = priorSnapshot?.identityFingerprint?.takeIf(String::isNotBlank)
        ?: CloudModelRegistrySnapshotFingerprint.sha256(baseline.keys.map { fetched.provider.name to it }.toSet())
      val priorMetadata = priorSnapshot?.metadataFingerprint?.takeIf(String::isNotBlank).orEmpty()
      val priorObservationVersions = original.resolverObservationVersionsList.associateBy {
        Triple(it.provider, it.exactModelId, it.observationFingerprint)
      }
      val newObservationVersions = mutableListOf<CloudResolverObservationVersion>()
      val observed = fetched.observations.associateBy { it.exactModelId }
      val oldDiscoveryIds = original.resolverDiscoveriesList
        .filter { it.provider == fetched.provider.name }.map { it.exactModelId }.toSet()
      val registryIds = original.recordsList.filter { it.provider == fetched.provider.name }.map { it.exactModelId }.toSet()
      val existingIds = registryIds + oldDiscoveryIds
      val newIds = observed.keys - existingIds
      val newChanges = mutableListOf<CloudResolverChange>()
      val discoveries = mutableListOf<CloudResolverDiscovery>()
      val research = mutableListOf<CloudResolverResearchTask>()
      val presence = original.resolverModelPresenceList.associateBy { it.provider to it.exactModelId }.toMutableMap()
      val priorPresence = presence.toMap()
      val timestamp = fetched.retrievedAtEpochMillis

      fetched.observations.forEach { observation ->
        val key = fetched.provider.name to observation.exactModelId
        val normalizedFields = observationFieldsForProvider(fetched.provider, observation.fields)
        val observationFingerprint = CloudCatalogFingerprint.model(fetched.provider, normalizedFields)
        val oldVersion = priorPresence[key]?.observationFingerprint?.let { fingerprint ->
          priorObservationVersions[Triple(key.first, key.second, fingerprint)]
        }
        val knownVersion = priorObservationVersions[Triple(key.first, key.second, observationFingerprint)]
        if (oldVersion?.observationFingerprint != observationFingerprint && knownVersion == null) {
          newObservationVersions += CloudResolverObservationVersion.newBuilder()
            .setProvider(key.first).setExactModelId(key.second)
            .setObservationFingerprint(observationFingerprint)
            .setFieldsJson(json.encodeToString(JsonElement.serializer(), normalizedFields))
            .setSourceSnapshotId(snapshotId).setFirstObservedAtEpochMillis(timestamp).build()
        }
        val oldPresence = presence[key]
        presence[key] = CloudResolverModelPresence.newBuilder()
          .setProvider(key.first).setExactModelId(key.second).setStatus(CloudResolverPresenceStatus.PRESENT.name)
          .setLastObservedAtEpochMillis(timestamp).setLastSuccessfulObservedAtEpochMillis(timestamp)
          .setLastSnapshotId(snapshotId).setLastSuccessfulSnapshotId(snapshotId).setLastRunId(runId)
          .setObservationFingerprint(observationFingerprint).build()
        if (oldPresence?.status == CloudResolverPresenceStatus.DISAPPEARED.name) {
          newChanges += change(
            runId, snapshotId, observation, "catalog_presence", JsonNull, JsonPrimitive("PRESENT"),
            false, true, "RETURNED", timestamp, documentation = false,
          )
          val taskId = stableId("research\u0000$runId\u0000${fetched.provider.name}\u0000${observation.exactModelId}\u0000PRESENCE_RETURNED")
          research += task(taskId, fetched.provider, observation.exactModelId, "PRESENCE", listOf("catalog_presence"), runId, snapshotId, timestamp)
        }
      }

      newIds.sorted().forEach { modelId ->
        val item = observed.getValue(modelId)
        val available = observationFieldsForProvider(fetched.provider, item.fields).keys.sorted()
        val required = requiredResearchFields(fetched.provider)
        val missing = required - available.toSet()
        val taskId = stableId("research\u0000${fetched.provider.name}\u0000$modelId\u0000FULL")
        discoveries += CloudResolverDiscovery.newBuilder()
          .setDiscoveryId(stableId("discovery\u0000${fetched.provider.name}\u0000$modelId"))
          .setProvider(fetched.provider.name).setExactModelId(modelId)
          .setDiscoveredAtEpochMillis(timestamp).setRunId(runId).setSnapshotId(snapshotId)
          .setSourceUrl(item.sourceUrl).setRawMetadataJson(item.rawModelJson)
          .setAvailableFieldsJson(json.encodeToString(JsonElement.serializer(), JsonArray(available.map(::JsonPrimitive))))
          .setMissingFieldsJson(json.encodeToString(JsonElement.serializer(), JsonArray(missing.sorted().map(::JsonPrimitive))))
          .setResearchStatus(CloudResolverResearchStatus.PENDING.name)
          .setReviewStatus("PENDING_REVIEW").setResearchTaskId(taskId).build()
        research += task(taskId, fetched.provider, modelId, "FULL", required.toList(), runId, snapshotId, timestamp)
      }

      var changedModelCount = 0
      var unchangedModelCount = 0
      observed.toSortedMap().forEach { (modelId, current) ->
        if (modelId in newIds) return@forEach
        val oldSnapshotId = priorPresence[fetched.provider.name to modelId]?.lastSuccessfulSnapshotId
        val previousVersion = priorPresence[fetched.provider.name to modelId]?.observationFingerprint?.let { fingerprint ->
          priorObservationVersions[Triple(fetched.provider.name, modelId, fingerprint)]
        }
        val old = previousVersion?.let { version ->
          val fields = runCatching { Json.parseToJsonElement(version.fieldsJson) as JsonObject }.getOrNull()
          val versionSnapshot = snapshotsById[version.sourceSnapshotId]
          val raw = observationsFrom(version.sourceSnapshotId)[modelId]?.rawModelJson
            ?: baseline[modelId]?.rawModelJson ?: "{}"
          fields?.let { CloudCatalogObservation(fetched.provider, modelId, versionSnapshot?.sourceUrl ?: fetched.sourceUrl, raw, it) }
        } ?: baseline[modelId]
          ?: oldSnapshotId?.let { observationsFrom(it)[modelId] }
          ?: registryProjection(original, fetched.provider, modelId)
        if (old == null) {
          unchangedModelCount++
          return@forEach
        }
        val currentFields = observationFieldsForProvider(fetched.provider, current.fields)
        val oldFields = if (priorSnapshot == null) initialComparableFields(fetched.provider, old.fields) else old.fields
        val keys = (oldFields.keys + if (priorSnapshot == null) emptySet() else currentFields.keys).toSortedSet()
        val changedFields = mutableListOf<String>()
        keys.forEach { field ->
          val hadOld = field in oldFields
          val hasNew = field in currentFields
          val oldValue = oldFields[field]
          val newValue = currentFields[field]
          if (hadOld != hasNew || (hadOld && CloudCatalogFingerprint.canonical(oldValue!!) != CloudCatalogFingerprint.canonical(newValue!!))) {
            val kind = when {
              !hadOld -> "NEWLY_AVAILABLE"
              !hasNew -> "NO_LONGER_SUPPLIED"
              else -> "CHANGED"
            }
            val isDocumentation = field.contains("documentation", true) || field.contains("url", true)
            newChanges += change(runId, snapshotId, current, field, oldValue, newValue, hadOld, hasNew, kind, timestamp, isDocumentation)
            changedFields += field
          }
        }
        if (changedFields.isEmpty()) {
          unchangedModelCount++
        } else {
          changedModelCount++
          val taskId = stableId("research\u0000$runId\u0000${fetched.provider.name}\u0000$modelId\u0000${changedFields.sorted().joinToString("\u0000")}")
          if (original.resolverResearchTasksList.none { it.taskId == taskId }) {
            research += task(taskId, fetched.provider, modelId, "TARGETED", changedFields, runId, snapshotId, timestamp)
          }
        }
      }

      val disappearedIds = (registryIds + oldDiscoveryIds + presence.keys.filter { it.first == fetched.provider.name }.map { it.second }) - observed.keys
      var disappearedCount = 0
      disappearedIds.sorted().forEach { modelId ->
        val key = fetched.provider.name to modelId
        val previous = presence[key]
        val newlyDisappeared = previous?.status != CloudResolverPresenceStatus.DISAPPEARED.name
        if (newlyDisappeared) {
          val previousObserved = previous?.lastSuccessfulObservedAtEpochMillis
            ?: original.recordsList.firstOrNull { it.provider == key.first && it.exactModelId == modelId }?.catalogCapturedAtEpochMillis
            ?: 0L
          val lastSuccessfulSnapshotId = previous?.lastSuccessfulSnapshotId
          val previousVersion = previous?.observationFingerprint?.let { fingerprint ->
            priorObservationVersions[Triple(key.first, key.second, fingerprint)]
          }
          val previousRaw = previousVersion?.let { version ->
            runCatching { Json.parseToJsonElement(version.fieldsJson) as JsonObject }.getOrNull()
          } ?: baseline[modelId]?.fields
            ?: lastSuccessfulSnapshotId?.let { observationsFrom(it)[modelId]?.fields }
            ?: registryProjection(original, fetched.provider, modelId)?.fields
          newChanges += CloudResolverChange.newBuilder()
            .setEventId(stableId("presence\u0000${key.first}\u0000$modelId\u0000$runId\u0000DISAPPEARED"))
            .setRunId(runId).setSnapshotId(snapshotId).setProvider(key.first).setExactModelId(modelId)
            .setFieldPath("catalog_presence").setPreviousValueJson("\"PRESENT\"")
            .setObservedValueJson("\"DISAPPEARED\"").setPreviousValuePresent(true).setObservedValuePresent(true)
            .setObservationKind("DISAPPEARED").setSourceUrl(fetched.sourceUrl).setObservedAtEpochMillis(timestamp)
            .setResearchStatus(CloudResolverResearchStatus.PENDING.name).setReviewStatus("PENDING_REVIEW")
            .setEvidenceJson(json.encodeToString(JsonElement.serializer(), buildJsonObject {
              put("last_successful_observation_epoch_millis", previousObserved)
              put("previous_metadata", previousRaw ?: JsonNull)
            })).setConfidence("HIGH").build()
          disappearedCount++
        }
        val registryRecord = original.recordsList.firstOrNull { it.provider == key.first && it.exactModelId == modelId }
        presence[key] = CloudResolverModelPresence.newBuilder()
          .setProvider(key.first).setExactModelId(modelId).setStatus(CloudResolverPresenceStatus.DISAPPEARED.name)
          .setLastObservedAtEpochMillis(timestamp)
          .setLastSuccessfulObservedAtEpochMillis(previous?.lastSuccessfulObservedAtEpochMillis ?: registryRecord?.catalogCapturedAtEpochMillis ?: 0L)
          .setLastSnapshotId(snapshotId).setLastSuccessfulSnapshotId(previous?.lastSuccessfulSnapshotId ?: "")
          .setLastRunId(runId).setObservationFingerprint(previous?.observationFingerprint ?: "").build()
        if (newlyDisappeared) {
          val taskId = stableId("research\u0000$runId\u0000${fetched.provider.name}\u0000$modelId\u0000PRESENCE_DISAPPEARED")
          research += task(taskId, fetched.provider, modelId, "PRESENCE", listOf("catalog_presence"), runId, snapshotId, timestamp)
        }
      }

      val newSnapshot = if (existingSnapshot != null) existingSnapshot else CloudResolverCatalogSnapshot.newBuilder()
        .setSnapshotId(snapshotId).setRunId(runId).setProvider(fetched.provider.name).setSourceUrl(fetched.sourceUrl)
        .setRetrievedAtEpochMillis(timestamp).setIdentityFingerprint(fetched.identityFingerprint)
        .setMetadataFingerprint(fetched.metadataFingerprint).setRawSnapshotGzip(ByteString.copyFrom(compressed))
        .setModelCount(fetched.observations.size).setContentFingerprint(contentFingerprint)
        .setObservationsJson("")
        .build()
      val addSnapshot = existingSnapshot == null
      val dedupedChanges = newChanges.filter { candidate -> original.resolverChangesList.none { it.eventId == candidate.eventId } }
      val dedupedDiscoveries = discoveries.filter { candidate -> original.resolverDiscoveriesList.none { it.discoveryId == candidate.discoveryId } }
      val dedupedResearch = research.filter { candidate -> original.resolverResearchTasksList.none { it.taskId == candidate.taskId } }
      val manifestId = stableId("manifest\u0000$runId\u0000${fetched.provider.name}")
      val manifest = if (original.resolverChangeManifestsList.any { it.manifestId == manifestId }) {
        null
      } else {
        createChangeManifest(
          manifestId = manifestId,
          runId = runId,
          provider = fetched.provider,
          timestamp = timestamp,
          discoveries = dedupedDiscoveries,
          changes = dedupedChanges,
          research = dedupedResearch,
        )
      }
      val providerResult = previousRun.toBuilder()
        .setStatus(CloudResolverStatus.COMPLETED.name).setRetrievalStatus(CloudResolverRetrievalStatus.SUCCEEDED.name)
        .setSnapshotId(snapshotId).setModelsExamined(observed.size).setUnchangedModels(unchangedModelCount)
        .setNewModels(newIds.size).setChangedModels(changedModelCount).setDisappearedModels(disappearedCount)
        .setPreviousIdentityFingerprint(priorIdentity).setCurrentIdentityFingerprint(fetched.identityFingerprint)
        .setPreviousMetadataFingerprint(priorMetadata).setCurrentMetadataFingerprint(fetched.metadataFingerprint)
        .setErrorCode("").setErrorMessage("").setLastUpdatedAtEpochMillis(timestamp)
        .setLastSuccessfulCheckpointEpochMillis(timestamp).build()
      val updatedRun = run.toBuilder().setProviders(providerIndex, providerResult)
        .setLastUpdatedAtEpochMillis(timestamp).build()
      val observationVersions = original.resolverObservationVersionsList.toMutableList()
      newObservationVersions.forEach { version ->
        if (observationVersions.none {
            it.provider == version.provider && it.exactModelId == version.exactModelId &&
              it.observationFingerprint == version.observationFingerprint
          }) observationVersions += version
      }
      original.toBuilder()
        .setResolverRuns(runIndex, updatedRun)
        .also { builder -> if (addSnapshot) builder.addResolverSnapshots(newSnapshot) }
        .clearResolverObservationVersions().addAllResolverObservationVersions(observationVersions)
        .addAllResolverDiscoveries(dedupedDiscoveries)
        .addAllResolverChanges(dedupedChanges)
        .clearResolverModelPresence().addAllResolverModelPresence(presence.values.sortedWith(compareBy({ it.provider }, { it.exactModelId })))
        .addAllResolverResearchTasks(dedupedResearch)
        .also { builder -> if (manifest != null) builder.addResolverChangeManifests(manifest) }
        .build()
    }
  }

  private fun createChangeManifest(
    manifestId: String,
    runId: String,
    provider: CloudProvider,
    timestamp: Long,
    discoveries: List<CloudResolverDiscovery>,
    changes: List<CloudResolverChange>,
    research: List<CloudResolverResearchTask>,
  ): CloudResolverChangeManifest? {
    val discoveriesByModel = discoveries.associateBy { it.exactModelId }
    val changesByModel = changes.groupBy { it.exactModelId }
    val researchByModel = research.groupBy { it.exactModelId }
    val modelIds = (discoveriesByModel.keys + changesByModel.keys).toSortedSet()
    val entries = modelIds.mapNotNull { modelId ->
      val modelChanges = changesByModel[modelId].orEmpty()
      val discovery = discoveriesByModel[modelId]
      val category = when {
        discovery != null -> "ADDED"
        modelChanges.any { it.observationKind == "DISAPPEARED" } -> "DISAPPEARED"
        modelChanges.any { it.observationKind == "RETURNED" } -> "REAPPEARED"
        modelChanges.any { !it.documentationChange } -> "CHANGED"
        else -> return@mapNotNull null
      }
      val tasks = researchByModel[modelId].orEmpty()
      val unresolvedFields = buildSet {
        discovery?.let { raw ->
          runCatching { Json.parseToJsonElement(raw.missingFieldsJson) as JsonArray }
            .getOrNull()?.forEach { (it as? JsonPrimitive)?.content?.let(::add) }
        }
        tasks.forEach { task ->
          runCatching { Json.parseToJsonElement(task.unresolvedFieldsJson) as JsonArray }
            .getOrNull()?.forEach { (it as? JsonPrimitive)?.content?.let(::add) }
          if (task.status == CloudResolverResearchStatus.PENDING.name) addAll(task.fieldPathsList)
        }
      }
      val eventIds = modelChanges.map { it.eventId }.sorted()
      CloudResolverManifestModelChange.newBuilder()
        .setCategory(category)
        .setProvider(provider.name)
        .setExactModelId(modelId)
        .setSnapshotId(discovery?.snapshotId ?: modelChanges.firstOrNull()?.snapshotId.orEmpty())
        .setObservedAtEpochMillis(discovery?.discoveredAtEpochMillis ?: modelChanges.maxOfOrNull { it.observedAtEpochMillis } ?: timestamp)
        .addAllChangeEventIds(eventIds)
        .setDiscoveryId(discovery?.discoveryId.orEmpty())
        .setUnresolvedFieldsJson(json.encodeToString(JsonElement.serializer(), JsonArray(unresolvedFields.sorted().map(::JsonPrimitive))))
        .setSourceReferencesJson(json.encodeToString(JsonElement.serializer(), JsonArray(buildList {
          discovery?.sourceUrl?.takeIf(String::isNotBlank)?.let(::add)
          modelChanges.map { it.sourceUrl }.filter(String::isNotBlank).distinct().forEach(::add)
        }.map(::JsonPrimitive))))
        .build()
    }
    if (entries.isEmpty()) return null
    return CloudResolverChangeManifest.newBuilder()
      .setManifestId(manifestId)
      .setRunId(runId)
      .setProvider(provider.name)
      .setCreatedAtEpochMillis(timestamp)
      .addAllModelChanges(entries)
      .build()
  }

  private fun baselineObservations(
    state: CloudModelRegistryData,
    provider: CloudProvider,
  ): Map<String, CloudCatalogObservation> {
    val snapshot = state.providerCatalogsList.singleOrNull { it.provider == provider.name } ?: return emptyMap()
    val root = runCatching { Json.parseToJsonElement(snapshot.rawSnapshotJson) as JsonObject }.getOrNull() ?: return emptyMap()
    val models = root["models"] as? JsonArray ?: return emptyMap()
    return models.mapNotNull { item ->
      val model = item as? JsonObject ?: return@mapNotNull null
      val id = model.string("id") ?: return@mapNotNull null
      val fields = registryCatalogFields(provider, model)
      id to CloudCatalogObservation(provider, id, snapshot.source, model.toString(), fields)
    }.toMap()
  }

  private fun registryProjection(state: CloudModelRegistryData, provider: CloudProvider, modelId: String): CloudCatalogObservation? {
    val record = state.recordsList.firstOrNull { it.provider == provider.name && it.exactModelId == modelId } ?: return null
    val source = state.providerCatalogsList.firstOrNull { it.provider == provider.name }?.source.orEmpty()
    val raw = runCatching { Json.parseToJsonElement(record.originalProviderObjectJson) as JsonObject }.getOrNull() ?: return null
    return CloudCatalogObservation(provider, modelId, source, record.originalProviderObjectJson, registryCatalogFields(provider, raw))
  }

  private fun registryCatalogFields(provider: CloudProvider, raw: JsonObject): JsonObject = when (provider) {
    CloudProvider.GEMINI_DEVELOPER -> buildJsonObject {
      raw["displayName"]?.let { put("displayName", it) }
      raw["description"]?.let { put("description", it) }
      raw["capabilities"]?.jsonObjectOrNull()?.get("contextWindowTokens")?.takeUnless { it == JsonNull }?.let { put("inputTokenLimit", it) }
      raw["capabilities"]?.jsonObjectOrNull()?.get("maxOutputTokens")?.takeUnless { it == JsonNull }?.let { put("outputTokenLimit", it) }
      raw["supportedGenerationMethods"]?.let { put("supportedGenerationMethods", sortedArray(it)) }
      raw["generationMethodsReported"]?.let { put("generationMethodsReported", it) }
    }
    CloudProvider.OPENROUTER -> buildJsonObject {
      raw["displayName"]?.let { put("displayName", it) }
      raw["description"]?.let { put("description", it) }
      raw["providerAttribution"]?.let { put("providerAttribution", it) }
      val capabilities = raw["capabilities"]?.jsonObjectOrNull()
      capabilities?.get("inputModalities")?.let { put("input_modalities", lowercaseArray(it)) }
      capabilities?.get("outputModalities")?.let { put("output_modalities", lowercaseArray(it)) }
      capabilities?.get("contextWindowTokens")?.takeUnless { it == JsonNull }?.let { put("context_length", it) }
      capabilities?.get("maxOutputTokens")?.takeUnless { it == JsonNull }?.let { put("max_completion_tokens", it) }
      val pricing = raw["pricing"]?.jsonObjectOrNull()
      if (pricing != null) {
        val sourceDetails = (pricing["sourceDetailsJson"] as? JsonPrimitive)?.contentOrNull
        val sourcePricing = sourceDetails?.let { rawJson ->
          runCatching { Json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
        }
        if (sourcePricing != null) {
          // The complete raw OpenRouter pricing object includes modality-specific rates and is
          // normalized with the same units as live catalog observations.
          put("pricing", normalizeOpenRouterPricing(sourcePricing))
        } else {
          // Backward compatibility for Registry records written before sourceDetailsJson existed.
          put("pricing", buildJsonObject {
            pricing["inputUsdPerMillionTokens"]?.let { value ->
              if (value == JsonNull) put("prompt", JsonNull)
              else value.toString().toBigDecimalOrNull()?.let { put("prompt", JsonPrimitive(it.stripTrailingZeros())) }
            }
            pricing["outputUsdPerMillionTokens"]?.let { value ->
              if (value == JsonNull) put("completion", JsonNull)
              else value.toString().toBigDecimalOrNull()?.let { put("completion", JsonPrimitive(it.stripTrailingZeros())) }
            }
          })
        }
      }
    }
  }

  private fun initialComparableFields(provider: CloudProvider, fields: JsonObject): JsonObject = when (provider) {
    CloudProvider.GEMINI_DEVELOPER -> buildJsonObject {
      fields["displayName"]?.let { put("displayName", it) }
      fields["description"]?.let { put("description", it) }
      fields["inputTokenLimit"]?.let { put("inputTokenLimit", it) }
      fields["outputTokenLimit"]?.let { put("outputTokenLimit", it) }
      if (fields["generationMethodsReported"]?.toString() == "true") {
        fields["supportedGenerationMethods"]?.let { put("supportedGenerationMethods", it) }
      }
    }
    CloudProvider.OPENROUTER -> buildJsonObject {
      fields["displayName"]?.let { put("displayName", it) }
      fields["description"]?.let { put("description", it) }
      fields["providerAttribution"]?.let { put("providerAttribution", it) }
      fields["input_modalities"]?.let { put("input_modalities", lowercaseArray(it)) }
      fields["output_modalities"]?.let { put("output_modalities", lowercaseArray(it)) }
      fields["context_length"]?.let { put("context_length", it) }
      fields["max_completion_tokens"]?.let { put("max_completion_tokens", it) }
      fields["pricing"]?.jsonObjectOrNull()?.let { pricing ->
        // Preserve every provider pricing dimension, not only prompt/completion token rates.
        put("pricing", JsonObject(pricing.mapValues { (_, value) -> normalizeSeedDecimal(value) }))
      }
    }
  }

  /** Seed pricing originated in binary floating-point JSON; discard representational noise only
   * during its one-time bridge to the provider's exact decimal-per-token response. */
  private fun normalizeSeedDecimal(value: JsonElement): JsonElement =
    value.toString().toBigDecimalOrNull()?.round(java.math.MathContext(15, java.math.RoundingMode.HALF_UP))
      ?.stripTrailingZeros()?.let(::JsonPrimitive) ?: value

  private fun observationFieldsForProvider(provider: CloudProvider, fields: JsonObject): JsonObject = when (provider) {
    CloudProvider.GEMINI_DEVELOPER -> fields
    CloudProvider.OPENROUTER -> buildJsonObject {
      fields["displayName"]?.let { put("displayName", it) }
      fields["description"]?.let { put("description", it) }
      fields["providerAttribution"]?.let { put("providerAttribution", it) }
      fields["input_modalities"]?.let { put("input_modalities", lowercaseArray(it)) }
      fields["output_modalities"]?.let { put("output_modalities", lowercaseArray(it)) }
      fields["context_length"]?.let { put("context_length", it) }
      fields["max_completion_tokens"]?.let { put("max_completion_tokens", it) }
      fields["pricing"]?.let { put("pricing", it) }
      fields["supported_parameters"]?.let { put("supported_parameters", sortedArray(it)) }
      fields["endpoints"]?.let { put("endpoints", sortedArray(it)) }
      fields["per_request_limits"]?.let { put("per_request_limits", it) }
      fields["expiration_date"]?.let { put("expiration_date", it) }
      fields["canonical_slug"]?.let { put("canonical_slug", it) }
      fields["hugging_face_id"]?.let { put("hugging_face_id", it) }
      fields["created"]?.let { put("created", it) }
      fields["description_url"]?.let { put("description_url", it) }
      fields["url"]?.let { put("url", it) }
    }
  }

  private fun legacySnapshotFingerprint(snapshot: CloudResolverCatalogSnapshot): String? = runCatching {
    val envelope = GZIPInputStream(snapshot.rawSnapshotGzip.newInput()).bufferedReader(Charsets.UTF_8).use { it.readText() }
    val pages = (Json.parseToJsonElement(envelope) as? JsonObject)?.get("pages") as? JsonArray ?: return@runCatching null
    CloudCatalogFingerprint.snapshot(CloudProvider.valueOf(snapshot.provider), pages.mapNotNull { (it as? JsonPrimitive)?.content })
  }.getOrNull()

  private fun observationsFromSnapshot(
    snapshot: CloudResolverCatalogSnapshot,
  ): Map<String, CloudCatalogObservation> = runCatching {
    val provider = CloudProvider.valueOf(snapshot.provider)
    val legacy = snapshot.observationsJson.takeIf(String::isNotBlank)?.let { rawJson ->
      val root = Json.parseToJsonElement(rawJson) as JsonArray
      root.mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val id = item.string("id") ?: return@mapNotNull null
        val fields = item["fields"] as? JsonObject ?: return@mapNotNull null
        val raw = item["raw_model"]?.toString() ?: "{}"
        id to CloudCatalogObservation(provider, id, snapshot.sourceUrl, raw, observationFieldsForProvider(provider, fields))
      }.toMap()
    }
    if (legacy != null) return@runCatching legacy
    val envelope = GZIPInputStream(snapshot.rawSnapshotGzip.newInput()).bufferedReader(Charsets.UTF_8).use { it.readText() }
    val pages = (Json.parseToJsonElement(envelope) as? JsonObject)?.get("pages") as? JsonArray ?: return@runCatching emptyMap()
    val models = pages.flatMap { page ->
      val root = Json.parseToJsonElement((page as? JsonPrimitive)?.content ?: return@flatMap emptyList()) as? JsonObject ?: return@flatMap emptyList()
      when (provider) {
        CloudProvider.GEMINI_DEVELOPER -> (root["models"] as? JsonArray).orEmpty().toList()
        CloudProvider.OPENROUTER -> (root["data"] as? JsonArray).orEmpty().toList()
      }
    }
    models.mapNotNull { element ->
      val model = element as? JsonObject ?: return@mapNotNull null
      val id = when (provider) {
        CloudProvider.GEMINI_DEVELOPER -> model.string("name")?.removePrefix("models/")
        CloudProvider.OPENROUTER -> model.string("id")
      }?.takeIf(String::isNotBlank) ?: return@mapNotNull null
      val fields = model["fixture_fields"] as? JsonObject ?: when (provider) {
        CloudProvider.GEMINI_DEVELOPER -> geminiMeaningfulFields(model)
        CloudProvider.OPENROUTER -> openRouterMeaningfulFields(model)
      }
      id to CloudCatalogObservation(provider, id, snapshot.sourceUrl, model.toString(), observationFieldsForProvider(provider, fields))
    }.toMap()
  }.getOrDefault(emptyMap())

  private fun latestSnapshot(state: CloudModelRegistryData, provider: CloudProvider): CloudResolverCatalogSnapshot? {
    val latestSuccessful = state.resolverRunsList.withIndex().asSequence()
      .flatMap { (runIndex, run) -> run.providersList.asSequence()
        .filter { it.provider == provider.name }
        .map { Triple(runIndex, it.lastSuccessfulCheckpointEpochMillis, it.snapshotId) }
      }
      .filter { (_, checkpoint, snapshotId) -> checkpoint > 0 && snapshotId.isNotBlank() }
      .maxWithOrNull(compareBy<Triple<Int, Long, String>> { it.second }.thenBy { it.first })
      ?.third ?: return state.resolverSnapshotsList.lastOrNull { it.provider == provider.name }
    return state.resolverSnapshotsList.singleOrNull { it.snapshotId == latestSuccessful }
  }

  private fun change(
    runId: String,
    snapshotId: String,
    observation: CloudCatalogObservation,
    field: String,
    previous: JsonElement?,
    observed: JsonElement?,
    previousPresent: Boolean,
    observedPresent: Boolean,
    kind: String,
    timestamp: Long,
    documentation: Boolean,
  ): CloudResolverChange = CloudResolverChange.newBuilder()
    .setEventId(stableId("change\u0000$runId\u0000${observation.provider.name}\u0000${observation.exactModelId}\u0000$field\u0000${previousPresent}\u0000${previous?.let(CloudCatalogFingerprint::canonical)}\u0000${observedPresent}\u0000${observed?.let(CloudCatalogFingerprint::canonical)}"))
    .setRunId(runId).setSnapshotId(snapshotId).setProvider(observation.provider.name).setExactModelId(observation.exactModelId)
    .setFieldPath(field).setPreviousValueJson(previous?.let { json.encodeToString(JsonElement.serializer(), it) } ?: "")
    .setObservedValueJson(observed?.let { json.encodeToString(JsonElement.serializer(), it) } ?: "")
    .setPreviousValuePresent(previousPresent).setObservedValuePresent(observedPresent).setObservationKind(kind)
    .setSourceUrl(observation.sourceUrl).setObservedAtEpochMillis(timestamp)
    .setResearchStatus("PENDING_TARGETED_RESEARCH").setReviewStatus("PENDING_REVIEW")
    .setDocumentationChange(documentation)
    .setEvidenceJson(json.encodeToString(JsonElement.serializer(), buildJsonObject {
      put("source_url", observation.sourceUrl)
      put("raw_model", runCatching { Json.parseToJsonElement(observation.rawModelJson) }.getOrNull() ?: JsonNull)
    })).setConfidence("PROVIDER_CATALOG_OBSERVATION").build()

  private fun task(
    id: String, provider: CloudProvider, modelId: String, scope: String, fields: List<String>,
    runId: String, snapshotId: String, timestamp: Long,
  ): CloudResolverResearchTask = CloudResolverResearchTask.newBuilder()
    .setTaskId(id).setProvider(provider.name).setExactModelId(modelId).setScope(scope)
    .addAllFieldPaths(fields.distinct().sorted()).setStatus(CloudResolverResearchStatus.PENDING.name)
    .setCreatedAtEpochMillis(timestamp).setLastUpdatedAtEpochMillis(timestamp)
    .setRunId(runId).setSnapshotId(snapshotId).setUnresolvedFieldsJson("[]").build()

  private fun requiredResearchFields(provider: CloudProvider): Set<String> = when (provider) {
    CloudProvider.GEMINI_DEVELOPER -> setOf(
      "displayName", "description", "inputTokenLimit", "outputTokenLimit", "supportedGenerationMethods",
      "capabilitySourceUrl", "availabilitySourceUrl",
    )
    CloudProvider.OPENROUTER -> setOf(
      "displayName", "description", "providerAttribution", "input_modalities", "output_modalities",
      "context_length", "max_completion_tokens", "pricing", "supported_parameters", "endpoints",
      "per_request_limits", "expiration_date", "canonical_slug", "hugging_face_id", "created", "description_url", "url",
    )
  }

  private suspend fun updateProvider(runId: String, provider: CloudProvider, transform: (CloudResolverProviderRun) -> CloudResolverProviderRun) {
    dataStore.updateData { state ->
      val runIndex = state.resolverRunsList.indexOfFirst { it.runId == runId }
      if (runIndex < 0) throw NoSuchElementException("No resolver run $runId")
      val run = state.resolverRunsList[runIndex]
      val providerIndex = run.providersList.indexOfFirst { it.provider == provider.name }
      if (providerIndex < 0) throw IllegalStateException("Run $runId has no $provider state.")
      state.toBuilder().setResolverRuns(runIndex, run.toBuilder().setProviders(providerIndex, transform(run.providersList[providerIndex])).build()).build()
    }
  }

  /**
   * PARTIALLY_COMPLETED records a resumable attempt timestamp. A later transition to COMPLETED
   * replaces it with the time all provider checkpoints succeeded; repeated finalization is stable.
   */
  private suspend fun updateRunStatus(runId: String, status: CloudResolverStatus) {
    dataStore.updateData { state ->
      val index = state.resolverRunsList.indexOfFirst { it.runId == runId }
      if (index < 0) throw NoSuchElementException("No resolver run $runId")
      val old = state.resolverRunsList[index]
      val now = now()
      val isTerminal = status in setOf(CloudResolverStatus.COMPLETED, CloudResolverStatus.PARTIALLY_COMPLETED, CloudResolverStatus.FAILED, CloudResolverStatus.PROVIDER_UNAVAILABLE)
      val completedAt = if (status == CloudResolverStatus.COMPLETED && old.status != CloudResolverStatus.COMPLETED.name) {
        now
      } else {
        old.completedAtEpochMillis.takeIf { it > 0 } ?: if (isTerminal) now else 0L
      }
      val reportRun = old.toBuilder().setStatus(status.name).setCompletedAtEpochMillis(completedAt).build()
      val updated = reportRun.toBuilder().setLastUpdatedAtEpochMillis(now)
        .setReportJson(reportJson(state, reportRun))
        .build()
      val finalized = state.toBuilder().setResolverRuns(index, updated).build()
      if (status in setOf(
          CloudResolverStatus.COMPLETED,
          CloudResolverStatus.PARTIALLY_COMPLETED,
          CloudResolverStatus.INTERRUPTED,
          CloudResolverStatus.FAILED,
          CloudResolverStatus.PROVIDER_UNAVAILABLE,
        )
      ) {
        retainResolverHistory(finalized, runId)
      } else finalized
    }
  }

  private fun report(state: CloudModelRegistryData, run: CloudResolverRun): CloudCatalogResolverRunReport =
    CloudCatalogResolverRunReport(
      run.runId, enumOr(run.status, CloudResolverStatus.FAILED), run.startedAtEpochMillis,
      run.completedAtEpochMillis.takeIf { it > 0 }, run.providersList.map(::providerReport),
      state.resolverDiscoveriesList.filter { it.runId == run.runId },
      state.resolverChangesList.filter { it.runId == run.runId },
      state.resolverChangesList.filter { it.runId == run.runId && it.observationKind == "DISAPPEARED" },
      state.resolverResearchTasksList.filter { it.runId == run.runId && it.status != CloudResolverResearchStatus.COMPLETED.name },
    )

  private fun reportJson(state: CloudModelRegistryData, run: CloudResolverRun): String = runCatching {
    json.encodeToString(JsonElement.serializer(), buildJsonObject {
      put("run_id", run.runId); put("status", run.status)
      put("started_at_epoch_millis", run.startedAtEpochMillis)
      put("completed_at_epoch_millis", run.completedAtEpochMillis.takeIf { it > 0 } ?: 0L)
      put("providers", buildJsonArray { run.providersList.forEach { provider -> add(buildJsonObject {
        put("provider", provider.provider); put("status", provider.status); put("retrieval_status", provider.retrievalStatus)
        put("snapshot_id", provider.snapshotId); put("models_examined", provider.modelsExamined)
        put("unchanged_models", provider.unchangedModels); put("new_models", provider.newModels)
        put("changed_models", provider.changedModels); put("disappeared_models", provider.disappearedModels)
        put("previous_identity_fingerprint", provider.previousIdentityFingerprint)
        put("current_identity_fingerprint", provider.currentIdentityFingerprint)
        put("previous_metadata_fingerprint", provider.previousMetadataFingerprint)
        put("current_metadata_fingerprint", provider.currentMetadataFingerprint)
        put("error_code", provider.errorCode); put("error_message", provider.errorMessage)
      }) } })
      put("new_model_count", state.resolverDiscoveriesList.count { it.runId == run.runId })
      put("changed_field_count", state.resolverChangesList.count { it.runId == run.runId && !it.documentationChange })
      put("documentation_change_count", state.resolverChangesList.count { it.runId == run.runId && it.documentationChange })
      put("disappeared_model_count", run.providersList.sumOf { it.disappearedModels })
      put("pending_research_count", state.resolverResearchTasksList.count { it.runId == run.runId && it.status != CloudResolverResearchStatus.COMPLETED.name })
    })
  }.getOrDefault("{}")

  private fun providerReport(run: CloudResolverProviderRun) = CloudCatalogResolverProviderReport(
    enumOr(run.provider, CloudProvider.GEMINI_DEVELOPER), enumOr(run.status, CloudResolverStatus.FAILED),
    enumOr(run.retrievalStatus, CloudResolverRetrievalStatus.FAILED), run.snapshotId.takeIf(String::isNotBlank),
    run.modelsExamined, run.unchangedModels, run.newModels, run.changedModels, run.disappearedModels,
    run.previousIdentityFingerprint.takeIf(String::isNotBlank), run.currentIdentityFingerprint.takeIf(String::isNotBlank),
    run.previousMetadataFingerprint.takeIf(String::isNotBlank), run.currentMetadataFingerprint.takeIf(String::isNotBlank),
    run.errorCode.takeIf(String::isNotBlank), run.errorMessage.takeIf(String::isNotBlank),
  )

  private fun requireInitialized(state: CloudModelRegistryData) {
    if (!state.migrationComplete || state.schemaVersion != CloudModelRegistryRepository.CURRENT_SCHEMA_VERSION) {
      throw IllegalStateException("Cloud Model Registry is not initialized; call initialize() first.")
    }
  }

  private fun stableId(value: String): String = sha256(value)
  private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
  private fun <T : Enum<T>> enumOr(value: String, fallback: T): T =
    fallback::class.java.enumConstants?.firstOrNull { it.name == value } ?: fallback
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.content
private fun JsonElement.jsonObjectOrNull(): JsonObject? = this as? JsonObject
private fun sortedArray(element: JsonElement): JsonElement = if (element is JsonArray) {
  JsonArray(element.sortedBy { CloudCatalogFingerprint.canonical(it) })
} else element
private fun lowercaseArray(element: JsonElement): JsonElement = if (element is JsonArray) {
  JsonArray(element.map { item ->
    if (item is JsonPrimitive && item.isString) JsonPrimitive(item.content.lowercase()) else item
  }.sortedBy { CloudCatalogFingerprint.canonical(it) })
} else element

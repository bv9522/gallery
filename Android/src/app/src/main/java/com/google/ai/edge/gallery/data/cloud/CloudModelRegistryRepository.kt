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

import android.content.Context
import androidx.datastore.core.DataStore
import com.google.ai.edge.gallery.proto.CloudModelRegistryData
import com.google.ai.edge.gallery.proto.CloudRegistryExperienceDecision
import com.google.ai.edge.gallery.proto.CloudRegistryHistoryEvent
import com.google.ai.edge.gallery.proto.CloudRegistryModelRecord
import com.google.ai.edge.gallery.proto.CloudRegistryProviderCatalog
import com.google.ai.edge.gallery.proto.CloudRegistryProposedChange
import com.google.ai.edge.gallery.proto.CloudRegistryReviewCase
import com.google.ai.edge.gallery.proto.copy
import com.google.protobuf.ByteString
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

// Shared by repository instances, not merely callers of one injected singleton.
private val cloudRegistryProcessMigrationMutex = Mutex()

/** Versioned canonical record shape stored durably outside the Cloud picker DTO. */
data class CloudRegistryModel(
  val stableRecordId: String,
  val provider: CloudProvider,
  val exactModelId: String,
  val developerAttribution: String,
  val displayName: String,
  val family: String,
  val modelSeries: String,
  val modelType: String,
  val primaryTask: String,
  val inputModalities: List<String>,
  val outputModalities: List<String>,
  val contextWindowTokens: Long?,
  val maximumOutputTokens: Long?,
  val streamingSupport: String,
  val functionCallingSupport: String,
  val structuredOutputSupport: String,
  val apiSurfacesJson: String,
  val pricingJson: String,
  val availabilityState: String,
  val availabilityQualification: String,
  val lifecycleJson: String,
  val confidence: String,
  val ambiguityReviewNote: String,
  val reviewStatus: String,
  /** Exact record-level source string as present in the provider snapshot, including formatting. */
  val originalProviderObjectJson: String,
  /** Exact full master inventory CSV row, serialized as JSON. */
  val inventoryFieldsJson: String,
  /** Exact full enrichment CSV row, serialized as JSON (includes raw source JSON and evidence). */
  val enrichmentFieldsJson: String,
  val fieldEvidenceJson: String,
  val researchEvidenceUrlsJson: String,
  val catalogSource: String,
  val catalogCapturedAtEpochMillis: Long,
  val lastSeenAtEpochMillis: Long,
  val catalogVersion: String,
  val catalogFingerprintSha256: String,
  val galleryAdapterCompatibility: String,
  val galleryAdapterVersion: String,
  val galleryAdapterEvidence: String,
  val experienceDecisions: List<CloudRegistryDecision>,
  val catalogListingState: String,
  val apiAccessState: String,
)

data class CloudRegistryDecision(val experience: String, val decision: String, val evidence: String)

data class CloudRegistryReviewItem(
  val queue: String,
  val provider: CloudProvider,
  val exactModelId: String,
  val stableRecordId: String,
  val reviewReason: String,
  val originalRowJson: String,
  val sourceArtifact: String,
)

data class CloudRegistryProposal(
  val provider: CloudProvider,
  val exactModelId: String,
  val experience: String,
  val inheritedDecision: String,
  val proposedDecision: String,
  val rationale: String,
  val sourceArtifact: String,
  val status: String,
)

data class CloudRegistryOverview(
  val schemaVersion: Int,
  val baselineCommit: String,
  val records: List<CloudRegistryModel>,
  val reviewCases: List<CloudRegistryReviewItem>,
  val historyEvents: Int,
  val proposals: List<CloudRegistryProposal>,
  val sourceArtifactCount: Int,
)

data class CloudRegistryMigrationResult(
  val migratedNow: Boolean,
  val schemaVersion: Int,
  val records: Int,
  val geminiRecords: Int,
  val openRouterRecords: Int,
  val inheritedExperienceDecisions: Int,
  val originalReviewCases: Int,
  val enrichmentReviewCases: Int,
  val proposals: Int,
)

/** Counts before/after a deliberate baseline rebuild; historical evidence is retained. */
data class CloudRegistryRebuildResult(
  val previousRecords: Int,
  val rebuiltRecords: Int,
  val preservedHistoryEvents: Int,
  val preservedResolverRuns: Int,
  val preservedResolverSnapshots: Int,
  val preservedResolverDiscoveries: Int,
  val preservedResolverChanges: Int,
  val preservedResolverManifests: Int,
)

class CloudRegistryIntegrityException(message: String) : IllegalStateException(message)

/** Source abstraction for the bundled Registry seed, allowing deterministic migration failures in tests. */
fun interface CloudModelRegistrySeedSource {
  fun openSeed(): InputStream
}

@Singleton
class AssetCloudModelRegistrySeedSource @Inject constructor(
  @dagger.hilt.android.qualifiers.ApplicationContext private val context: Context,
) : CloudModelRegistrySeedSource {
  override fun openSeed(): InputStream = context.assets.open("cloud_model_registry_seed.bin")
}

/**
 * Canonical metadata/data layer for Cloud models. The record key is (provider, exactModelId).
 * Writes use Proto DataStore atomic updateData; seed conversion and validation finish before commit.
 *
 * Application startup invokes [initialize] asynchronously. Callers that need Registry data must
 * await [initialize] as their readiness barrier: reads before successful initialization fail rather
 * than returning an empty or partial baseline. Initialization errors are propagated to direct
 * callers; the application startup coroutine logs them and leaves the Registry unavailable.
 */
@Singleton
class CloudModelRegistryRepository @Inject constructor(
  private val dataStore: DataStore<CloudModelRegistryData>,
  private val seedSource: CloudModelRegistrySeedSource,
) {
  // Repository instances can share one DataStore. Serialize seed migration process-wide so
  // concurrent first-use callers cannot each decode the multi-megabyte seed into the small app heap.
  private val migrationMutex = cloudRegistryProcessMigrationMutex
  // Deep validation parses the full Registry and source archive. Run it once per repository
  // instance; ordinary resolver refreshes must not repeat that allocation-heavy scan.
  private var validatedCurrentStateInProcess = false
  private val gson = GsonBuilder().serializeNulls().create()

  /**
   * Validate the existing Registry or atomically migrate the bundled baseline. Application
   * startup launches this in the background; Registry consumers must await it before reading.
   * Errors are not swallowed here, so direct callers can report or retry failed initialization.
   */
  suspend fun initialize(): CloudRegistryMigrationResult = migrationMutex.withLock {
    val state = dataStore.data.first()
    if (state.migrationComplete && state.schemaVersion == CURRENT_SCHEMA_VERSION) {
      validateRegistryProto(state)
      validatedCurrentStateInProcess = true
      return@withLock state.toMigrationResult(migratedNow = false)
    }
    if (state.migrationComplete && state.schemaVersion == PREVIOUS_SCHEMA_VERSION) {
      validateRegistryProto(state)
      val upgraded = dataStore.updateData { current ->
        if (!current.migrationComplete || current.schemaVersion != PREVIOUS_SCHEMA_VERSION) {
          throw CloudRegistryIntegrityException("Registry changed during schema migration; refusing to overwrite newer state.")
        }
        current.toBuilder().setSchemaVersion(CURRENT_SCHEMA_VERSION).build()
      }
      validateRegistryProto(upgraded)
      validatedCurrentStateInProcess = true
      return@withLock upgraded.toMigrationResult(migratedNow = false)
    }
    if (state.migrationComplete && state.schemaVersion > CURRENT_SCHEMA_VERSION) {
      throw CloudRegistryIntegrityException(
        "Registry schema ${state.schemaVersion} is newer than supported schema $CURRENT_SCHEMA_VERSION; refusing downgrade."
      )
    }
    if (state.migrationComplete && state.schemaVersion < CURRENT_SCHEMA_VERSION) {
      throw CloudRegistryIntegrityException(
        "No forward migration is defined from Registry schema ${state.schemaVersion} to $CURRENT_SCHEMA_VERSION; preserving existing data."
      )
    }
    if (state != CloudModelRegistryData.getDefaultInstance()) {
      throw CloudRegistryIntegrityException("Found non-empty unversioned Registry data; refusing to overwrite it.")
    }
    val imported = loadAndValidateSeed()
    // Validate after the large decoded seed JSON has left loadAndValidateSeed's scope.
    validateRegistryProto(imported)
    val now = System.currentTimeMillis()
    val complete = imported.copy {
      schemaVersion = CURRENT_SCHEMA_VERSION
      migrationId = BASELINE_MIGRATION_ID
      baselineCommit = BASELINE_COMMIT
      installedAtEpochMillis = now
      migrationComplete = true
    }
    // Recheck inside the atomic update: another repository instance may have changed the state
    // while the seed was being validated. Never replace data that appeared after the first read.
    var migratedNow = false
    val committed = dataStore.updateData { current ->
      migratedNow = false
      when {
        current == CloudModelRegistryData.getDefaultInstance() -> {
          migratedNow = true
          complete
        }
        current.migrationComplete && current.schemaVersion == CURRENT_SCHEMA_VERSION -> {
          validateRegistryProto(current)
          current
        }
        current.migrationComplete && current.schemaVersion > CURRENT_SCHEMA_VERSION ->
          throw CloudRegistryIntegrityException(
            "Registry schema ${current.schemaVersion} is newer than supported schema $CURRENT_SCHEMA_VERSION; refusing downgrade."
          )
        current.migrationComplete ->
          throw CloudRegistryIntegrityException(
            "No forward migration is defined from Registry schema ${current.schemaVersion} to $CURRENT_SCHEMA_VERSION; preserving existing data."
          )
        else ->
          throw CloudRegistryIntegrityException("Found non-empty unversioned Registry data; refusing to overwrite it.")
      }
    }
    validatedCurrentStateInProcess = true
    committed.toMigrationResult(migratedNow = migratedNow)
  }

  /**
   * Await the startup integrity check without repeating the full Registry scan on every resolver
   * refresh. Explicit initialize() calls always perform deep validation.
   */
  suspend fun awaitInitialized(): CloudRegistryMigrationResult {
    val state = dataStore.data.first()
    if (validatedCurrentStateInProcess &&
      state.migrationComplete &&
      state.schemaVersion == CURRENT_SCHEMA_VERSION
    ) {
      requireInitialized(state)
      return state.toMigrationResult(migratedNow = false)
    }
    return initialize()
  }

  /**
   * Restore the validated bundled canonical baseline without deleting accumulated evidence.
   *
   * The canonical record/review/proposal layer is intentionally reset to the reviewed seed.
   * Append-only field history and all resolver runs, compressed snapshots, discoveries, changes,
   * presence, research, observation versions, and change manifests remain untouched. API
   * credentials and provider catalog caches live elsewhere and are never modified here.
   * Callers refresh configured providers after this atomic baseline replacement.
   */
  suspend fun rebuildFromBundledBaseline(): CloudRegistryRebuildResult = migrationMutex.withLock {
      // Rebuild is also the recovery path for a validly versioned store whose canonical records
      // have become inconsistent. Do not run initialize()/validateRegistryProto(current) here:
      // those checks would reject the very state this explicit reset is meant to repair.
      val seed = loadAndValidateSeed()
      // Validate after the large decoded seed JSON has left loadAndValidateSeed's scope.
      validateRegistryProto(seed)
      var result: CloudRegistryRebuildResult? = null
      val committed = dataStore.updateData { current ->
        when {
          current == CloudModelRegistryData.getDefaultInstance() -> Unit
          current.migrationComplete && current.schemaVersion in setOf(PREVIOUS_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION) -> Unit
          current.migrationComplete && current.schemaVersion > CURRENT_SCHEMA_VERSION ->
            throw CloudRegistryIntegrityException(
              "Registry schema ${current.schemaVersion} is newer than supported schema $CURRENT_SCHEMA_VERSION; refusing rebuild downgrade."
            )
          current.migrationComplete ->
            throw CloudRegistryIntegrityException(
              "No rebuild migration is defined from Registry schema ${current.schemaVersion}; preserving existing data."
            )
          else ->
            throw CloudRegistryIntegrityException("Found non-empty unversioned Registry data; refusing to overwrite it.")
        }
        val rebuilt = rebuildCloudRegistryState(current, seed, System.currentTimeMillis())
        validateRegistryProto(rebuilt)
        result = CloudRegistryRebuildResult(
          previousRecords = current.recordsCount,
          rebuiltRecords = rebuilt.recordsCount,
          preservedHistoryEvents = rebuilt.historyCount,
          preservedResolverRuns = rebuilt.resolverRunsCount,
          preservedResolverSnapshots = rebuilt.resolverSnapshotsCount,
          preservedResolverDiscoveries = rebuilt.resolverDiscoveriesCount,
          preservedResolverChanges = rebuilt.resolverChangesCount,
          preservedResolverManifests = rebuilt.resolverChangeManifestsCount,
        )
        rebuilt
      }
      checkNotNull(result).also {
        validateRegistryProto(committed)
        validatedCurrentStateInProcess = true
      }
  }

  suspend fun overview(): CloudRegistryOverview {
    val state = dataStore.data.first()
    requireInitialized(state)
    return CloudRegistryOverview(
      schemaVersion = state.schemaVersion,
      baselineCommit = state.baselineCommit,
      records = state.recordsList.map { it.toDomain() },
      reviewCases = state.reviewCasesList.map { it.toDomain() },
      historyEvents = state.historyCount,
      proposals = state.proposedChangesList.map { it.toDomain() },
      sourceArtifactCount = runCatching {
        val manifest = JSONObject(state.sourceArtifactsManifestJson)
        manifest.length()
      }.getOrDefault(0),
    )
  }

  suspend fun find(provider: CloudProvider, exactModelId: String): CloudRegistryModel? {
    require(exactModelId.isNotBlank())
    val state = dataStore.data.first()
    requireInitialized(state)
    return state.recordsList.firstOrNull { it.provider == provider.name && it.exactModelId == exactModelId }
      ?.toDomain()
  }

  /** Projection input is derived from canonical records and presence without copying them durably. */
  internal suspend fun pickerProjectionInputs(): List<CloudRegistryRecordInput> {
    val state = dataStore.data.first()
    requireInitialized(state)
    return cloudRegistryProjectionInputs(state)
  }

  /** Recent summaries are tiny references into existing immutable resolver evidence. */
  suspend fun recentPickerManifests(): List<CloudPickerChangeManifest> {
    val state = dataStore.data.first()
    requireInitialized(state)
    val changes = state.resolverChangesList.associateBy { it.eventId }
    return state.resolverChangeManifestsList.asSequence()
      .map { it.toPickerManifest(changes) }
      .filter { it.isMeaningful }
      .sortedByDescending { it.createdAtEpochMillis }
      .take(10)
      .toList()
  }

  suspend fun dismissPickerManifest(manifestId: String): CloudPickerChangeManifest =
    updatePickerManifest(manifestId, acknowledge = false)

  suspend fun acknowledgePickerManifest(manifestId: String): CloudPickerChangeManifest =
    updatePickerManifest(manifestId, acknowledge = true)

  private suspend fun updatePickerManifest(manifestId: String, acknowledge: Boolean): CloudPickerChangeManifest {
    require(manifestId.isNotBlank())
    val committed = dataStore.updateData { state ->
      requireInitialized(state)
      val index = state.resolverChangeManifestsList.indexOfFirst { it.manifestId == manifestId }
      if (index < 0) throw NoSuchElementException("No resolver change manifest $manifestId")
      val old = state.resolverChangeManifestsList[index]
      if (old.acknowledgedAtEpochMillis > 0L || (!acknowledge && old.dismissedAtEpochMillis > 0L)) {
        return@updateData state
      }
      val now = System.currentTimeMillis()
      val updated = old.toBuilder()
        .setDismissedAtEpochMillis(if (!acknowledge && old.dismissedAtEpochMillis == 0L) now else old.dismissedAtEpochMillis)
        .setAcknowledgedAtEpochMillis(if (acknowledge) now else old.acknowledgedAtEpochMillis)
        .build()
      state.toBuilder().setResolverChangeManifests(index, updated).build()
    }
    return committed.resolverChangeManifestsList.single { it.manifestId == manifestId }
      .toPickerManifest(committed.resolverChangesList.associateBy { it.eventId })
  }

  /**
   * Append-only field history; the accepted current value is changed in the same atomic write.
   * Nullable token counts accept only positive JSON integers or JSON null (to clear the value).
   */
  suspend fun recordFieldChange(
    provider: CloudProvider,
    exactModelId: String,
    fieldPath: String,
    newValueJson: String,
    sourceReferencesJson: String,
    reason: String,
    changedAtEpochMillis: Long = System.currentTimeMillis(),
  ) {
    require(exactModelId.isNotBlank() && fieldPath.isNotBlank() && reason.isNotBlank())
    JsonParser.parseString(newValueJson)
    JsonParser.parseString(sourceReferencesJson)
    val normalizedValueJson = if (fieldPath in NUMERIC_FIELD_PATHS) {
      normalizeNullablePositiveLongJson(fieldPath, newValueJson)
    } else {
      newValueJson
    }
    dataStore.updateData { state ->
      requireInitialized(state)
      val index = state.recordsList.indexOfFirst { it.provider == provider.name && it.exactModelId == exactModelId }
      if (index < 0) throw NoSuchElementException("No registry record $provider/$exactModelId")
      val old = state.recordsList[index]
      val previous = currentFieldJson(old, fieldPath)
      if (previous == normalizedValueJson) return@updateData state
      val event = CloudRegistryHistoryEvent.newBuilder()
        .setEventId(UUID.randomUUID().toString())
        .setStableRecordId(old.stableRecordId)
        .setProvider(provider.name)
        .setExactModelId(exactModelId)
        .setChangedAtEpochMillis(changedAtEpochMillis)
        .setFieldPath(fieldPath)
        .setPreviousValueJson(previous)
        .setCurrentValueJson(normalizedValueJson)
        .setSourceReferencesJson(sourceReferencesJson)
        .setReason(reason)
        .build()
      val updated = updateField(old, fieldPath, normalizedValueJson)
      state.toBuilder().setRecords(index, updated).addHistory(event).build()
    }
  }

  private suspend fun loadAndValidateSeed(): CloudModelRegistryData {
    var rawSeed = seedSource.openSeed().use(::gzipToString)
    val root = JSONObject(rawSeed)
    // JSONObject owns the parsed values; release the full decompressed JSON before Base64 allocations.
    rawSeed = ""
    if (root.optInt("seed_schema_version") != SEED_SCHEMA_VERSION) {
      throw CloudRegistryIntegrityException("Unsupported registry seed schema.")
    }
    if (root.optString("baseline_commit") != BASELINE_COMMIT) {
      throw CloudRegistryIntegrityException("Unexpected source baseline commit in registry seed.")
    }
    val providersJson = root.getJSONObject("providers")
    if (providersJson.length() != CloudProvider.entries.size ||
      providersJson.keys().asSequence().toSet() != CloudProvider.entries.map { it.name }.toSet()) {
      throw CloudRegistryIntegrityException("Seed provider metadata must contain exactly the supported provider identities.")
    }
    val providerCatalogs = CloudProvider.entries.map { provider ->
      val source = providersJson.getJSONObject(provider.name)
      val rawSnapshot = source.getString("raw_snapshot_json")
      val snapshot = JSONObject(rawSnapshot)
      val snapshotModels = snapshot.getJSONArray("models")
      val snapshotIds = (0 until snapshotModels.length()).map { snapshotModels.getJSONObject(it).getString("id") }
      val snapshotIdentity = snapshotIds.map { provider.name to it }.toSet()
      val inventoryIds = root.getJSONArray("inventory_records").toJsonRows()
        .filter { it.required("provider") == provider.name }
        .map { it.required("canonical_model_id") }.toSet()
      if (snapshot.optLong("fetchedAtEpochMillis") != source.getLong("captured_at_epoch_millis") ||
        snapshotIds.size != snapshotIds.toSet().size || snapshotIds.toSet() != inventoryIds ||
        CloudModelRegistrySnapshotFingerprint.sha256(snapshotIdentity) != source.getString("snapshot_identity_sha256") ||
        inventoryIds.isEmpty()) {
        throw CloudRegistryIntegrityException("Raw provider catalog snapshot identity mismatch for ${provider.name}.")
      }
      CloudRegistryProviderCatalog.newBuilder()
        .setProvider(provider.name)
        .setSource(source.getString("catalog_source"))
        .setSnapshotFile(source.getString("snapshot_file"))
        .setSnapshotIdentity(source.getString("snapshot_identity_sha256"))
        .setCatalogVersion(source.getString("catalog_version"))
        .setCapturedAtEpochMillis(source.getLong("captured_at_epoch_millis"))
        .setLastSeenAtEpochMillis(source.getLong("captured_at_epoch_millis"))
        .setRawSnapshotJson(rawSnapshot)
        .build()
    }
    val inventoryRows = root.getJSONArray("inventory_records").toJsonRows()
    val enrichmentRows = root.getJSONArray("enrichment_records").toJsonRows()
    if (inventoryRows.any { it.required("provider") !in CloudProvider.entries.map(CloudProvider::name) } ||
      enrichmentRows.any { it.required("source_provider") !in CloudProvider.entries.map(CloudProvider::name) }) {
      throw CloudRegistryIntegrityException("Seed contains an unsupported provider boundary.")
    }
    val inventory = inventoryRows.associateBy { row -> row.required("provider") to row.required("canonical_model_id") }
    val enrichment = enrichmentRows.associateBy { row -> row.required("source_provider") to row.required("canonical_model_id") }
    if (inventoryRows.size != inventory.size || enrichmentRows.size != enrichment.size) {
      throw CloudRegistryIntegrityException("Seed contains duplicate exact provider/model identities.")
    }
    if (inventory.size != enrichment.size || inventory.keys != enrichment.keys) {
      throw CloudRegistryIntegrityException("Seed inventory/enrichment exact provider/model membership does not match.")
    }
    CloudProvider.entries.forEach { provider ->
      val providerIdentities = inventory.keys.filter { it.first == provider.name }.toSet()
      val catalogIds = JSONObject(providersJson.getJSONObject(provider.name).getString("raw_snapshot_json"))
        .getJSONArray("models").let { models -> (0 until models.length()).map { models.getJSONObject(it).getString("id") }.toSet() }
      if (providerIdentities.isEmpty() || providerIdentities.map { it.second }.toSet() != catalogIds ||
        CloudModelRegistrySnapshotFingerprint.sha256(providerIdentities) !=
          providersJson.getJSONObject(provider.name).getString("snapshot_identity_sha256")) {
        throw CloudRegistryIntegrityException("Seed exact provider/model identities do not match the provider snapshot for ${provider.name}.")
      }
    }
    var archiveBase64 = root.getString("source_artifacts_archive_gzip_base64")
    root.remove("source_artifacts_archive_gzip_base64")
    val archiveBytes = android.util.Base64.decode(archiveBase64, android.util.Base64.DEFAULT)
    archiveBase64 = ""
    val expectedArtifacts = listOf(
      "docs/CLOUD_MODEL_MASTER_INVENTORY.md", "docs/CLOUD_MODEL_MASTER_INVENTORY.csv",
      "docs/CLOUD_MODEL_MASTER_INVENTORY_REVIEW.md", "docs/CLOUD_MODEL_METADATA_ENRICHMENT.md",
      "docs/CLOUD_MODEL_METADATA_ENRICHMENT.csv", "docs/CLOUD_MODEL_METADATA_ENRICHMENT_REVIEW.md",
      "docs/CLOUD_MODEL_METADATA_ENRICHMENT_CHANGELOG.md", "docs/CLOUD_MODEL_METADATA_RECONCILIATION.md",
    )
    val manifest = JSONObject()
    val extractedArtifacts = GZIPInputStream(ByteArrayInputStream(archiveBytes)).use(::readFullyUtf8)
    val archiveObject = JSONObject(extractedArtifacts)
    val archiveKeys = archiveObject.keys().asSequence().toSet()
    if (archiveKeys != expectedArtifacts.toSet()) {
      throw CloudRegistryIntegrityException("The seed archive must contain exactly the eight scoped research artifacts.")
    }
    val expectedArtifactDigests = root.getJSONObject("source_artifact_sha256_normalized_lf")
    expectedArtifacts.forEach { path ->
      val bytes = android.util.Base64.decode(archiveObject.getString(path), android.util.Base64.DEFAULT)
      val normalizedBytes = bytes.toString(Charsets.UTF_8).replace("\r\n", "\n").toByteArray(Charsets.UTF_8)
      val digest = java.security.MessageDigest.getInstance("SHA-256").digest(normalizedBytes)
        .joinToString("") { "%02x".format(it) }
      val expectedSha = EXPECTED_ARTIFACT_SHA256_NORMALIZED_LF[path]
      if (expectedSha == null || expectedArtifactDigests.optString(path) != expectedSha || digest != expectedSha) {
        throw CloudRegistryIntegrityException("Research artifact digest mismatch: $path")
      }
    }
    expectedArtifacts.forEach { path ->
      val bytes = android.util.Base64.decode(archiveObject.getString(path), android.util.Base64.DEFAULT)
      val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }
      manifest.put(path, JSONObject().put("sha256", digest).put("bytes", bytes.size))
    }
    // Index each provider snapshot once. Re-parsing and rescanning the complete 810-model
    // OpenRouter snapshot for every Registry record made first-run migration quadratic.
    val snapshotModelsByProvider = CloudProvider.entries.associate { provider ->
      val snapshotModels = JSONObject(
        providersJson.getJSONObject(provider.name).getString("raw_snapshot_json")
      ).getJSONArray("models")
      provider.name to (0 until snapshotModels.length()).associate { index ->
        val model = snapshotModels.getJSONObject(index)
        model.getString("id") to model
      }
    }
    val records = inventory.keys.sortedWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second }).map { key ->
      val inv = inventory.getValue(key)
      val enr = enrichment.getValue(key)
      val originalRawJson = enr.required("original_snapshot_json")
      val rawObject = JSONObject(originalRawJson)
      val matchingSnapshotModel = snapshotModelsByProvider[key.first]?.get(key.second)
      if (rawObject.optString("id") != key.second || matchingSnapshotModel == null ||
        JsonParser.parseString(originalRawJson) != JsonParser.parseString(matchingSnapshotModel.toString())) {
        throw CloudRegistryIntegrityException("Raw provider object mismatch at ${key.first}/${key.second}.")
      }
      validateInheritedDecisions(inv, enr, key)
      createRecord(key, inv, enr, originalRawJson, providersJson)
    }
    if (records.any { it.experienceDecisionsCount != EXPERIENCE_FIELDS.size }) {
      throw CloudRegistryIntegrityException("Each record must preserve all inherited experience decisions.")
    }
    val originalReviewRows = inventoryRows.filter { it["review_notes"].asStringOrEmpty().isNotBlank() }
    val enrichmentReviewRows = enrichmentRows.filter { it["ambiguity_review_note"].asStringOrEmpty().isNotBlank() }
    if (originalReviewRows.size != inventoryRows.count { it["review_notes"].asStringOrEmpty().isNotBlank() } ||
      enrichmentReviewRows.size != enrichmentRows.count { it["ambiguity_review_note"].asStringOrEmpty().isNotBlank() }) {
      throw CloudRegistryIntegrityException("Review queues do not match source artifact review rows.")
    }
    val reviewCases = buildList {
      originalReviewRows.forEach { row ->
        val key = row.required("provider") to row.required("canonical_model_id")
        add(CloudRegistryReviewCase.newBuilder()
          .setQueue("ORIGINAL_HUMAN_REVIEW")
          .setProvider(key.first).setExactModelId(key.second)
          .setStableRecordId(stableRecordId(key.first, key.second))
          .setReviewReason(row.required("review_notes"))
          .setOriginalRowJson(gson.toJson(row)).setSourceArtifact("docs/CLOUD_MODEL_MASTER_INVENTORY.csv").build())
      }
      enrichmentReviewRows.forEach { row ->
        val key = row.required("source_provider") to row.required("canonical_model_id")
        add(CloudRegistryReviewCase.newBuilder()
          .setQueue("ENRICHMENT_UNRESOLVED_FIELDS")
          .setProvider(key.first).setExactModelId(key.second)
          .setStableRecordId(stableRecordId(key.first, key.second))
          .setReviewReason(row.required("ambiguity_review_note"))
          .setOriginalRowJson(gson.toJson(row)).setSourceArtifact("docs/CLOUD_MODEL_METADATA_ENRICHMENT.csv").build())
      }
    }
    val proposals = extractProposals(enrichmentRows)
    val state = CloudModelRegistryData.newBuilder()
      .setSchemaVersion(CURRENT_SCHEMA_VERSION)
      .setMigrationId(BASELINE_MIGRATION_ID)
      .setBaselineCommit(BASELINE_COMMIT)
      .setInstalledAtEpochMillis(System.currentTimeMillis())
      .addAllProviderCatalogs(providerCatalogs)
      .addAllRecords(records)
      .addAllReviewCases(reviewCases)
      .addAllProposedChanges(proposals)
      .setSourceArtifactsArchiveGzip(ByteString.copyFrom(archiveBytes))
      .setSourceArtifactsManifestJson(manifest.toString())
      .build()
    return state
  }

  private fun createRecord(
    key: Pair<String, String>, inventory: Map<String, Any?>, enrichment: Map<String, Any?>,
    rawJson: String, providers: JSONObject,
  ): CloudRegistryModelRecord {
    val provider = CloudProvider.valueOf(key.first)
    val providerInfo = providers.getJSONObject(provider.name)
    val capturedAt = providerInfo.getLong("captured_at_epoch_millis")
    val decisionsJson = JSONObject(enrichment.required("eligibility_decisions"))
    if (decisionsJson.length() != EXPERIENCE_FIELDS.size ||
      decisionsJson.keys().asSequence().toSet() != EXPERIENCE_FIELDS.map { it.first }.toSet()) {
      throw CloudRegistryIntegrityException("Experience decision set mismatch at ${key.first}/${key.second}")
    }
    val decisions = EXPERIENCE_FIELDS.map { (label, inventoryField, evidenceField) ->
      CloudRegistryExperienceDecision.newBuilder()
        .setExperience(label)
        .setDecision(inventory.required(inventoryField))
        .setEvidence(inventory.required(evidenceField))
        .also {
          val carried = decisionsJson.getJSONObject(label)
          if (carried.getString("decision") != inventory.required(inventoryField) ||
            carried.getString("evidence") != inventory.required(evidenceField)) {
            throw CloudRegistryIntegrityException("Experience evidence mismatch at ${key.first}/${key.second} $label")
          }
        }.build()
    }
    val apiMethodsJson = enrichment.required("api_methods").ifBlank { "{}" }
    val apiParamsJson = enrichment.required("supported_parameters").ifBlank {
      if (provider == CloudProvider.OPENROUTER) "[]" else "{}"
    }
    val fingerprint = catalogRecordFingerprint(key.first, rawJson)
    val apiJson = JSONObject().put("api_methods", parseJsonValue(apiMethodsJson))
      .put("supported_parameters", parseJsonValue(apiParamsJson)).toString()
    val pricing = JSONObject(enrichment.required("pricing_details")).toString()
    val availability = JSONObject(enrichment.required("availability_research")).toString()
    val fieldEvidence = enrichment.required("field_evidence_json")
    val urls = enrichment.required("evidence_urls")
    val inventoryJson = gson.toJson(inventory)
    val enrichmentJson = gson.toJson(enrichment)
    return CloudRegistryModelRecord.newBuilder()
      .setStableRecordId(stableRecordId(key.first, key.second))
      .setProvider(key.first).setExactModelId(key.second)
      .setDeveloperAttribution(inventory["provider_attribution"].asStringOrEmpty())
      .setDisplayName(inventory.required("display_name"))
      .setFamily(inventory["cached_model_family"].asStringOrEmpty())
      .setModelSeries(inventory.required("model_series"))
      .setModelType(inventory.required("model_type"))
      .setPrimaryTask(enrichment.required("proposed_primary_task_type"))
      .addAllInputModalities(jsonStringList(inventory.required("input_modalities")))
      .addAllOutputModalities(jsonStringList(inventory.required("output_modalities")))
      .applyOptionalLong("context_window_tokens", inventory.required("context_window_tokens"))
      .applyOptionalLong("maximum_output_tokens", inventory.required("maximum_output_tokens"))
      .setStreamingSupport(inventory.required("streaming"))
      .setFunctionCallingSupport(inventory.required("function_calling"))
      .setStructuredOutputSupport(inventory.required("structured_output"))
      .setApiSurfacesJson(apiJson)
      .setPricingJson(pricing)
      .setAvailabilityState(inventory.required("availability"))
      .setAvailabilityQualification(inventory.required("availability_qualification"))
      .setLifecycleJson(availability)
      .setConfidence(enrichment.required("research_confidence"))
      .setAmbiguityReviewNote(enrichment.required("ambiguity_review_note"))
      .setReviewStatus(if (enrichment.required("ambiguity_review_note").isNotBlank()) "REVIEW_REQUIRED" else "NO_UNRESOLVED_REVIEW_NOTE")
      .setOriginalProviderObjectJson(rawJson)
      .setInventoryFieldsJson(inventoryJson)
      .setEnrichmentFieldsJson(enrichmentJson)
      .setFieldEvidenceJson(fieldEvidence)
      .setResearchEvidenceUrlsJson(urls)
      .setCatalogSource(providerInfo.getString("catalog_source"))
      .setCatalogCapturedAtEpochMillis(capturedAt)
      .setLastSeenAtEpochMillis(capturedAt)
      .setCatalogVersion(providerInfo.getString("catalog_version"))
      .setCatalogFingerprintSha256(fingerprint)
      .setGalleryAdapterCompatibility("NOT_TESTED")
      .setGalleryAdapterVersion("gallery-adapter-baseline:d0fedf3111968b920b9335b46f5efa1d27ca763d")
      .setGalleryAdapterEvidence("Not evaluated per model during Post 1; no model invocation performed.")
      .addAllExperienceDecisions(decisions)
      .setCatalogListingState("PRESENT_IN_RESEARCH_BASELINE")
      .setApiAccessState("NOT_TESTED_ACCOUNT_ACCESS")
      .build()
  }

  private fun extractProposals(rows: List<Map<String, Any?>>): List<CloudRegistryProposedChange> {
    val ids = EXPECTED_PROPOSAL_IDS
    val matches = rows.filter { it["source_provider"] == CloudProvider.OPENROUTER.name && it["canonical_model_id"] in ids }
    if (matches.map { it.required("canonical_model_id") }.toSet() != ids || matches.size != ids.size) {
      throw CloudRegistryIntegrityException("Expected four distinct source-backed proposal models.")
    }
    return buildList {
      matches.forEach { row ->
        val modelId = row.required("canonical_model_id")
        val decisions = JSONObject(row.required("eligibility_decisions"))
        add(proposedChange(modelId, "AI Chat", decisions.getJSONObject("AI Chat").getString("decision")))
        if (modelId == "openai/gpt-oss-safeguard-20b") {
          add(proposedChange(modelId, "Agent Chat", decisions.getJSONObject("Agent Chat").getString("decision")))
        }
      }
    }
  }

  private fun proposedChange(modelId: String, experience: String, inherited: String): CloudRegistryProposedChange =
    CloudRegistryProposedChange.newBuilder()
      .setStableRecordId(stableRecordId(CloudProvider.OPENROUTER.name, modelId))
      .setProvider(CloudProvider.OPENROUTER.name)
      .setExactModelId(modelId)
      .setExperience(experience)
      .setInheritedDecision(inherited)
      .setProposedDecision("NO")
      .setRationale(proposalRationale(modelId, experience))
      .setSourceArtifact("docs/CLOUD_MODEL_METADATA_RECONCILIATION.md")
      .setStatus("PROPOSED_NOT_APPLIED")
      .build()

  private fun validateInheritedDecisions(
    inventory: Map<String, Any?>, enrichment: Map<String, Any?>, key: Pair<String, String>
  ) {
    val decisions = JSONObject(enrichment.required("eligibility_decisions"))
    EXPERIENCE_FIELDS.forEach { (label, field, evidence) ->
      val decision = decisions.getJSONObject(label)
      if (decision.getString("decision") != inventory.required(field) ||
        decision.getString("evidence") != inventory.required(evidence)) {
        throw CloudRegistryIntegrityException("Inherited $label decision/evidence mismatch at ${key.first}/${key.second}")
      }
    }
  }

  private fun proposalRationale(modelId: String, experience: String): String = when (modelId to experience) {
    "openai/gpt-oss-safeguard-20b" to "AI Chat" ->
      "OpenAI describes this exact model as policy-conditioned safety classification and recommends classification rather than core end-user functionality."
    "openai/gpt-oss-safeguard-20b" to "Agent Chat" ->
      "OpenAI describes this exact model as a policy-conditioned classifier rather than a general-purpose assistant; the inherited tools listing does not establish general-purpose agent suitability."
    "meta-llama/llama-guard-4-12b" to "AI Chat" ->
      "Meta describes Llama Guard 4 as a content-safety tool/classifier. An OpenRouter chat endpoint establishes transport exposure, not general-purpose conversational intent."
    "inference-net/schematron-v2-small" to "AI Chat" ->
      "OpenRouter documents HTML-to-JSON extraction with schema supplied through response_format rather than ordinary prompts; the exact model does not accept tools."
    "inference-net/schematron-v2-turbo" to "AI Chat" ->
      "OpenRouter documents high-throughput HTML-to-JSON extraction with schema-constrained response_format rather than ordinary conversational prompting; tools are not accepted."
    else -> throw CloudRegistryIntegrityException("Unexpected proposal identity: $modelId")
  }

  private fun validateRegistryProto(state: CloudModelRegistryData) {
    val manifestValid = runCatching {
      val manifest = JSONObject(state.sourceArtifactsManifestJson)
      val archive = JSONObject(
        GZIPInputStream(ByteArrayInputStream(state.sourceArtifactsArchiveGzip.toByteArray())).use(::readFullyUtf8)
      )
      manifest.length() == EXPECTED_SOURCE_ARTIFACTS &&
        manifest.keys().asSequence().toSet() == EXPECTED_ARTIFACT_PATHS &&
        archive.keys().asSequence().toSet() == EXPECTED_ARTIFACT_PATHS &&
        EXPECTED_ARTIFACT_PATHS.all { path ->
          val bytes = android.util.Base64.decode(archive.getString(path), android.util.Base64.DEFAULT)
          val entry = manifest.getJSONObject(path)
          val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
          entry.getString("sha256") == digest && entry.getInt("bytes") == bytes.size
        }
    }.getOrDefault(false)
    if (!manifestValid) throw CloudRegistryIntegrityException("Stored source-artifact archive failed integrity validation.")
    val expectedProviderNames = setOf(CloudProvider.GEMINI_DEVELOPER.name, CloudProvider.OPENROUTER.name)
    val identities = state.recordsList.map { it.provider to it.exactModelId }
    val catalogSnapshotsValid = state.providerCatalogsList.all { catalog ->
      runCatching {
        val snapshot = JSONObject(catalog.rawSnapshotJson)
        val models = snapshot.getJSONArray("models")
        val snapshotIds = (0 until models.length()).map { models.getJSONObject(it).getString("id") }
        val snapshotIdentity = snapshotIds.map { catalog.provider to it }.toSet()
        snapshot.optLong("fetchedAtEpochMillis") == catalog.capturedAtEpochMillis &&
          snapshotIds.size == snapshotIds.toSet().size &&
          snapshotIds.toSet() == state.recordsList.filter { it.provider == catalog.provider }.map { it.exactModelId }.toSet() &&
          CloudModelRegistrySnapshotFingerprint.sha256(snapshotIdentity) == catalog.snapshotIdentity
      }.getOrDefault(false)
    }
    if (state.recordsCount != identities.distinct().size || state.recordsCount == 0 || state.providerCatalogsCount != expectedProviderNames.size ||
      state.providerCatalogsList.map { it.provider }.toSet() != expectedProviderNames || !catalogSnapshotsValid ||
      state.reviewCasesCount != state.reviewCasesList.count { it.queue in setOf("ORIGINAL_HUMAN_REVIEW", "ENRICHMENT_UNRESOLVED_FIELDS") } ||
      state.proposedChangesCount != EXPECTED_PROPOSED_CHANGES ||
      state.recordsList.any { it.experienceDecisionsCount != EXPERIENCE_FIELDS.size }) {
      throw CloudRegistryIntegrityException("Pre-commit Registry invariants failed.")
    }
    if (state.proposedChangesList.map { Triple(it.provider, it.exactModelId, it.experience) }.toSet() !=
      EXPECTED_PROPOSAL_IDENTITIES.map { Triple(CloudProvider.OPENROUTER.name, it.first, it.second) }.toSet()) {
      throw CloudRegistryIntegrityException("Stored proposal identities do not match the reviewed proposal overlay.")
    }
    state.proposedChangesList.forEach { proposal ->
      val record = state.recordsList.singleOrNull {
        it.provider == proposal.provider && it.exactModelId == proposal.exactModelId
      } ?: throw CloudRegistryIntegrityException("Proposal has no exact provider/model record.")
      val inherited = record.experienceDecisionsList.singleOrNull { it.experience == proposal.experience }?.decision
      if (proposal.status != "PROPOSED_NOT_APPLIED" || proposal.proposedDecision != "NO" ||
        inherited != proposal.inheritedDecision || proposal.sourceArtifact != "docs/CLOUD_MODEL_METADATA_RECONCILIATION.md") {
        throw CloudRegistryIntegrityException("Proposal improperly changes or misstates inherited experience values.")
      }
    }
    state.providerCatalogsList.forEach { catalog ->
      val providerIdentities = identities.filter { it.first == catalog.provider }.toSet()
      if (providerIdentities.isEmpty() ||
        CloudModelRegistrySnapshotFingerprint.sha256(providerIdentities) != catalog.snapshotIdentity) {
        throw CloudRegistryIntegrityException("Stored Registry provider identities do not match ${catalog.provider} snapshot.")
      }
    }
    state.recordsList.forEach { record ->
      if (record.originalProviderObjectJson.isBlank() || JSONObject(record.originalProviderObjectJson).optString("id") != record.exactModelId) {
        throw CloudRegistryIntegrityException("Raw provider object round-trip identity mismatch at ${record.provider}/${record.exactModelId}")
      }
      if (record.catalogFingerprintSha256 != catalogRecordFingerprint(record.provider, record.originalProviderObjectJson)) {
        throw CloudRegistryIntegrityException("Stored provider record fingerprint mismatch at ${record.provider}/${record.exactModelId}")
      }
      val inventory = JSONObject(record.inventoryFieldsJson)
      val enrichment = JSONObject(record.enrichmentFieldsJson)
      EXPERIENCE_FIELDS.forEach { (label, field, evidence) ->
        val preserved = record.experienceDecisionsList.single { it.experience == label }
        if (preserved.decision != inventory.getString(field) || preserved.evidence != inventory.getString(evidence)) {
          throw CloudRegistryIntegrityException("Stored experience decision/evidence mismatch at ${record.provider}/${record.exactModelId}/$label")
        }
      }
      val carriedDecisions = JSONObject(enrichment.getString("eligibility_decisions"))
      EXPERIENCE_FIELDS.forEach { (label, _, _) ->
        val stored = record.experienceDecisionsList.single { it.experience == label }
        val source = carriedDecisions.getJSONObject(label)
        if (stored.decision != source.getString("decision") || stored.evidence != source.getString("evidence")) {
          throw CloudRegistryIntegrityException("Enrichment decision/evidence loss at ${record.provider}/${record.exactModelId}/$label")
        }
      }
      if (record.fieldEvidenceJson != enrichment.getString("field_evidence_json")) {
        throw CloudRegistryIntegrityException("Field evidence loss at ${record.provider}/${record.exactModelId}")
      }
    }
  }

  private fun requireInitialized(state: CloudModelRegistryData) {
    if (!state.migrationComplete || state.schemaVersion != CURRENT_SCHEMA_VERSION) {
      throw IllegalStateException("Cloud Model Registry is not initialized; call initialize() first.")
    }
  }

  private fun CloudModelRegistryData.toMigrationResult(migratedNow: Boolean) = CloudRegistryMigrationResult(
    migratedNow = migratedNow,
    schemaVersion = schemaVersion,
    records = recordsCount,
    geminiRecords = recordsList.count { it.provider == CloudProvider.GEMINI_DEVELOPER.name },
    openRouterRecords = recordsList.count { it.provider == CloudProvider.OPENROUTER.name },
    inheritedExperienceDecisions = recordsList.sumOf { it.experienceDecisionsCount },
    originalReviewCases = reviewCasesList.count { it.queue == "ORIGINAL_HUMAN_REVIEW" },
    enrichmentReviewCases = reviewCasesList.count { it.queue == "ENRICHMENT_UNRESOLVED_FIELDS" },
    proposals = proposedChangesCount,
  )

  private fun CloudRegistryModelRecord.toDomain() = CloudRegistryModel(
    stableRecordId, CloudProvider.valueOf(provider), exactModelId, developerAttribution, displayName, family,
    modelSeries, modelType, primaryTask, inputModalitiesList, outputModalitiesList,
    if (hasContextWindowTokens()) contextWindowTokens else null,
    if (hasMaximumOutputTokens()) maximumOutputTokens else null,
    streamingSupport, functionCallingSupport, structuredOutputSupport, apiSurfacesJson, pricingJson,
    availabilityState, availabilityQualification, lifecycleJson, confidence, ambiguityReviewNote, reviewStatus,
    originalProviderObjectJson, inventoryFieldsJson, enrichmentFieldsJson,
    fieldEvidenceJson, researchEvidenceUrlsJson,
    catalogSource, catalogCapturedAtEpochMillis, lastSeenAtEpochMillis, catalogVersion, catalogFingerprintSha256,
    galleryAdapterCompatibility, galleryAdapterVersion, galleryAdapterEvidence,
    experienceDecisionsList.map { CloudRegistryDecision(it.experience, it.decision, it.evidence) },
    catalogListingState, apiAccessState,
  )

  private fun CloudRegistryReviewCase.toDomain() = CloudRegistryReviewItem(
    queue, CloudProvider.valueOf(provider), exactModelId, stableRecordId, reviewReason, originalRowJson, sourceArtifact,
  )

  private fun CloudRegistryProposedChange.toDomain() = CloudRegistryProposal(
    CloudProvider.valueOf(provider), exactModelId, experience, inheritedDecision, proposedDecision,
    rationale, sourceArtifact, status,
  )

  private fun currentFieldJson(record: CloudRegistryModelRecord, path: String): String = when (path) {
    "pricing_json" -> record.pricingJson
    "availability_state" -> JSONObject.quote(record.availabilityState)
    "display_name" -> JSONObject.quote(record.displayName)
    "developer_attribution" -> JSONObject.quote(record.developerAttribution)
    "family" -> JSONObject.quote(record.family)
    "model_series" -> JSONObject.quote(record.modelSeries)
    "model_type" -> JSONObject.quote(record.modelType)
    "primary_task" -> JSONObject.quote(record.primaryTask)
    "input_modalities" -> gson.toJson(record.inputModalitiesList)
    "output_modalities" -> gson.toJson(record.outputModalitiesList)
    "streaming_support" -> JSONObject.quote(record.streamingSupport)
    "function_calling_support" -> JSONObject.quote(record.functionCallingSupport)
    "structured_output_support" -> JSONObject.quote(record.structuredOutputSupport)
    "api_surfaces_json" -> record.apiSurfacesJson
    "availability_qualification" -> JSONObject.quote(record.availabilityQualification)
    "lifecycle_json" -> record.lifecycleJson
    "confidence" -> JSONObject.quote(record.confidence)
    "ambiguity_review_note" -> JSONObject.quote(record.ambiguityReviewNote)
    "review_status" -> JSONObject.quote(record.reviewStatus)
    "field_evidence_json" -> record.fieldEvidenceJson
    "research_evidence_urls_json" -> record.researchEvidenceUrlsJson
    "context_window_tokens" -> if (record.hasContextWindowTokens()) record.contextWindowTokens.toString() else "null"
    "maximum_output_tokens" -> if (record.hasMaximumOutputTokens()) record.maximumOutputTokens.toString() else "null"
    else -> throw IllegalArgumentException("Unsupported registry history field path: $path")
  }

  private fun updateField(record: CloudRegistryModelRecord, path: String, json: String): CloudRegistryModelRecord {
    require(path in MUTABLE_FIELD_PATHS) { "Unsupported registry history field path: $path" }
    if (path in NUMERIC_FIELD_PATHS) {
      val normalized = normalizeNullablePositiveLongJson(path, json)
      val builder = record.toBuilder()
      return when (path) {
        "context_window_tokens" -> {
          if (normalized == "null") builder.clearContextWindowTokens() else builder.setContextWindowTokens(normalized.toLong())
          builder.build()
        }
        "maximum_output_tokens" -> {
          if (normalized == "null") builder.clearMaximumOutputTokens() else builder.setMaximumOutputTokens(normalized.toLong())
          builder.build()
        }
        else -> error("Unhandled numeric Registry field path: $path")
      }
    }
    val value = JsonParser.parseString(json)
    val text = when {
      value.isJsonPrimitive && value.asJsonPrimitive.isString -> value.asString
      path in JSON_OBJECT_FIELDS || path in JSON_ARRAY_FIELDS -> value.toString()
      else -> value.asString
    }
    if (path in JSON_OBJECT_FIELDS && !value.isJsonObject) {
      throw IllegalArgumentException("$path must be a JSON object.")
    }
    if (path in JSON_ARRAY_FIELDS && !value.isJsonArray) {
      throw IllegalArgumentException("$path must be a JSON array.")
    }
    if (path in STRING_ARRAY_FIELDS && value.asJsonArray.any { !it.isJsonPrimitive || !it.asJsonPrimitive.isString }) {
      throw IllegalArgumentException("$path must be an array of strings.")
    }
    if (path in STRING_FIELDS && (!value.isJsonPrimitive || !value.asJsonPrimitive.isString)) {
      throw IllegalArgumentException("$path must be a JSON string.")
    }
    return when (path) {
      "pricing_json" -> record.toBuilder().setPricingJson(text).build()
      "availability_state" -> record.toBuilder().setAvailabilityState(text).build()
      "display_name" -> record.toBuilder().setDisplayName(text).build()
      "developer_attribution" -> record.toBuilder().setDeveloperAttribution(text).build()
      "family" -> record.toBuilder().setFamily(text).build()
      "model_series" -> record.toBuilder().setModelSeries(text).build()
      "model_type" -> record.toBuilder().setModelType(text).build()
      "primary_task" -> record.toBuilder().setPrimaryTask(text).build()
      "input_modalities" -> record.toBuilder().clearInputModalities().addAllInputModalities(
        (0 until value.asJsonArray.size()).map { value.asJsonArray[it].asString }
      ).build()
      "output_modalities" -> record.toBuilder().clearOutputModalities().addAllOutputModalities(
        (0 until value.asJsonArray.size()).map { value.asJsonArray[it].asString }
      ).build()
      "streaming_support" -> record.toBuilder().setStreamingSupport(text).build()
      "function_calling_support" -> record.toBuilder().setFunctionCallingSupport(text).build()
      "structured_output_support" -> record.toBuilder().setStructuredOutputSupport(text).build()
      "api_surfaces_json" -> record.toBuilder().setApiSurfacesJson(text).build()
      "availability_qualification" -> record.toBuilder().setAvailabilityQualification(text).build()
      "lifecycle_json" -> record.toBuilder().setLifecycleJson(text).build()
      "confidence" -> record.toBuilder().setConfidence(text).build()
      "ambiguity_review_note" -> record.toBuilder().setAmbiguityReviewNote(text).build()
      "review_status" -> record.toBuilder().setReviewStatus(text).build()
      "field_evidence_json" -> record.toBuilder().setFieldEvidenceJson(text).build()
      "research_evidence_urls_json" -> record.toBuilder().setResearchEvidenceUrlsJson(text).build()
      else -> throw IllegalArgumentException("Unsupported registry history field path: $path")
    }
  }

  companion object {
    const val CURRENT_SCHEMA_VERSION = 2
    private const val PREVIOUS_SCHEMA_VERSION = 1
    const val BASELINE_COMMIT = "b9ee20bc2fe1723dce9354866e9c6610203b7084"
    const val SEED_SCHEMA_VERSION = 1
    const val EXPECTED_PROPOSED_CHANGES = 5
    private const val BASELINE_MIGRATION_ID = "2026-12-10:b9ee20bc2fe1723dce9354866e9c6610203b7084"
    private const val EXPECTED_SOURCE_ARTIFACTS = 8
    private val EXPECTED_ARTIFACT_PATHS = setOf(
      "docs/CLOUD_MODEL_MASTER_INVENTORY.md", "docs/CLOUD_MODEL_MASTER_INVENTORY.csv",
      "docs/CLOUD_MODEL_MASTER_INVENTORY_REVIEW.md", "docs/CLOUD_MODEL_METADATA_ENRICHMENT.md",
      "docs/CLOUD_MODEL_METADATA_ENRICHMENT.csv", "docs/CLOUD_MODEL_METADATA_ENRICHMENT_REVIEW.md",
      "docs/CLOUD_MODEL_METADATA_ENRICHMENT_CHANGELOG.md", "docs/CLOUD_MODEL_METADATA_RECONCILIATION.md",
    )
    private val EXPECTED_PROPOSAL_IDS = setOf(
      "openai/gpt-oss-safeguard-20b", "meta-llama/llama-guard-4-12b",
      "inference-net/schematron-v2-small", "inference-net/schematron-v2-turbo",
    )
    private val EXPECTED_PROPOSAL_IDENTITIES = setOf(
      "openai/gpt-oss-safeguard-20b" to "AI Chat",
      "openai/gpt-oss-safeguard-20b" to "Agent Chat",
      "meta-llama/llama-guard-4-12b" to "AI Chat",
      "inference-net/schematron-v2-small" to "AI Chat",
      "inference-net/schematron-v2-turbo" to "AI Chat",
    )
    private val EXPECTED_ARTIFACT_SHA256_NORMALIZED_LF = mapOf(
      "docs/CLOUD_MODEL_MASTER_INVENTORY.md" to "f944a81eea139f344eb0e9197d276d58bdd7df75a14937e9f8111fd6029cc4b5",
      "docs/CLOUD_MODEL_MASTER_INVENTORY.csv" to "2faae4316225e0ea03652615df738623ac14b0946d2a684ee298d6dc7b1c7800",
      "docs/CLOUD_MODEL_MASTER_INVENTORY_REVIEW.md" to "090f9f5b777d5ec0c9a55b26b654e01960c59df066b2e2f58c0e84b4c9df7fd7",
      "docs/CLOUD_MODEL_METADATA_ENRICHMENT.md" to "5c8c25051d18309d0e6b4b5edccfbfda8df8bbab37f88c012f5f767de82c8fd1",
      "docs/CLOUD_MODEL_METADATA_ENRICHMENT.csv" to "55585e47671c2bf901d440fa55101088c3658aee5c896d83547bf203ba131d01",
      "docs/CLOUD_MODEL_METADATA_ENRICHMENT_REVIEW.md" to "94dac07063d9a33b3203c5f48cd6b2b2bd1a037442a440cff63e3173f13a621a",
      "docs/CLOUD_MODEL_METADATA_ENRICHMENT_CHANGELOG.md" to "9f966081a9cdd76afe2f46082f4c35e9daa3cd8dea28bb48a08308274d1d5e35",
      "docs/CLOUD_MODEL_METADATA_RECONCILIATION.md" to "6bd497b7c3513b7dfcbace4a48de765037aad3ab828370f7db80c8adfabbe597",
    )
    private val MUTABLE_FIELD_PATHS = setOf(
      "pricing_json", "availability_state", "display_name", "developer_attribution", "family",
      "model_series", "model_type", "primary_task", "input_modalities", "output_modalities",
      "streaming_support", "function_calling_support", "structured_output_support", "api_surfaces_json",
      "availability_qualification", "lifecycle_json", "confidence", "ambiguity_review_note",
      "review_status", "field_evidence_json", "research_evidence_urls_json",
      "context_window_tokens", "maximum_output_tokens",
    )
    private val NUMERIC_FIELD_PATHS = setOf("context_window_tokens", "maximum_output_tokens")
    private val JSON_OBJECT_FIELDS = setOf("pricing_json", "api_surfaces_json", "lifecycle_json")
    private val JSON_ARRAY_FIELDS = setOf("field_evidence_json", "input_modalities", "output_modalities", "research_evidence_urls_json")
    private val STRING_ARRAY_FIELDS = setOf("input_modalities", "output_modalities", "research_evidence_urls_json")
    private val STRING_FIELDS = setOf(
      "availability_state", "display_name", "developer_attribution", "family", "model_series",
      "model_type", "primary_task", "streaming_support", "function_calling_support",
      "structured_output_support", "availability_qualification", "confidence", "ambiguity_review_note",
      "review_status",
    )
    private val EXPERIENCE_FIELDS = listOf(
      Triple("AI Chat", "ai_chat_eligibility", "ai_chat_eligibility_evidence"),
      Triple("Agent Chat", "agent_chat_eligibility", "agent_chat_eligibility_evidence"),
      Triple("Ask Image", "ask_image_eligibility", "ask_image_eligibility_evidence"),
      Triple("Audio Scribe", "audio_scribe_eligibility", "audio_scribe_eligibility_evidence"),
      Triple("Video Moment Finder", "video_moment_finder_eligibility", "video_moment_finder_eligibility_evidence"),
    )
  }
}

internal fun rebuildCloudRegistryState(
  current: CloudModelRegistryData,
  seed: CloudModelRegistryData,
  installedAtEpochMillis: Long,
): CloudModelRegistryData =
  current.toBuilder()
    .setSchemaVersion(seed.schemaVersion)
    .setMigrationId(seed.migrationId)
    .setBaselineCommit(seed.baselineCommit)
    .setInstalledAtEpochMillis(installedAtEpochMillis)
    .setMigrationComplete(true)
    .clearProviderCatalogs().addAllProviderCatalogs(seed.providerCatalogsList)
    .clearRecords().addAllRecords(seed.recordsList)
    .clearReviewCases().addAllReviewCases(seed.reviewCasesList)
    .clearProposedChanges().addAllProposedChanges(seed.proposedChangesList)
    .setSourceArtifactsArchiveGzip(seed.sourceArtifactsArchiveGzip)
    .setSourceArtifactsManifestJson(seed.sourceArtifactsManifestJson)
    // Preserve append-only history and all resolver evidence/retention state.
    .build()

private fun org.json.JSONArray.toJsonRows(): List<Map<String, Any?>> = buildList {
  for (index in 0 until length()) {
    val item = getJSONObject(index)
    val map = linkedMapOf<String, Any?>()
    val keys = item.keys()
    while (keys.hasNext()) {
      val key = keys.next()
      val value = item.get(key)
      map[key] = if (value == JSONObject.NULL) null else value
    }
    add(map)
  }
}

private fun Map<String, Any?>.required(key: String): String = when (val value = this[key]) {
  null -> ""
  JSONObject.NULL -> ""
  else -> value.toString()
}

private fun Any?.asStringOrEmpty(): String = when (this) {
  null, JSONObject.NULL -> ""
  else -> toString()
}

private fun jsonStringList(raw: String): List<String> {
  val value = JsonParser.parseString(raw)
  if (!value.isJsonArray || value.asJsonArray.any { !it.isJsonPrimitive || !it.asJsonPrimitive.isString }) {
    throw CloudRegistryIntegrityException("Expected a JSON array of strings in seed metadata.")
  }
  return value.asJsonArray.map { it.asString }
}

private fun normalizeNullablePositiveLongJson(field: String, json: String): String {
  val value = JsonParser.parseString(json)
  if (value.isJsonNull) return "null"
  if (!value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) {
    throw IllegalArgumentException("$field must be a positive JSON integer or null.")
  }
  val number = value.asJsonPrimitive.asString.toLongOrNull()
    ?: throw IllegalArgumentException("$field must be a positive JSON integer or null.")
  require(number > 0) { "$field must be a positive JSON integer or null." }
  return number.toString()
}

private fun CloudRegistryModelRecord.Builder.applyOptionalLong(field: String, raw: String): CloudRegistryModelRecord.Builder {
  val value = raw.toLongOrNull() ?: return this
  return when (field) {
    "context_window_tokens" -> setContextWindowTokens(value)
    "maximum_output_tokens" -> setMaximumOutputTokens(value)
    else -> this
  }
}

/**
 * Adopted Registry convention for provider snapshot identity digests: SHA-256 of identities sorted
 * by exact provider and model ID, encoded as UTF-8 `provider + NUL + exact ID + LF` records.
 * This convention reproduces the currently bundled hashes; the different hashes in the original
 * Registry baseline were not explained by available history and are not claimed as equivalent.
 */
internal object CloudModelRegistrySnapshotFingerprint {
  fun sha256(identities: Set<Pair<String, String>>): String {
    val canonical = identities.sortedWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
      .joinToString(separator = "", postfix = "") { "${it.first}\u0000${it.second}\n" }
    return java.security.MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
      .toLowercaseHexString()
  }
}

private fun catalogRecordFingerprint(provider: String, rawJson: String): String {
  val fingerprintInput = "$provider\u0000$rawJson"
  return java.security.MessageDigest.getInstance("SHA-256").digest(fingerprintInput.toByteArray())
    .toLowercaseHexString()
}

private fun stableRecordId(provider: String, modelId: String): String =
  java.security.MessageDigest.getInstance("SHA-256").digest("$provider\u0000$modelId".toByteArray())
    .toLowercaseHexString()

private val LOWERCASE_HEX_DIGITS = "0123456789abcdef".toCharArray()

/** Avoid Formatter allocation for every digest byte; seed migration hashes thousands of records. */
private fun ByteArray.toLowercaseHexString(): String = buildString(size * 2) {
  for (byte in this@toLowercaseHexString) {
    val value = byte.toInt() and 0xff
    append(LOWERCASE_HEX_DIGITS[value ushr 4])
    append(LOWERCASE_HEX_DIGITS[value and 0x0f])
  }
}


private fun gzipToString(input: InputStream): String = GZIPInputStream(input).use(::readFullyUtf8)
private fun readFullyUtf8(input: InputStream): String = input.readBytes().toString(Charsets.UTF_8)

private fun parseJsonValue(value: String): Any = try {
  val trimmed = value.trim()
  when {
    trimmed.startsWith("{") -> JSONObject(trimmed)
    trimmed.startsWith("[") -> org.json.JSONArray(trimmed)
    trimmed == "true" -> true
    trimmed == "false" -> false
    trimmed == "null" -> JSONObject.NULL
    else -> trimmed.toLongOrNull() ?: trimmed.toDoubleOrNull() ?: trimmed
  }
} catch (_: Throwable) { value }

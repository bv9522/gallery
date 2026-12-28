/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.data.cloud

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Durable Gallery-owned job metadata. Request JSON, prompts, credentials and media are never stored here. */
interface CloudJobStore {
  suspend fun save(snapshot: CloudJobSnapshot)
  suspend fun get(handle: CloudJobHandle): CloudJobSnapshot?
  suspend fun listNonTerminal(): List<CloudJobSnapshot>
  suspend fun pruneExpiredJobs(nowEpochMillis: Long = System.currentTimeMillis()): Int
  suspend fun delete(handle: CloudJobHandle)
  /** Persist an intent before provider POST; defaults preserve lightweight test doubles. */
  suspend fun beginSubmission(intent: CloudJobSubmissionIntent) = Unit
  suspend fun markSubmissionOutcomeUnknown(intentId: String) = Unit
  suspend fun markSubmissionNotDispatched(intentId: String) = Unit
  suspend fun markSubmissionRejected(intentId: String) = Unit
  suspend fun completeSubmission(intentId: String, snapshot: CloudJobSnapshot) { save(snapshot) }
  suspend fun unresolvedSubmissions(): List<CloudJobSubmissionIntent> = emptyList()
}

data class CloudStoredArtifact(
  val id: String,
  val reference: CloudArtifactReference,
  val storedAtEpochMillis: Long,
  val retainUntilEpochMillis: Long,
  val sha256: String,
) {
  init {
    require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false))
    require(storedAtEpochMillis >= 0L)
    require(retainUntilEpochMillis > storedAtEpochMillis)
    require(sha256.matches(Regex("[a-f0-9]{64}")))
  }

}

/** Gallery-owned, app-private artifact storage with explicit retention and integrity verification. */
interface CloudArtifactStore {
  suspend fun save(content: CloudArtifactContent, retainUntilEpochMillis: Long): CloudStoredArtifact
  suspend fun get(id: String): CloudArtifactContent?
  suspend fun list(): List<CloudStoredArtifact>
  suspend fun delete(id: String)
  suspend fun pruneExpired(nowEpochMillis: Long = System.currentTimeMillis()): Int
}

/**
 * File-backed persistence shared by the job and artifact repositories.
 *
 * Job records contain only provider/model/operation identity, status, safe diagnostics and opaque
 * artifact references. Artifact bytes are kept in app-private files, with an explicit caller-owned
 * retention deadline and a SHA-256 integrity check. Writes use a temporary file and atomic rename.
 */
@Singleton
class FileCloudAsyncWorkStore private constructor(
  private val rootDirectory: File,
) : CloudJobStore, CloudArtifactStore {
  @Inject
  constructor(@ApplicationContext context: Context) : this(File(context.noBackupFilesDir, DIRECTORY_NAME))

  internal constructor(rootDirectory: File, testRoot: Unit) : this(rootDirectory)

  private val mutex = Mutex()
  private val jobsDirectory = File(rootDirectory, "jobs")
  private val artifactsDirectory = File(rootDirectory, "artifacts")
  private val submissionsDirectory = File(rootDirectory, "submissions")

  override suspend fun save(snapshot: CloudJobSnapshot) = withContext(Dispatchers.IO) {
    mutex.withLock {
      ensureDirectories()
      val json = encodeJob(snapshot).toString().toByteArray(Charsets.UTF_8)
      require(json.size.toLong() <= MAX_JOB_METADATA_BYTES) { "Cloud job metadata exceeds Gallery's 2 MiB persistence limit." }
      writeAtomically(jobFile(snapshot.handle), json)
    }
  }

  override suspend fun beginSubmission(intent: CloudJobSubmissionIntent) = withContext(Dispatchers.IO) {
    mutex.withLock {
      ensureDirectories()
      cleanupResolvedSubmissionIntentsLocked()
      val file = submissionFile(intent.id)
      check(!file.exists()) { "Cloud submission intent already exists." }
      writeAtomically(file, encodeSubmissionIntent(intent).toString().toByteArray(Charsets.UTF_8))
    }
  }

  override suspend fun markSubmissionOutcomeUnknown(intentId: String) = withContext(Dispatchers.IO) {
    mutex.withLock {
      val file = submissionFile(intentId)
      val current = readSubmissionIntent(file) ?: return@withLock
      if (current.state == CloudJobSubmissionIntentState.SUBMITTING) {
        writeAtomically(file, encodeSubmissionIntent(current.copy(state = CloudJobSubmissionIntentState.OUTCOME_UNKNOWN)).toString().toByteArray(Charsets.UTF_8))
      }
    }
  }

  override suspend fun completeSubmission(intentId: String, snapshot: CloudJobSnapshot) = withContext(Dispatchers.IO) {
    mutex.withLock {
      ensureDirectories()
      val intentFile = submissionFile(intentId)
      val intent = readSubmissionIntent(intentFile)
        ?: throw IllegalStateException("Cloud submission intent is missing; do not resubmit the provider request.")
      require(intent.provider == snapshot.handle.provider && intent.operation == snapshot.handle.operation && intent.modelId == snapshot.handle.modelId)
      val acceptedIntent = intent.copy(
        state = CloudJobSubmissionIntentState.ACCEPTED,
        providerJobId = snapshot.handle.providerJobId,
      )
      // Persist the returned provider handle before writing the job snapshot. If the process dies
      // between these writes, the accepted intent remains sufficient for feature-level reconciliation.
      writeAtomically(intentFile, encodeSubmissionIntent(acceptedIntent).toString().toByteArray(Charsets.UTF_8))
      val jobJson = encodeJob(snapshot).toString().toByteArray(Charsets.UTF_8)
      require(jobJson.size.toLong() <= MAX_JOB_METADATA_BYTES) { "Cloud job metadata exceeds Gallery's 2 MiB persistence limit." }
      writeAtomically(jobFile(snapshot.handle), jobJson)
      // The durable job snapshot is now the source of truth; the submission intent is no longer needed.
      intentFile.delete()
      Unit
    }
  }

  override suspend fun markSubmissionNotDispatched(intentId: String) = updateSubmissionState(
    intentId, CloudJobSubmissionIntentState.NOT_DISPATCHED,
  )

  override suspend fun markSubmissionRejected(intentId: String) = updateSubmissionState(
    intentId, CloudJobSubmissionIntentState.REJECTED,
  )

  private suspend fun updateSubmissionState(intentId: String, state: CloudJobSubmissionIntentState) =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val file = submissionFile(intentId)
        val current = readSubmissionIntent(file) ?: return@withLock
        if (current.state == CloudJobSubmissionIntentState.SUBMITTING ||
          current.state == CloudJobSubmissionIntentState.OUTCOME_UNKNOWN
        ) {
          writeAtomically(file, encodeSubmissionIntent(current.copy(state = state)).toString().toByteArray(Charsets.UTF_8))
        }
      }
    }

  override suspend fun unresolvedSubmissions(): List<CloudJobSubmissionIntent> = withContext(Dispatchers.IO) {
    mutex.withLock {
      ensureDirectories()
      cleanupResolvedSubmissionIntentsLocked()
      submissionsDirectory.listFiles { file -> file.isFile && file.extension == "json" }.orEmpty()
        .mapNotNull(::readSubmissionIntent)
        .filter {
          it.state == CloudJobSubmissionIntentState.SUBMITTING ||
            it.state == CloudJobSubmissionIntentState.OUTCOME_UNKNOWN ||
            it.state == CloudJobSubmissionIntentState.ACCEPTED
        }
        .sortedBy { it.createdAtEpochMillis }
    }
  }

  private fun cleanupResolvedSubmissionIntentsLocked() {
    submissionsDirectory.listFiles { file -> file.isFile && file.extension == "json" }.orEmpty()
      .forEach { file ->
        val intent = readSubmissionIntent(file) ?: return@forEach
        val resolved = when (intent.state) {
          CloudJobSubmissionIntentState.ACCEPTED -> hasPersistedJob(intent)
          CloudJobSubmissionIntentState.NOT_DISPATCHED,
          CloudJobSubmissionIntentState.REJECTED -> true
          CloudJobSubmissionIntentState.SUBMITTING,
          CloudJobSubmissionIntentState.OUTCOME_UNKNOWN -> false
        }
        if (resolved) file.delete()
      }
  }

  private fun hasPersistedJob(intent: CloudJobSubmissionIntent): Boolean {
    val providerJobId = intent.providerJobId ?: return false
    val identity = "${intent.provider.name}|${intent.operation.name}|$providerJobId"
    val file = File(jobsDirectory, sha256(identity.toByteArray(Charsets.UTF_8)) + ".json")
    if (!file.isFile || file.length() > MAX_JOB_METADATA_BYTES) return false
    val snapshot = runCatching {
      decodeJob(Json.parseToJsonElement(file.readText(Charsets.UTF_8)) as JsonObject)
    }.getOrNull() ?: return false
    return snapshot.handle.provider == intent.provider &&
      snapshot.handle.operation == intent.operation &&
      snapshot.handle.providerJobId == providerJobId &&
      snapshot.handle.modelId == intent.modelId
  }

  override suspend fun get(handle: CloudJobHandle): CloudJobSnapshot? = withContext(Dispatchers.IO) {
    mutex.withLock {
      val file = jobFile(handle)
      if (!file.isFile || file.length() > MAX_JOB_METADATA_BYTES) return@withLock null
      runCatching { decodeJob(Json.parseToJsonElement(file.readText(Charsets.UTF_8)) as JsonObject) }
        .getOrNull()
        ?.takeIf {
          it.handle.provider == handle.provider && it.handle.operation == handle.operation &&
            it.handle.providerJobId == handle.providerJobId && it.handle.modelId == handle.modelId
        }
    }
  }

  override suspend fun listNonTerminal(): List<CloudJobSnapshot> = withContext(Dispatchers.IO) {
    mutex.withLock {
      ensureDirectories()
      jobsDirectory.listFiles { file -> file.isFile && file.extension == "json" }
        .orEmpty()
        .asSequence()
        .filter { it.length() <= MAX_JOB_METADATA_BYTES }
        .mapNotNull { file ->
          runCatching { decodeJob(Json.parseToJsonElement(file.readText(Charsets.UTF_8)) as JsonObject) }
            .getOrNull()
        }
        .filterNot { it.state.isTerminal }
        .sortedBy { it.handle.createdAtEpochMillis }
        .toList()
    }
  }

  override suspend fun pruneExpiredJobs(nowEpochMillis: Long): Int = withContext(Dispatchers.IO) {
    require(nowEpochMillis >= 0L)
    mutex.withLock {
      ensureDirectories()
      var expiredCount = 0
      jobsDirectory.listFiles { file -> file.isFile && file.extension == "json" }
        .orEmpty()
        .filter { it.length() <= MAX_JOB_METADATA_BYTES }
        .forEach { file ->
          val snapshot = runCatching {
            decodeJob(Json.parseToJsonElement(file.readText(Charsets.UTF_8)) as JsonObject)
          }.getOrNull() ?: return@forEach
          val expiry = snapshot.handle.expiresAtEpochMillis
          if (!snapshot.state.isTerminal && expiry != null && expiry <= nowEpochMillis) {
            val expired = snapshot.copy(
              state = CloudJobState.EXPIRED,
              safeStatusMessage = "Provider interaction expired before Gallery observed a terminal result.",
              artifacts = emptyList(),
              failure = null,
              updatedAtEpochMillis = nowEpochMillis.coerceAtLeast(snapshot.handle.createdAtEpochMillis),
            )
            writeAtomically(file, encodeJob(expired).toString().toByteArray(Charsets.UTF_8))
            removeAcceptedSubmissionIntents(expired.handle)
            expiredCount++
          }
        }
      expiredCount
    }
  }

  override suspend fun delete(handle: CloudJobHandle) = withContext(Dispatchers.IO) {
    mutex.withLock {
      jobFile(handle).delete()
      removeAcceptedSubmissionIntents(handle)
    }
    Unit
  }

  private fun removeAcceptedSubmissionIntents(handle: CloudJobHandle) {
    submissionsDirectory.listFiles { file -> file.isFile && file.extension == "json" }.orEmpty()
      .forEach { file ->
        val intent = readSubmissionIntent(file)
        if (intent?.state == CloudJobSubmissionIntentState.ACCEPTED &&
          intent.provider == handle.provider && intent.operation == handle.operation &&
          intent.providerJobId == handle.providerJobId
        ) file.delete()
      }
  }

  override suspend fun save(
    content: CloudArtifactContent,
    retainUntilEpochMillis: Long,
  ): CloudStoredArtifact = withContext(Dispatchers.IO) {
    require(content.bytes.size.toLong() <= MAX_STORED_ARTIFACT_BYTES) {
      "Artifact exceeds Gallery's bounded local-storage limit."
    }
    val now = System.currentTimeMillis()
    require(retainUntilEpochMillis > now) { "Artifact retention deadline must be in the future." }
    mutex.withLock {
      ensureDirectories()
      // Reconcile crash leftovers, corrupt records and expired bytes before quota accounting.
      pruneArtifactStorageLocked(now)
      val existingBytes = artifactsDirectory.listFiles { file -> file.isFile && file.extension == "bin" }.orEmpty().sumOf { it.length() }
      require(existingBytes + content.bytes.size.toLong() <= MAX_TOTAL_STORED_ARTIFACT_BYTES) { "Gallery's 100 MiB aggregate Cloud artifact-storage quota is full. Delete retained artifacts before storing more." }
      val id = UUID.randomUUID().toString()
      val digest = sha256(content.bytes)
      val stored = CloudStoredArtifact(id, content.reference, now, retainUntilEpochMillis, digest)
      val bytesFile = artifactBytesFile(id)
      val metadataFile = artifactMetadataFile(id)
      writeAtomically(bytesFile, content.bytes)
      try {
        writeAtomically(metadataFile, encodeStoredArtifact(stored).toString().toByteArray(Charsets.UTF_8))
      } catch (failure: Throwable) {
        bytesFile.delete()
        throw failure
      }
      stored
    }
  }

  override suspend fun get(id: String): CloudArtifactContent? = withContext(Dispatchers.IO) {
    requireValidArtifactId(id)
    mutex.withLock {
      val metadataFile = artifactMetadataFile(id)
      val bytesFile = artifactBytesFile(id)
      if (!metadataFile.isFile || !bytesFile.isFile) return@withLock null
      val stored = readStoredArtifact(metadataFile)?.takeIf { it.id == id } ?: run {
        metadataFile.delete()
        bytesFile.delete()
        return@withLock null
      }
      if (stored.retainUntilEpochMillis <= System.currentTimeMillis()) {
        metadataFile.delete()
        bytesFile.delete()
        return@withLock null
      }
      if (stored.reference.byteLength != null && stored.reference.byteLength > MAX_STORED_ARTIFACT_BYTES) {
        metadataFile.delete()
        bytesFile.delete()
        return@withLock null
      }
      if (bytesFile.length() !in 1L..MAX_STORED_ARTIFACT_BYTES) {
        metadataFile.delete()
        bytesFile.delete()
        return@withLock null
      }
      val bytes = bytesFile.readBytes()
      if (sha256(bytes) != stored.sha256) {
        metadataFile.delete()
        bytesFile.delete()
        return@withLock null
      }
      runCatching { CloudArtifactContent(stored.reference.copy(byteLength = bytes.size.toLong()), bytes) }
        .getOrNull()
    }
  }

  override suspend fun list(): List<CloudStoredArtifact> = withContext(Dispatchers.IO) {
    mutex.withLock {
      ensureDirectories()
      pruneArtifactStorageLocked(System.currentTimeMillis())
      artifactsDirectory.listFiles { file -> file.isFile && file.name.endsWith(".json") }
        .orEmpty()
        .asSequence()
        .mapNotNull { file ->
          readStoredArtifact(file)?.takeIf { it.id == file.name.removeSuffix(".json") && it.retainUntilEpochMillis > System.currentTimeMillis() }
        }
        .sortedByDescending { it.storedAtEpochMillis }
        .toList()
    }
  }

  override suspend fun delete(id: String) = withContext(Dispatchers.IO) {
    requireValidArtifactId(id)
    mutex.withLock {
      artifactMetadataFile(id).delete()
      artifactBytesFile(id).delete()
    }
    Unit
  }

  override suspend fun pruneExpired(nowEpochMillis: Long): Int = withContext(Dispatchers.IO) {
    require(nowEpochMillis >= 0L)
    mutex.withLock {
      ensureDirectories()
      pruneArtifactStorageLocked(nowEpochMillis)
    }
  }

  /** Reconciles interrupted writes and verifies stored bytes before they count against quota. */
  private fun pruneArtifactStorageLocked(nowEpochMillis: Long): Int {
    var removed = 0
    val metadataFiles = artifactsDirectory.listFiles { file -> file.isFile && file.extension == "json" }.orEmpty()
    val knownIds = metadataFiles.map { it.name.removeSuffix(".json") }.toSet()
    metadataFiles.forEach { metadataFile ->
      val id = metadataFile.name.removeSuffix(".json")
      val stored = readStoredArtifact(metadataFile)
      val bytesFile = artifactBytesFile(id)
      val validBytes = stored != null && stored.id == id &&
        stored.retainUntilEpochMillis > nowEpochMillis &&
        bytesFile.isFile && bytesFile.length() in 1L..MAX_STORED_ARTIFACT_BYTES &&
        runCatching { sha256(bytesFile.readBytes()) == stored.sha256 }.getOrDefault(false)
      if (!validBytes) {
        val metadataRemoved = metadataFile.delete()
        val bytesRemoved = bytesFile.delete()
        if (metadataRemoved || bytesRemoved) removed++
      }
    }
    artifactsDirectory.listFiles { file -> file.isFile && file.extension == "bin" }.orEmpty()
      .filter { it.name.removeSuffix(".bin") !in knownIds }
      .forEach { if (it.delete()) removed++ }
    return removed
  }

  private fun ensureDirectories() {
    check(jobsDirectory.isDirectory || jobsDirectory.mkdirs()) { "Unable to create private Cloud job storage." }
    check(artifactsDirectory.isDirectory || artifactsDirectory.mkdirs()) { "Unable to create private Cloud artifact storage." }
    check(submissionsDirectory.isDirectory || submissionsDirectory.mkdirs()) { "Unable to create private Cloud submission journal." }
    jobsDirectory.listFiles { file -> file.isFile && file.name.endsWith(".tmp") }
      .orEmpty().forEach { it.delete() }
    artifactsDirectory.listFiles { file -> file.isFile && file.name.endsWith(".tmp") }
      .orEmpty().forEach(File::delete)
  }

  private fun submissionFile(id: String): File {
    require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)) { "Invalid Cloud submission intent ID." }
    return File(submissionsDirectory, "$id.json")
  }

  private fun encodeSubmissionIntent(intent: CloudJobSubmissionIntent) = buildJsonObject {
    put("schemaVersion", SCHEMA_VERSION)
    put("id", intent.id)
    put("provider", intent.provider.name)
    put("operation", intent.operation.name)
    put("modelId", intent.modelId)
    put("createdAtEpochMillis", intent.createdAtEpochMillis)
    put("state", intent.state.name)
    put("providerJobId", intent.providerJobId?.let(::JsonPrimitive) ?: JsonNull)
  }

  private fun readSubmissionIntent(file: File): CloudJobSubmissionIntent? = runCatching {
    if (!file.isFile || file.length() > MAX_SUBMISSION_INTENT_BYTES) return null
    val json = Json.parseToJsonElement(file.readText(Charsets.UTF_8)) as JsonObject
    require(json.int("schemaVersion") == SCHEMA_VERSION)
    CloudJobSubmissionIntent(
      id = json.requiredString("id"),
      provider = CloudProvider.valueOf(json.requiredString("provider")),
      operation = CloudOperation.valueOf(json.requiredString("operation")),
      modelId = json.requiredString("modelId"),
      createdAtEpochMillis = json.requiredLong("createdAtEpochMillis"),
      state = CloudJobSubmissionIntentState.valueOf(json.requiredString("state")),
      providerJobId = json.string("providerJobId"),
    )
  }.getOrNull()

  private fun jobFile(handle: CloudJobHandle): File {
    val identity = "${handle.provider.name}|${handle.operation.name}|${handle.providerJobId}"
    return File(jobsDirectory, sha256(identity.toByteArray(Charsets.UTF_8)) + ".json")
  }

  private fun artifactBytesFile(id: String) = File(artifactsDirectory, "$id.bin")
  private fun artifactMetadataFile(id: String) = File(artifactsDirectory, "$id.json")

  private fun writeAtomically(destination: File, bytes: ByteArray) {
    val temporary = File(destination.parentFile, destination.name + ".tmp")
    FileOutputStream(temporary).use { stream ->
      stream.write(bytes)
      stream.fd.sync()
    }
    try {
      try {
        Files.move(
          temporary.toPath(),
          destination.toPath(),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING,
        )
      } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
        Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
      }
    } finally {
      temporary.delete()
    }
  }

  private fun encodeJob(snapshot: CloudJobSnapshot) = buildJsonObject {
    put("schemaVersion", SCHEMA_VERSION)
    put("provider", snapshot.handle.provider.name)
    put("operation", snapshot.handle.operation.name)
    put("providerJobId", snapshot.handle.providerJobId)
    put("modelId", snapshot.handle.modelId)
    put("createdAtEpochMillis", snapshot.handle.createdAtEpochMillis)
    put("expiresAtEpochMillis", snapshot.handle.expiresAtEpochMillis?.let(::JsonPrimitive) ?: JsonNull)
    put("handleRequestId", snapshot.handle.providerRequestId?.let(::JsonPrimitive) ?: JsonNull)
    put("state", snapshot.state.name)
    put("progressPercent", snapshot.progressPercent?.let(::JsonPrimitive) ?: JsonNull)
    put("safeStatusMessage", snapshot.safeStatusMessage?.let(::JsonPrimitive) ?: JsonNull)
    put("artifacts", JsonArray(snapshot.artifacts.map(::encodeArtifactReference)))
    put("failure", snapshot.failure?.let(::encodeFailure) ?: JsonNull)
    put("updatedAtEpochMillis", snapshot.updatedAtEpochMillis)
  }

  private fun decodeJob(json: JsonObject): CloudJobSnapshot {
    require(json.int("schemaVersion") == SCHEMA_VERSION)
    val handle = CloudJobHandle(
      provider = CloudProvider.valueOf(json.requiredString("provider")),
      operation = CloudOperation.valueOf(json.requiredString("operation")),
      providerJobId = json.requiredString("providerJobId"),
      modelId = json.requiredString("modelId"),
      createdAtEpochMillis = json.requiredLong("createdAtEpochMillis"),
      expiresAtEpochMillis = json.long("expiresAtEpochMillis"),
      providerRequestId = json.string("handleRequestId"),
    )
    val state = CloudJobState.valueOf(json.requiredString("state"))
    val artifacts = (json["artifacts"] as? JsonArray).orEmpty().map { decodeArtifactReference(it as JsonObject) }
    val failure = (json["failure"] as? JsonObject)?.let(::decodeFailure)
    return CloudJobSnapshot(
      handle = handle,
      state = state,
      progressPercent = json.int("progressPercent"),
      safeStatusMessage = json.string("safeStatusMessage"),
      artifacts = artifacts,
      failure = failure,
      updatedAtEpochMillis = json.requiredLong("updatedAtEpochMillis"),
    )
  }

  private fun encodeFailure(failure: CloudJobFailure) = buildJsonObject {
    put("kind", failure.kind.name)
    put("safeMessage", failure.safeMessage)
    put("providerCode", failure.providerCode?.let(::JsonPrimitive) ?: JsonNull)
    put("retryable", failure.retryable)
  }

  private fun decodeFailure(json: JsonObject) = CloudJobFailure(
    kind = CloudProviderErrorKind.valueOf(json.requiredString("kind")),
    safeMessage = json.requiredString("safeMessage"),
    providerCode = json.string("providerCode"),
    retryable = json.boolean("retryable") ?: false,
  )

  private fun encodeArtifactReference(reference: CloudArtifactReference) = buildJsonObject {
    put("provider", reference.provider.name)
    put("kind", reference.kind.name)
    put("providerArtifactId", reference.providerArtifactId)
    put("mimeType", reference.mimeType)
    put("byteLength", reference.byteLength?.let(::JsonPrimitive) ?: JsonNull)
    put("expiresAtEpochMillis", reference.expiresAtEpochMillis?.let(::JsonPrimitive) ?: JsonNull)
    put("suggestedFileName", reference.suggestedFileName?.let(::JsonPrimitive) ?: JsonNull)
    put("providerRequestId", reference.providerRequestId?.let(::JsonPrimitive) ?: JsonNull)
    put("delivery", reference.delivery.name)
    put("providerStorageUri", reference.providerStorageUri?.let(::JsonPrimitive) ?: JsonNull)
  }

  private fun decodeArtifactReference(json: JsonObject) = CloudArtifactReference(
    provider = CloudProvider.valueOf(json.requiredString("provider")),
    kind = CloudArtifactKind.valueOf(json.requiredString("kind")),
    providerArtifactId = json.requiredString("providerArtifactId"),
    mimeType = json.requiredString("mimeType"),
    byteLength = json.long("byteLength"),
    expiresAtEpochMillis = json.long("expiresAtEpochMillis"),
    suggestedFileName = json.string("suggestedFileName"),
    providerRequestId = json.string("providerRequestId"),
    delivery = CloudArtifactDelivery.valueOf(json.string("delivery") ?: CloudArtifactDelivery.INLINE_BASE64.name),
    providerStorageUri = json.string("providerStorageUri"),
  )

  private fun encodeStoredArtifact(stored: CloudStoredArtifact) = buildJsonObject {
    put("schemaVersion", SCHEMA_VERSION)
    put("id", stored.id)
    put("reference", encodeArtifactReference(stored.reference))
    put("storedAtEpochMillis", stored.storedAtEpochMillis)
    put("retainUntilEpochMillis", stored.retainUntilEpochMillis)
    put("sha256", stored.sha256)
  }

  private fun readStoredArtifact(file: File): CloudStoredArtifact? = runCatching {
    if (!file.isFile || file.length() > MAX_ARTIFACT_METADATA_BYTES) return null
    val json = Json.parseToJsonElement(file.readText(Charsets.UTF_8)) as JsonObject
    require(json.int("schemaVersion") == SCHEMA_VERSION)
    CloudStoredArtifact(
      id = json.requiredString("id"),
      reference = decodeArtifactReference(json["reference"] as JsonObject),
      storedAtEpochMillis = json.requiredLong("storedAtEpochMillis"),
      retainUntilEpochMillis = json.requiredLong("retainUntilEpochMillis"),
      sha256 = json.requiredString("sha256"),
    )
  }.getOrNull()

  private fun requireValidArtifactId(id: String) {
    require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)) {
      "Invalid local artifact ID."
    }
  }

  private fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
      (it.toInt() and 0xff).toString(16).padStart(2, '0')
    }

  private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf(String::isNotBlank)

  private fun JsonObject.requiredString(key: String): String =
    string(key) ?: throw IllegalArgumentException("Missing required metadata field: $key")

  private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
  private fun JsonObject.requiredLong(key: String): Long =
    long(key) ?: throw IllegalArgumentException("Missing required numeric metadata field: $key")
  private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
  private fun JsonObject.boolean(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull

  private companion object {
    const val DIRECTORY_NAME = "cloud_async_work"
    const val SCHEMA_VERSION = 1
    const val MAX_JOB_METADATA_BYTES = 2L * 1024L * 1024L
    const val MAX_ARTIFACT_METADATA_BYTES = 256L * 1024L
    const val MAX_SUBMISSION_INTENT_BYTES = 16L * 1024L
    const val MAX_STORED_ARTIFACT_BYTES = 12L * 1024L * 1024L
    const val MAX_TOTAL_STORED_ARTIFACT_BYTES = 100L * 1024L * 1024L
  }
}

/**
 * Durable orchestration around a provider transport. Submission is never replayed. If local
 * persistence fails after provider acceptance, the exception carries the accepted snapshot so the
 * caller can preserve the handle rather than submitting again.
 */
@Singleton
class CloudJobCoordinator @Inject constructor(
  private val transport: CloudJobTransport,
  private val store: CloudJobStore,
) {
  suspend fun submit(request: CloudJobSubmission): CloudJobSnapshot {
    val intent = CloudJobSubmissionIntent(
      id = UUID.randomUUID().toString(),
      provider = request.provider,
      operation = request.operation,
      modelId = request.modelId,
      createdAtEpochMillis = System.currentTimeMillis(),
    )
    withContext(NonCancellable) { store.beginSubmission(intent) }
    val snapshot = try {
      transport.submit(request)
    } catch (failure: CloudJobSubmissionCancelledBeforeDispatchException) {
      withContext(NonCancellable) { store.markSubmissionNotDispatched(intent.id) }
      throw failure
    } catch (failure: CloudJobSubmissionNotDispatchedException) {
      withContext(NonCancellable) { store.markSubmissionNotDispatched(intent.id) }
      throw failure.cause ?: failure
    } catch (failure: CloudJobSubmissionRejectedException) {
      withContext(NonCancellable) { store.markSubmissionRejected(intent.id) }
      throw failure.cause ?: failure
    } catch (failure: Exception) {
      withContext(NonCancellable) { store.markSubmissionOutcomeUnknown(intent.id) }
      throw failure
    }
    try {
      withContext(NonCancellable) { store.completeSubmission(intent.id, snapshot) }
    } catch (failure: Exception) {
      throw CloudJobPersistenceException(snapshot, failure)
    }
    return snapshot
  }

  /** Submissions needing reconciliation are surfaced and never replayed. An ACCEPTED intent is
   * returned only when its provider handle is known but the local job snapshot is not yet durable.
   */
  suspend fun unresolvedSubmissions(): List<CloudJobSubmissionIntent> = store.unresolvedSubmissions()

  suspend fun get(handle: CloudJobHandle): CloudJobSnapshot {
    if (handle.expiresAtEpochMillis?.let { it <= System.currentTimeMillis() } == true) {
      store.pruneExpiredJobs()
      store.get(handle)?.let { return it }
      throw CloudProviderException(
        handle.provider, 410, "Provider interaction has expired and cannot be reconciled.",
      )
    }
    val snapshot = try {
      transport.get(handle)
    } catch (failure: CloudProviderException) {
      if (failure.normalizedError.httpStatus !in setOf(404, 410)) throw failure
      CloudJobSnapshot(
        handle = handle,
        state = CloudJobState.EXPIRED,
        safeStatusMessage = "Provider interaction is no longer available; it may have expired or been deleted.",
        updatedAtEpochMillis = System.currentTimeMillis().coerceAtLeast(handle.createdAtEpochMillis),
      )
    }
    persistAcceptedSnapshot(snapshot)
    return snapshot
  }

  suspend fun cancel(handle: CloudJobHandle): CloudJobSnapshot {
    val snapshot = transport.cancel(handle)
    persistAcceptedSnapshot(snapshot)
    return snapshot
  }

  suspend fun delete(handle: CloudJobHandle) {
    try {
      transport.delete(handle)
    } catch (failure: CloudProviderException) {
      if (failure.normalizedError.httpStatus !in setOf(404, 410)) throw failure
    }
    store.delete(handle)
  }

  suspend fun find(handle: CloudJobHandle): CloudJobSnapshot? = store.get(handle)

  suspend fun pendingJobs(): List<CloudJobSnapshot> {
    store.pruneExpiredJobs()
    return store.listNonTerminal()
  }

  suspend fun poll(
    handle: CloudJobHandle,
    policy: CloudJobPollPolicy = CloudJobPollPolicy(),
  ): CloudJobSnapshot {
    store.pruneExpiredJobs()
    var snapshot = store.get(handle) ?: get(handle)
    repeat(policy.maxPollAttempts) { attempt ->
      if (snapshot.state.isTerminal || snapshot.state == CloudJobState.UNKNOWN) return snapshot
      delay(policy.delayAfter(attempt))
      snapshot = get(handle)
    }
    return snapshot
  }

  private suspend fun persistAcceptedSnapshot(snapshot: CloudJobSnapshot) {
    try {
      withContext(NonCancellable) { store.save(snapshot) }
    } catch (failure: Exception) {
      throw CloudJobPersistenceException(snapshot, failure)
    }
  }
}

class CloudJobPersistenceException(
  val acceptedSnapshot: CloudJobSnapshot,
  cause: Throwable,
) : Exception(
  "The provider accepted the background job, but Gallery could not persist its handle. Do not resubmit; retain the returned job identity and reconcile it.",
  cause,
)

/**
 * Joins the provider-specific bounded downloader to Gallery-owned private storage. Retention is
 * always explicit at the call site; the provider's interaction TTL does not silently choose how
 * long a downloaded user artifact remains on-device.
 */
@Singleton
class CloudArtifactRepository @Inject constructor(
  private val transport: CloudArtifactTransport,
  private val store: CloudArtifactStore,
) {
  suspend fun downloadAndStore(
    reference: CloudArtifactReference,
    maxBytes: Long,
    retainUntilEpochMillis: Long,
  ): CloudStoredArtifact {
    if (reference.expiresAtEpochMillis?.let { it <= System.currentTimeMillis() } == true) {
      throw CloudProviderException(
        reference.provider, 410, "Provider artifact reference has expired and cannot be downloaded.",
      )
    }
    val content = transport.download(reference, maxBytes)
    return withContext(NonCancellable) { store.save(content, retainUntilEpochMillis) }
  }

  suspend fun get(id: String): CloudArtifactContent? = store.get(id)

  suspend fun list(): List<CloudStoredArtifact> = store.list()

  suspend fun delete(id: String) = store.delete(id)

  suspend fun pruneExpired(nowEpochMillis: Long = System.currentTimeMillis()): Int =
    store.pruneExpired(nowEpochMillis)
}

/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Runtime proof that the adapter's registered contract tests passed for this exact APK revision.
 * The app never contacts GitHub; CI packages the manifest beside the app's assets.
 */
class GalleryAdapterValidationEvidence private constructor(
  val commitSha: String,
  private val passedCaseIds: Set<String>,
) {
  fun covers(provider: CloudProvider, operation: CloudOperation, required: Set<GalleryAdapterTestCase>): Boolean =
    required.isNotEmpty() && required.all { it.name in passedCaseIds }

  fun coversCases(required: Set<GalleryAdapterTestCase>): Boolean =
    required.isNotEmpty() && required.all { it.name in passedCaseIds }

  companion object {
    @Volatile
    var current: GalleryAdapterValidationEvidence? = null
      private set

    fun installFromAssets(context: Context, expectedCommitSha: String): Boolean {
      current = null
      if (!expectedCommitSha.matches(Regex("[0-9a-f]{40}"))) return false
      val parsed = runCatching {
        context.assets.open("adapter-validation-evidence.json").bufferedReader().use { reader ->
          parse(reader.readText(), expectedCommitSha)
        }
      }.getOrNull() ?: return false
      current = parsed
      return true
    }

    internal fun installForTest(evidence: GalleryAdapterValidationEvidence?) {
      current = evidence
    }

    internal fun validForTest(commitSha: String, caseIds: Set<String>) =
      GalleryAdapterValidationEvidence(commitSha, caseIds)

    internal fun parse(json: String, expectedCommitSha: String): GalleryAdapterValidationEvidence {
      val root = Json.parseToJsonElement(json).jsonObject
      fun string(key: String) = root.getValue(key).jsonPrimitive.content
      fun int(key: String) = string(key).toInt()
      require(string("repository") == "bv9522/gallery") { "Adapter evidence repository is incorrect." }
      require(string("workflowRunId").isNotBlank()) { "Adapter evidence workflow run ID is missing." }
      require(string("sourceOfRequirements") == "CloudCapabilityDiscovery.kt:GalleryAdapterTestCase") {
        "Adapter evidence test registry is unexpected."
      }
      require(int("schemaVersion") == 1) { "Unsupported adapter evidence schema." }
      val commit = string("commitSha")
      require(commit.matches(Regex("[0-9a-f]{40}")) && commit == expectedCommitSha) {
        "Adapter evidence does not match the APK source revision."
      }
      require(string("overallStatus") == "passed") { "Adapter validation did not pass." }
      require(string("gradleTask") == ":app:testShizukuDebugUnitTest") {
        "Adapter evidence came from an unexpected test task."
      }
      val tests = root.getValue("tests").jsonArray
      require(tests.size == int("requiredTestCount")) { "Adapter evidence test count is inconsistent." }
      require(int("passedTestCount") == tests.size) { "Not all required adapter tests passed." }
      require(root.getValue("errors").jsonArray.isEmpty()) { "Adapter evidence contains validation errors." }
      val expectedCases = GalleryAdapterTestCase.entries.associateBy { it.name }
      val ids = linkedSetOf<String>()
      tests.forEach { element ->
        val test = element.jsonObject
        fun field(key: String) = test.getValue(key).jsonPrimitive.content
        require(field("status") == "passed") { "A required adapter test did not pass." }
        val registered = expectedCases[field("id")]
          ?: error("Adapter evidence contains an unknown test identifier.")
        require(field("class") == registered.testClassSimpleName &&
          field("method") == registered.testMethodName) {
          "Adapter evidence test identity does not match the registered test."
        }
        require(field("resultFile").endsWith(".xml")) { "Adapter test result file is missing." }
        require(ids.add(field("id"))) { "Adapter evidence contains duplicate test identifiers." }
      }
      require(ids == expectedCases.keys) { "Adapter evidence does not exactly match the current required test registry." }
      return GalleryAdapterValidationEvidence(commit, ids)
    }
  }
}

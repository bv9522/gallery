/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryAdapterValidationEvidenceTest {
  private val sha = "0123456789abcdef0123456789abcdef01234567"

  @After
  fun clearEvidence() {
    GalleryAdapterValidationEvidence.installForTest(null)
  }

  @Test
  fun missingEvidenceFailsClosed() {
    GalleryAdapterValidationEvidence.installForTest(null)
    assertFalse(GalleryAdapterValidationEvidence.current?.coversCases(setOf(GalleryAdapterTestCase.GEMINI_TEXT_JSON)) == true)
  }

  @Test
  fun adapterCannotClaimTestedStatusWithoutMatchingRuntimeEvidence() {
    val contract = GalleryAdapterRegistry.default.contract(
      CloudProvider.OPENROUTER, CloudOperation.TEXT_CONVERSATION,
    )!!
    GalleryAdapterValidationEvidence.installForTest(null)
    assertFalse(contract.completeAndTested)
    GalleryAdapterValidationEvidence.installForTest(
      GalleryAdapterValidationEvidence.validForTest(
        sha, contract.testCoverage.map { it.name }.toSet(),
      ),
    )
    assertTrue(contract.completeAndTested)
  }

  @Test
  fun validEvidenceCoversOnlyPassedRegisteredCases() {
    val evidence = GalleryAdapterValidationEvidence.validForTest(sha, setOf(GalleryAdapterTestCase.GEMINI_TEXT_JSON.name))
    assertTrue(evidence.coversCases(setOf(GalleryAdapterTestCase.GEMINI_TEXT_JSON)))
    assertFalse(evidence.coversCases(setOf(GalleryAdapterTestCase.GEMINI_TEXT_JSON, GalleryAdapterTestCase.GEMINI_TEXT_STREAM)))
  }

  @Test
  fun malformedFailedStaleAndIncompleteManifestsAreRejected() {
    val valid = manifest()
    GalleryAdapterValidationEvidence.parse(valid, sha)
    listOf(
      "{broken",
      manifest(status = "failed"),
      manifest(commit = "ffffffffffffffffffffffffffffffffffffffff"),
      manifest(passed = false),
      manifest(missingCase = true),
    ).forEach { candidate ->
      val rejected = runCatching { GalleryAdapterValidationEvidence.parse(candidate, sha) }
      assertTrue("Invalid evidence must be rejected", rejected.isFailure)
    }
  }

  private fun manifest(
    status: String = "passed",
    commit: String = sha,
    passed: Boolean = true,
    missingCase: Boolean = false,
  ): String {
    val cases = GalleryAdapterTestCase.entries.filterNot {
      missingCase && it == GalleryAdapterTestCase.GEMINI_TEXT_JSON
    }
    val tests = cases.joinToString(",") { test ->
      """{"id":"${test.name}","class":"${test.testClassSimpleName}","method":"${test.testMethodName}","status":"passed","resultFile":"TEST-results.xml"}"""
    }
    val count = cases.size
    return """{
      "schemaVersion":1,
      "repository":"bv9522/gallery",
      "commitSha":"$commit",
      "workflowRunId":"12345",
      "gradleTask":":app:testShizukuDebugUnitTest",
      "sourceOfRequirements":"CloudCapabilityDiscovery.kt:GalleryAdapterTestCase",
      "overallStatus":"$status",
      "requiredTestCount":${GalleryAdapterTestCase.entries.size},
      "passedTestCount":${if (passed) count else count - 1},
      "tests":[$tests],
      "errors":${if (status == "passed" && passed && !missingCase) "[]" else """["invalid evidence"]"""}
    }"""
  }
}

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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudPickerManifestLifecycleTest {
  private fun manifest(
    id: String,
    runId: String = "run-$id",
    provider: CloudProvider = CloudProvider.GEMINI_DEVELOPER,
    dismissedAt: Long = 0,
    acknowledgedAt: Long = 0,
  ) = CloudPickerChangeManifest(
    manifestId = id,
    runId = runId,
    provider = provider,
    createdAtEpochMillis = 100,
    entries = listOf(CloudPickerManifestEntry(
      category = "CHANGED",
      provider = provider,
      exactModelId = "models/$id",
      snapshotId = "snapshot-$id",
      observedAtEpochMillis = 100,
      changeEventIds = emptyList(),
      discoveryId = "discovery-$id",
      unresolvedFields = emptySet(),
      sourceReferences = emptyList(),
      fieldChanges = emptyList(),
    )),
    dismissedAtEpochMillis = dismissedAt,
    acknowledgedAtEpochMillis = acknowledgedAt,
  )

  @Test
  fun newMeaningfulManifestIsEligibleOnRefreshAndLifecycleReconciliation() {
    val newManifest = manifest("new")
    assertEquals(
      newManifest,
      findRefreshManifestForAutomaticPresentation(listOf(newManifest), "run-new", CloudProvider.GEMINI_DEVELOPER),
    )
    assertEquals(
      newManifest,
      selectPickerManifestForLifecycle(listOf(newManifest), null, setOf("new")),
    )
  }

  @Test
  fun dismissedManifestCannotReactivateOnRefreshResumeOrViewModelRecreation() {
    val dismissed = manifest("dismissed", dismissedAt = 200)
    val priorRefreshAssignment = findRefreshManifestForAutomaticPresentation(
      listOf(dismissed), "run-dismissed", CloudProvider.GEMINI_DEVELOPER,
    )
    val repeatedRefresh = findRefreshManifestForAutomaticPresentation(
      listOf(dismissed), "run-dismissed", CloudProvider.GEMINI_DEVELOPER,
    )
    val directRefreshAssignment = selectPickerManifestAfterRefresh(
      manifests = listOf(dismissed),
      refreshedManifest = dismissed,
      activeManifestId = null,
      eligibleManifestIds = emptySet(),
    )
    val resumedReconciliation = selectPickerManifestForLifecycle(
      listOf(dismissed), activeManifestId = null, eligibleManifestIds = setOf("dismissed"),
    )
    val recreatedViewModel = selectPickerManifestForLifecycle(
      listOf(dismissed), activeManifestId = null, eligibleManifestIds = setOf("dismissed"),
    )

    assertNull(priorRefreshAssignment)
    assertNull(repeatedRefresh)
    assertNull(directRefreshAssignment)
    assertNull(resumedReconciliation)
    assertNull(recreatedViewModel)
  }

  @Test
  fun subsequentNewManifestCanActivateWithoutReactivatingDismissedHistory() {
    val dismissed = manifest("old", dismissedAt = 200)
    val fresh = manifest("fresh", runId = "run-fresh")
    val manifests = listOf(fresh, dismissed)

    assertEquals(fresh, findRefreshManifestForAutomaticPresentation(
      manifests, "run-fresh", CloudProvider.GEMINI_DEVELOPER,
    ))
    assertEquals(fresh, selectPickerManifestForLifecycle(
      manifests, activeManifestId = null, eligibleManifestIds = setOf("fresh", "old"),
    ))
    assertEquals(listOf("fresh", "old"), manifests.map { it.manifestId })
  }

  @Test
  fun explicitReopenCanShowDismissedUnacknowledgedManifestButNotAcknowledgedOne() {
    val dismissed = manifest("dismissed", dismissedAt = 200)
    val acknowledged = manifest("acknowledged", acknowledgedAt = 200)

    assertEquals(dismissed, selectRecentPickerManifestForReopen(listOf(dismissed, acknowledged)))
    assertNull(selectRecentPickerManifestForReopen(listOf(acknowledged)))
  }

  @Test
  fun acknowledgedManifestNeverReappearsOnRefreshOrAutomaticReconciliation() {
    val acknowledged = manifest("acknowledged", acknowledgedAt = 200)
    assertNull(findRefreshManifestForAutomaticPresentation(
      listOf(acknowledged), "run-acknowledged", CloudProvider.GEMINI_DEVELOPER,
    ))
    assertNull(selectPickerManifestForLifecycle(
      listOf(acknowledged), activeManifestId = "acknowledged", eligibleManifestIds = setOf("acknowledged"),
    ))
    assertNull(selectRecentPickerManifestForReopen(listOf(acknowledged)))
  }

  @Test
  fun noChangeOrIncompleteRefreshWithoutManifestCreatesNoNotification() {
    assertNull(selectPickerManifestAfterRefresh(
      manifests = emptyList(),
      refreshedManifest = null,
      activeManifestId = null,
      eligibleManifestIds = emptySet(),
    ))
  }

  @Test
  fun explicitReopenSurvivesManifestReconciliationUntilUserActsOnIt() {
    val dismissed = manifest("dismissed", dismissedAt = 200)
    assertEquals(dismissed, selectPickerManifestForLifecycle(
      listOf(dismissed),
      activeManifestId = "dismissed",
      eligibleManifestIds = emptySet(),
      explicitlyReopenedManifestId = "dismissed",
    ))
    assertNull(selectPickerManifestForLifecycle(
      listOf(dismissed),
      activeManifestId = "dismissed",
      eligibleManifestIds = emptySet(),
    ))
  }

  @Test
  fun automaticReconciliationOnlyActivatesNewlyEligiblePickerManifest() {
    val unrelated = manifest("unrelated")
    val justRefreshed = manifest("refreshed", runId = "run-refreshed")
    assertNull(selectPickerManifestForLifecycle(
      listOf(unrelated, justRefreshed), null, eligibleManifestIds = setOf("refreshed"),
    ))
    assertEquals(justRefreshed, selectPickerManifestForLifecycle(
      listOf(unrelated, justRefreshed), null, eligibleManifestIds = setOf("refreshed", "unrelated"),
    ))
  }
}

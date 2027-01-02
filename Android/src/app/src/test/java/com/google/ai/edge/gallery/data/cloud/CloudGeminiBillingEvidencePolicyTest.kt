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

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudGeminiBillingEvidencePolicyTest {
  private fun evidence(
    provider: CloudProvider = CloudProvider.GEMINI_DEVELOPER,
    billingEnabled: Boolean? = true,
    checkedAt: Long = 10_000L,
  ) = CloudAccountEntitlementSnapshot(
    provider = provider,
    verificationStatus = CloudAccountVerificationStatus.VERIFIED,
    paidTierAccess = if (billingEnabled == true) CloudPaidTierAccess.ENABLED else CloudPaidTierAccess.DISABLED,
    paidUsageReadiness = if (billingEnabled == true) CloudPaidUsageReadiness.READY else CloudPaidUsageReadiness.BLOCKED,
    projectBillingEnabled = billingEnabled,
    evidenceSourceUrl = "https://cloud.google.com/billing/docs/reference/rest/v1/projects/getBillingInfo",
    checkedAtEpochMillis = checkedAt,
    explanation = "test evidence",
  )

  @Test
  fun freshEnabledProjectBillingEvidenceIsPreserved() {
    assertTrue(shouldPreserveFreshGeminiProjectBillingEvidence(evidence(), 10_001L))
  }

  @Test
  fun freshDisabledProjectBillingEvidenceIsPreserved() {
    assertTrue(shouldPreserveFreshGeminiProjectBillingEvidence(evidence(billingEnabled = false), 10_001L))
  }

  @Test
  fun staleProjectBillingEvidenceCanBeRefreshed() {
    val staleAt = 10_000L + 24L * 60L * 60L * 1000L + 1L
    assertFalse(shouldPreserveFreshGeminiProjectBillingEvidence(evidence(), staleAt))
  }

  @Test
  fun evidenceWithoutBillingObservationDoesNotBlockKeyOnlyRefresh() {
    assertFalse(shouldPreserveFreshGeminiProjectBillingEvidence(evidence(billingEnabled = null), 10_001L))
  }

  @Test
  fun evidenceForAnotherProviderDoesNotBlockGeminiRefresh() {
    assertFalse(
      shouldPreserveFreshGeminiProjectBillingEvidence(
        evidence(provider = CloudProvider.OPENROUTER),
        10_001L,
      )
    )
  }

  @Test
  fun futureDatedEvidenceIsNotPreserved() {
    assertFalse(shouldPreserveFreshGeminiProjectBillingEvidence(evidence(checkedAt = 10_002L), 10_001L))
  }

  @Test
  fun asyncVerificationResultIsAcceptedWhenCredentialVersionAndKeyMatch() {
    assertTrue(isCloudCatalogRefreshCurrent(3L, 3L, "same-key", "same-key"))
  }

  @Test
  fun asyncVerificationResultIsRejectedAfterCredentialVersionChanges() {
    assertFalse(isCloudCatalogRefreshCurrent(3L, 4L, "same-key", "same-key"))
  }

  @Test
  fun asyncVerificationResultIsRejectedAfterKeyReplacementOrRemoval() {
    assertFalse(isCloudCatalogRefreshCurrent(3L, 3L, "old-key", "new-key"))
    assertFalse(isCloudCatalogRefreshCurrent(3L, 4L, "old-key", null))
  }
}

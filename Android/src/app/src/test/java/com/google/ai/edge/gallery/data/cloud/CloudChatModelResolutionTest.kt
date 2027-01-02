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
import org.junit.Test

class CloudChatModelResolutionTest {
  private val model = CloudModel(
    provider = CloudProvider.GEMINI_DEVELOPER,
    id = "gemini-test-model",
    displayName = "Gemini test model",
  )

  @Test
  fun resolvesSelectedModelFromPickerCatalogImmediately() {
    val state = CloudCatalogUiState(
      snapshots = mapOf(
        CloudProvider.GEMINI_DEVELOPER to CloudCatalogSnapshot(
          provider = CloudProvider.GEMINI_DEVELOPER,
          models = listOf(model),
          fetchedAtEpochMillis = 1L,
        )
      )
    )

    assertEquals(
      CloudChatModelResolution.Ready(model),
      resolveCloudChatModel(state, model.provider, model.id),
    )
  }

  @Test
  fun navigationRestoresEnrichedTierBoundSelectionInsteadOfBareCatalogModel() {
    val enriched = model.copy(
      paidUsageEnabled = true,
      selectedEffectiveTier = CloudEffectiveTier.PAID,
      selectedCredentialFingerprint = "credential-fingerprint",
      selectedAccountEntitlement = CloudAccountEntitlementSnapshot(
        provider = CloudProvider.GEMINI_DEVELOPER,
        verificationStatus = CloudAccountVerificationStatus.VERIFIED,
        paidTierAccess = CloudPaidTierAccess.ENABLED,
        paidUsageReadiness = CloudPaidUsageReadiness.READY,
        projectBillingEnabled = true,
        generativeLanguageApiEnabled = true,
        apiKeyAllowedForGenerativeLanguage = true,
        evidenceSourceUrl = "https://cloud.google.com/",
        checkedAtEpochMillis = 10L,
        explanation = "verified test project",
      ),
    )
    val state = CloudCatalogUiState(
      snapshots = mapOf(
        CloudProvider.GEMINI_DEVELOPER to CloudCatalogSnapshot(
          provider = CloudProvider.GEMINI_DEVELOPER,
          models = listOf(model),
          fetchedAtEpochMillis = 1L,
        )
      ),
      selectedChatModel = enriched,
    )

    assertEquals(
      CloudChatModelResolution.Ready(enriched),
      resolveCloudChatModel(state, model.provider, model.id),
    )
  }

  @Test
  fun unresolvedSelectionRemainsExplicitlyLoadingUntilCatalogFinishes() {
    assertEquals(
      CloudChatModelResolution.Loading,
      resolveCloudChatModel(
        CloudCatalogUiState(loadingProviders = setOf(CloudProvider.GEMINI_DEVELOPER)),
        CloudProvider.GEMINI_DEVELOPER,
        model.id,
      ),
    )
  }

  @Test
  fun unresolvedSelectionReportsCatalogErrorInsteadOfBlankRoute() {
    assertEquals(
      CloudChatModelResolution.Failed("Cloud model details could not be loaded: offline"),
      resolveCloudChatModel(
        CloudCatalogUiState(errors = mapOf(CloudProvider.GEMINI_DEVELOPER to "offline")),
        CloudProvider.GEMINI_DEVELOPER,
        model.id,
      ),
    )
  }

  @Test
  fun invalidRouteIsAVisibleFailure() {
    assertEquals(
      CloudChatModelResolution.Failed("The requested cloud chat could not be opened."),
      resolveCloudChatModel(CloudCatalogUiState(), null, model.id),
    )
  }
}

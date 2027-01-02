/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.modelmanager

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.ai.edge.gallery.data.cloud.CloudAccountEntitlementSnapshot
import com.google.ai.edge.gallery.data.cloud.CloudAccountVerificationStatus
import com.google.ai.edge.gallery.data.cloud.CloudFreeTierAvailability
import com.google.ai.edge.gallery.data.cloud.CloudFreeTierEvidence
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelPricing
import com.google.ai.edge.gallery.data.cloud.CloudPaidTierAccess
import com.google.ai.edge.gallery.data.cloud.CloudPaidUsageReadiness
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.PricingClass
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudModelPickerPricingFilterInstrumentedTest {
  @get:Rule
  val composeRule = createComposeRule()

  private fun model(
    id: String,
    pricing: PricingClass,
    freeTier: Boolean = false,
    entitlement: CloudAccountEntitlementSnapshot? = null,
    paidUsageEnabled: Boolean = false,
  ) = CloudModel(
    provider = CloudProvider.OPENROUTER,
    id = id,
    displayName = id,
    pricing = CloudModelPricing(
      classification = pricing,
      requiresFundedAccount = if (pricing == PricingClass.FREE) false else null,
      freeTierEvidence = CloudFreeTierEvidence(
        availability = if (freeTier) CloudFreeTierAvailability.AVAILABLE else CloudFreeTierAvailability.NOT_AVAILABLE,
        observedAtEpochMillis = System.currentTimeMillis(),
        confidence = "HIGH",
      ),
      observedAtEpochMillis = System.currentTimeMillis(),
    ),
    selectedAccountEntitlement = entitlement,
    paidUsageEnabled = paidUsageEnabled,
  )

  private fun verifiedPaidEntitlement() = CloudAccountEntitlementSnapshot(
    provider = CloudProvider.OPENROUTER,
    verificationStatus = CloudAccountVerificationStatus.VERIFIED,
    paidTierAccess = CloudPaidTierAccess.ENABLED,
    paidUsageReadiness = CloudPaidUsageReadiness.READY,
    keySpendRemainingUsd = 10.0,
    effectiveBudgetRemainingUsd = 10.0,
    evidenceSourceUrl = "https://example.test/key",
    checkedAtEpochMillis = System.currentTimeMillis(),
    explanation = "Verified test entitlement.",
  )

  @Test
  fun pricingCategoryDisplaysOnlyFreeAndPaidChoices() {
    composeRule.setContent {
      MaterialTheme {
        CloudModelPickerModelList(
          listOf(model("free-model:free", PricingClass.UNKNOWN)),
          onModelSelected = { _, _ -> },
        )
      }
    }

    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    composeRule.onNodeWithTag("filter_category_PRICING").performClick()
    composeRule.onNodeWithTag("filter_options_PRICING").assertExists()
    composeRule.onNodeWithTag("filter_option_PRICING_FREE").assertExists()
    composeRule.onNodeWithTag("filter_option_PRICING_PAID").assertExists()
    composeRule.onNodeWithTag("filter_option_PRICING_UNKNOWN").assertDoesNotExist()
    assertEquals(2, composeRule.onAllNodesWithTag("filter_option_PRICING_FREE").fetchSemanticsNodes().size +
      composeRule.onAllNodesWithTag("filter_option_PRICING_PAID").fetchSemanticsNodes().size)
  }

  @Test
  fun dualTierAppearsInFreeUntilPaidConsentIsEnabledAndThenAppearsInPaid() {
    val dualFree = model("dual-tier", PricingClass.PAID, freeTier = true)
    val paidReady = model(
      "paid-only",
      PricingClass.PAID,
      entitlement = verifiedPaidEntitlement(),
      paidUsageEnabled = true,
    )
    composeRule.setContent {
      MaterialTheme {
        CloudModelPickerModelList(listOf(dualFree, paidReady)) { _, _ -> }
      }
    }

    composeRule.onNodeWithTag("filter_section_toggle").performClick()
    composeRule.onNodeWithTag("filter_category_PRICING").performClick()
    composeRule.onNodeWithTag("filter_option_PRICING_FREE").performClick()
    composeRule.onNodeWithTag("cloud_picker_list").performScrollToNode(hasTestTag("cloud_model_dual-tier"))
    composeRule.onNodeWithTag("cloud_model_dual-tier").assertExists()
    composeRule.onNodeWithTag("cloud_picker_list").performScrollToNode(hasTestTag("cloud_picker_result_count"))
    composeRule.onNodeWithTag("cloud_picker_result_count").assertExists()
    composeRule.onNodeWithTag("cloud_picker_list").performScrollToNode(hasTestTag("filter_category_PRICING"))
    composeRule.onNodeWithTag("filter_option_PRICING_FREE").performClick()
    composeRule.onNodeWithTag("filter_option_PRICING_PAID").performClick()
    composeRule.onNodeWithTag("cloud_picker_list").performScrollToNode(hasTestTag("cloud_model_paid-only"))
    composeRule.onNodeWithTag("cloud_model_paid-only").assertExists()
    composeRule.onNodeWithTag("cloud_picker_list").performScrollToNode(hasTestTag("cloud_model_dual-tier"))
    composeRule.onNodeWithTag("cloud_model_dual-tier").assertDoesNotExist()
  }
}

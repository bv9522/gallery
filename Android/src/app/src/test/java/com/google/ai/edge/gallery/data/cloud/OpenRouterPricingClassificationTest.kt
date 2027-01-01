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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

class OpenRouterPricingClassificationTest {
  @Test
  fun zeroInputAndOutputRatesAreFree() {
    assertEquals(PricingClass.FREE, classifyOpenRouterPricing(0.0, 0.0))
  }

  @Test
  fun anyPositiveRateIsPaid() {
    assertEquals(PricingClass.PAID, classifyOpenRouterPricing(0.0, 0.000001))
    assertEquals(PricingClass.PAID, classifyOpenRouterPricing(0.000001, 0.0))
    assertEquals(PricingClass.PAID, classifyOpenRouterPricing(0.000001, 0.000001))
  }

  @Test
  fun normalizedOpenRouterPricingRetainsAuxiliaryRateDimensions() {
    val item = Json.parseToJsonElement(
      """{"name":"Test model","pricing":{"prompt":"0.000001","completion":"0.000002","audio":"0.000003","audio_output":"0.000004","image":"0.000005"}}"""
    ) as JsonObject
    val model = normalizeOpenRouterPickerModel("provider/test-model", item)

    assertEquals(PricingClass.PAID, model.pricing.classification)
    assertEquals("MULTI_UNIT", model.pricing.pricingMode)
    assertEquals("USD", model.pricing.currencyCode)
    assertEquals(
      """{"audio":"0.000003","audio_output":"0.000004","image":"0.000005"}""",
      model.pricing.otherRatesJson,
    )
    assertEquals(CloudFreeTierAvailability.UNKNOWN, model.pricing.freeTierEvidence.availability)
    assertEquals(item["pricing"].toString(), model.pricing.sourceDetailsJson)
    assertNull(model.pricing.requiresFundedAccount)
  }

  @Test
  fun explicitFreeVariantHasSeparateFreeTierEvidenceButOtherZeroPriceDoesNot() {
    val freeItem = Json.parseToJsonElement(
      """{"name":"Free variant","pricing":{"prompt":"0","completion":"0"}}"""
    ) as JsonObject
    val freeVariant = normalizeOpenRouterPickerModel("provider/model:free", freeItem)

    assertEquals(PricingClass.FREE, freeVariant.pricing.classification)
    assertEquals(CloudFreeTierAvailability.AVAILABLE, freeVariant.pricing.freeTierEvidence.availability)
    assertEquals(false, freeVariant.pricing.requiresFundedAccount)

    val zeroItem = Json.parseToJsonElement(
      """{"name":"Zero price","pricing":{"prompt":"0","completion":"0"}}"""
    ) as JsonObject
    val zeroPrice = normalizeOpenRouterPickerModel("provider/zero-price", zeroItem)

    assertEquals(PricingClass.FREE, zeroPrice.pricing.classification)
    assertEquals(CloudFreeTierAvailability.UNKNOWN, zeroPrice.pricing.freeTierEvidence.availability)
    assertNull(zeroPrice.pricing.requiresFundedAccount)
  }

  @Test
  fun missingOrInvalidRatesAreUnknown() {
    assertEquals(PricingClass.UNKNOWN, classifyOpenRouterPricing(null, 0.0))
    assertEquals(PricingClass.UNKNOWN, classifyOpenRouterPricing(0.0, null))
    assertEquals(PricingClass.UNKNOWN, classifyOpenRouterPricing(-1.0, 0.0))
  }
}

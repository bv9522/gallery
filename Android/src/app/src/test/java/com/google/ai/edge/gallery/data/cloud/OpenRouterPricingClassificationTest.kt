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
  fun missingOrInvalidRatesAreUnknown() {
    assertEquals(PricingClass.UNKNOWN, classifyOpenRouterPricing(null, 0.0))
    assertEquals(PricingClass.UNKNOWN, classifyOpenRouterPricing(0.0, null))
    assertEquals(PricingClass.UNKNOWN, classifyOpenRouterPricing(-1.0, 0.0))
  }
}

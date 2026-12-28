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

import org.junit.Assert.assertThrows
import org.junit.Test

class CloudPricingAcknowledgementTest {
  private fun request(
    pricingClass: PricingClass,
    acknowledged: Boolean = false,
    observedAtEpochMillis: Long? = System.currentTimeMillis(),
  ) = CloudInferenceRequest(
    model = CloudModel(
      provider = CloudProvider.OPENROUTER,
      id = "provider/test-model",
      displayName = "Test model",
      pricing = CloudModelPricing(
        classification = pricingClass,
        observedAtEpochMillis = observedAtEpochMillis,
      ),
    ),
    messages = emptyList(),
    consentGranted = true,
    paidOrUnknownAcknowledged = acknowledged,
  )

  @Test
  fun freeModelDoesNotRequireAcknowledgement() {
    requirePricingAcknowledgement(request(PricingClass.FREE))
  }

  @Test
  fun paidModelRequiresAcknowledgement() {
    assertThrows(IllegalStateException::class.java) {
      requirePricingAcknowledgement(request(PricingClass.PAID))
    }
    requirePricingAcknowledgement(request(PricingClass.PAID, acknowledged = true))
  }

  @Test
  fun unknownPricingRequiresAcknowledgement() {
    assertThrows(IllegalStateException::class.java) {
      requirePricingAcknowledgement(request(PricingClass.UNKNOWN))
    }
    requirePricingAcknowledgement(request(PricingClass.UNKNOWN, acknowledged = true))
  }

  @Test
  fun missingStaleOrFutureDatedPricingNeverBypassesAcknowledgementAsFree() {
    val now = System.currentTimeMillis()
    val invalidObservations = listOf(
      null,
      now - 31L * 24L * 60L * 60L * 1_000L,
      now + 6L * 60L * 1_000L,
    )
    invalidObservations.forEach { observedAt ->
      val staleFree = request(PricingClass.FREE, observedAtEpochMillis = observedAt)
      assertThrows(IllegalStateException::class.java) {
        requirePricingAcknowledgement(staleFree, nowEpochMillis = now)
      }
      requirePricingAcknowledgement(
        staleFree.copy(paidOrUnknownAcknowledged = true),
        nowEpochMillis = now,
      )
      assertThrows(IllegalStateException::class.java) {
        requirePricingAcknowledgement(
          request(PricingClass.PAID, observedAtEpochMillis = observedAt),
          nowEpochMillis = now,
        )
      }
    }
  }
}

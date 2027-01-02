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

class CloudRetryAfterTest {
  @Test
  fun parsesDeltaSecondsAndClampsNegativeValues() {
    assertEquals(12L, parseCloudRetryAfterSeconds("12", nowEpochSeconds = 100L))
    assertEquals(0L, parseCloudRetryAfterSeconds("-4", nowEpochSeconds = 100L))
  }

  @Test
  fun parsesHttpDateRelativeToProvidedClock() {
    assertEquals(
      10L,
      parseCloudRetryAfterSeconds("Thu, 01 Jan 1970 00:01:50 GMT", nowEpochSeconds = 100L),
    )
  }

  @Test
  fun pastDateReturnsZeroAndMalformedValueReturnsNull() {
    assertEquals(
      0L,
      parseCloudRetryAfterSeconds("Thu, 01 Jan 1970 00:01:30 GMT", nowEpochSeconds = 100L),
    )
    assertNull(parseCloudRetryAfterSeconds("not-a-date", nowEpochSeconds = 100L))
  }
}

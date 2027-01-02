/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 */

package com.google.ai.edge.gallery.ui.modelmanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleCloudAuthorizationScopesTest {
  @Test
  fun requiresOnlyTheTwoReadOnlyScopesNeededByTheVerificationApis() {
    assertEquals(2, REQUIRED_GOOGLE_CLOUD_READ_ONLY_SCOPES.size)
    assertTrue(hasRequiredGoogleCloudReadOnlyScopes(REQUIRED_GOOGLE_CLOUD_READ_ONLY_SCOPES))
    assertFalse(hasRequiredGoogleCloudReadOnlyScopes(setOf(GOOGLE_CLOUD_PLATFORM_READ_ONLY_SCOPE)))
    assertFalse(hasRequiredGoogleCloudReadOnlyScopes(setOf(GOOGLE_CLOUD_BILLING_READ_ONLY_SCOPE)))
    assertFalse(hasRequiredGoogleCloudReadOnlyScopes(emptySet()))
  }
}

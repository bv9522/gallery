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

/** Least-privilege read scopes supported by the three APIs used for Gemini project verification. */
internal const val GOOGLE_CLOUD_PLATFORM_READ_ONLY_SCOPE =
  "https://www.googleapis.com/auth/cloud-platform.read-only"
internal const val GOOGLE_CLOUD_BILLING_READ_ONLY_SCOPE =
  "https://www.googleapis.com/auth/cloud-billing.readonly"

internal val REQUIRED_GOOGLE_CLOUD_READ_ONLY_SCOPES = setOf(
  GOOGLE_CLOUD_PLATFORM_READ_ONLY_SCOPE,
  GOOGLE_CLOUD_BILLING_READ_ONLY_SCOPE,
)

internal fun hasRequiredGoogleCloudReadOnlyScopes(grantedScopes: Set<String>): Boolean =
  REQUIRED_GOOGLE_CLOUD_READ_ONLY_SCOPES.all(grantedScopes::contains)

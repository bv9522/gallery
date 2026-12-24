/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.agent.capability

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryOperationApprovalPolicyTest {
  @Test
  fun onlyTheFiveApprovedImpactsRequireGalleryConfirmation() {
    val required = setOf(
      GalleryOperationImpact.FILE_DELETION,
      GalleryOperationImpact.FILE_MOVING,
      GalleryOperationImpact.FILE_GENERATION,
      GalleryOperationImpact.BACKGROUND_MEMORY_CLEAR,
      GalleryOperationImpact.APP_CACHE_TRIMMING,
    )

    assertEquals(required, GalleryOperationImpact.values().filterTo(mutableSetOf()) {
      GalleryOperationApprovalPolicy.requiresConfirmation(it)
    })
    assertTrue(required.all(GalleryOperationApprovalPolicy::requiresConfirmation))
    assertFalse(GalleryOperationApprovalPolicy.requiresConfirmation(GalleryOperationImpact.NON_DESTRUCTIVE))
  }

  @Test
  fun trustedCapabilityIdentityMapsEveryFileImpactAndKeepsOtherCapabilitiesNonDestructive() {
    val impacts = AndroidCapability.values().associateWith(GalleryOperationApprovalPolicy::impactFor)

    assertEquals(GalleryOperationImpact.FILE_DELETION, impacts.getValue(AndroidCapability.FILE_DELETE))
    assertEquals(GalleryOperationImpact.FILE_DELETION, impacts.getValue(AndroidCapability.DOCUMENT_TREE_DELETE))
    assertEquals(GalleryOperationImpact.FILE_MOVING, impacts.getValue(AndroidCapability.FILE_MOVE))
    assertEquals(GalleryOperationImpact.FILE_MOVING, impacts.getValue(AndroidCapability.DOCUMENT_TREE_RENAME))
    assertEquals(GalleryOperationImpact.FILE_GENERATION, impacts.getValue(AndroidCapability.FILE_CREATE))
    assertEquals(GalleryOperationImpact.FILE_GENERATION, impacts.getValue(AndroidCapability.DOCUMENT_TREE_WRITE))
    assertTrue(
      impacts.filterValues { it == GalleryOperationImpact.NON_DESTRUCTIVE }
        .keys.containsAll(setOf(AndroidCapability.VOLUME_CONTROL, AndroidCapability.NFC_WRITE)),
    )
    assertEquals(AndroidCapability.values().toSet(), impacts.keys)
  }

  @Test
  fun exactDeviceOperationMetadataDeterminesImpactAndUnknownOperationsFailClosed() {
    assertEquals(
      GalleryOperationImpact.BACKGROUND_MEMORY_CLEAR,
      GalleryOperationApprovalPolicy.impactForDeviceInspectionOperation("clear_background_memory"),
    )
    assertEquals(
      GalleryOperationImpact.APP_CACHE_TRIMMING,
      GalleryOperationApprovalPolicy.impactForDeviceInspectionOperation("delete_app_cache"),
    )
    assertEquals(
      GalleryOperationImpact.NON_DESTRUCTIVE,
      GalleryOperationApprovalPolicy.impactForDeviceInspectionOperation("device_memory_usage"),
    )
    try {
      GalleryOperationApprovalPolicy.impactForDeviceInspectionOperation("delete_app_cache ")
      throw AssertionError("Caller-controlled operation variants must not inherit an impact mapping.")
    } catch (_: IllegalArgumentException) {
      // Exact registered operation identity is required.
    }
  }
}

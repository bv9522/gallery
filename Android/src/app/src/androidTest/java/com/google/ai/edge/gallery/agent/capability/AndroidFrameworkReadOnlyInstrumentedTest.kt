/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */

package com.google.ai.edge.gallery.agent.capability

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.usb.UsbManager
import android.os.BatteryManager
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Read-only Android framework probes using synthetic data; no permissions or accessories are changed. */
@RunWith(AndroidJUnit4::class)
class AndroidFrameworkReadOnlyInstrumentedTest {
  private val context: Context
    get() = InstrumentationRegistry.getInstrumentation().targetContext

  @Test
  fun buildAndPackageManagerExposeCurrentAndroidIdentity() {
    val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)

    assertEquals("The test must inspect the Gallery target package.", context.packageName, packageInfo.packageName)
    assertFalse("Build manufacturer must be available.", Build.MANUFACTURER.isNullOrBlank())
    assertFalse("Build model must be available.", Build.MODEL.isNullOrBlank())
    assertTrue("Android API level must be positive.", Build.VERSION.SDK_INT > 0)
    assertTrue("The target package must have a positive version code.", packageInfo.longVersionCode > 0)
  }

  @Test
  fun batteryManagerAndStickyBatteryBroadcastReturnBoundedPlatformFacts() {
    val manager = context.getSystemService(BatteryManager::class.java)
    assertNotNull("BatteryManager should be available on a phone.", manager)

    val capacity = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    assertNotNull("The system battery service should provide its sticky state.", status)

    val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val hasValidCapacity = capacity in 0..100
    val hasValidBroadcast = level in 0..scale && scale > 0
    assertTrue("Neither BatteryManager nor ACTION_BATTERY_CHANGED supplied a bounded battery level.",
      hasValidCapacity || hasValidBroadcast)

    val plugged = status?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
    assertTrue("Plugged source must be absent or a documented platform value.",
      plugged == -1 || plugged == 0 || plugged == BatteryManager.BATTERY_PLUGGED_AC ||
        plugged == BatteryManager.BATTERY_PLUGGED_USB || plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS ||
        plugged == BatteryManager.BATTERY_PLUGGED_DOCK)
  }

  @Test
  fun androidControlArgumentValidationRunsAgainstDeviceAndroidRuntime() {
    val accepted = com.google.gson.JsonObject().apply {
      addProperty("operation", "dial_phone")
      addProperty("phone_number", "+1 (555) 010-1234")
    }
    val rejected = com.google.gson.JsonObject().apply {
      addProperty("operation", "dial_phone")
      addProperty("phone_number", "555-0100;123")
    }

    assertEquals(null, AndroidControlArguments.validate(accepted))
    assertTrue("Unsafe phone input must be rejected on-device.",
      AndroidControlArguments.validate(rejected).orEmpty().contains("phone_number"))
  }

  @Test
  fun cameraManagerEnumeratesMetadataWithoutOpeningCameraOrRequestingPermission() {
    val cameraPermissionBefore = context.checkSelfPermission(android.Manifest.permission.CAMERA)
    val manager = context.getSystemService(CameraManager::class.java)
    assertNotNull("CameraManager should be available.", manager)
    val cameraIds = manager.cameraIdList

    assertTrue("Camera enumeration must remain bounded.", cameraIds.size <= MAX_CAMERAS)
    cameraIds.forEach { cameraId ->
      assertFalse("Camera IDs must be non-empty.", cameraId.isBlank())
      val metadata = manager.getCameraCharacteristics(cameraId)
      val orientation = metadata.get(CameraCharacteristics.SENSOR_ORIENTATION)
      assertTrue("Sensor orientation is absent or a right angle.",
        orientation == null || orientation in setOf(0, 90, 180, 270))
      val facing = metadata.get(CameraCharacteristics.LENS_FACING)
      assertTrue("Lens facing is absent or one of the documented values.",
        facing == null || facing in setOf(
          CameraCharacteristics.LENS_FACING_FRONT,
          CameraCharacteristics.LENS_FACING_BACK,
          CameraCharacteristics.LENS_FACING_EXTERNAL,
        ))
    }
    assertEquals("Read-only metadata enumeration must not change CAMERA permission state.",
      cameraPermissionBefore, context.checkSelfPermission(android.Manifest.permission.CAMERA))
  }

  @Test
  fun usbManagerEnumeratesOnlyBoundedDeviceMetadataWithoutReadingSerials() {
    val manager = context.getSystemService(UsbManager::class.java)
    assertNotNull("UsbManager should be available.", manager)
    val devices = manager.deviceList

    assertTrue("USB enumeration must remain bounded.", devices.size <= MAX_USB_DEVICES)
    devices.forEach { (name, device) ->
      assertFalse("USB map key must be non-empty.", name.isBlank())
      assertFalse("USB device name must be non-empty.", device.deviceName.isBlank())
      assertTrue("USB vendor IDs must be unsigned 16-bit values.", device.vendorId in 0..0xffff)
      assertTrue("USB product IDs must be unsigned 16-bit values.", device.productId in 0..0xffff)
      // Intentionally do not call getSerialNumber(), request permission, or open a device.
    }
  }

  @Test
  fun parcelFileDescriptorPipeTransfersSyntheticBytesAndClosesCleanly() {
    val expected = ByteArray(512) { ((it * 31) % 256).toByte() }
    val pipe = ParcelFileDescriptor.createPipe()
    val actual = ByteArrayOutputStream(expected.size)
    try {
      ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { output -> output.write(expected) }
      ParcelFileDescriptor.AutoCloseInputStream(pipe[0]).use { input ->
        val buffer = ByteArray(128)
        while (true) {
          val count = input.read(buffer)
          if (count < 0) break
          actual.write(buffer, 0, count)
        }
      }
      assertTrue("The synthetic PFD transfer must preserve exact bytes.", expected.contentEquals(actual.toByteArray()))
      assertEquals(expected.size, actual.size())
    } finally {
      // AutoClose streams own both descriptors; close idempotently if construction or I/O failed.
      pipe.forEach { runCatching { it.close() } }
    }
  }

  private companion object {
    const val MAX_CAMERAS = 64
    const val MAX_USB_DEVICES = 64
  }
}

/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.agent.coordinator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeCommandCatalogTest {
  @Test
  fun everyVisibleNativeCommandResolvesToItsDeclaredOperation() {
    val resolver = DeterministicIntentResolver()

    NativeCommandCatalog.suggestions.forEach { suggestion ->
      val resolution = resolver.resolve(suggestion.prompt)
      assertTrue(
        "Command '${suggestion.label}' must resolve deterministically.",
        resolution is IntentResolution.Resolved,
      )
      assertEquals(
        suggestion.operationId,
        (resolution as IntentResolution.Resolved).request.operationId,
      )
    }
  }

  @Test
  fun catalogIdentityAndDisplayFieldsAreUniqueAndNonBlank() {
    val suggestions = NativeCommandCatalog.suggestions
    assertTrue(
      suggestions.all {
        it.operationId.isNotBlank() && it.label.isNotBlank() && it.prompt.isNotBlank()
      }
    )
    assertEquals(suggestions.size, suggestions.map { it.operationId }.toSet().size)
    assertEquals(suggestions.size, suggestions.map { it.label }.toSet().size)
  }

  @Test
  fun visibleCommandPromptsAreUnique() {
    assertEquals(
      NativeCommandCatalog.suggestions.size,
      NativeCommandCatalog.suggestions.map { it.prompt }.toSet().size,
    )
  }

  @Test
  fun catalogRoutesMatchExactProviderAndOperationContracts() {
    val expectedDispatch = mapOf(
      "android.system.launch_app_by_package" to ("android_system_controls" to "launch_app"),
      "android.system.speak_text" to ("android_system_controls" to "speak_text"),
      "android.system.open_url" to ("android_system_controls" to "open_url"),
      "android.system.set_volume" to ("android_system_controls" to "set_volume"),
      "android.system.set_display_brightness" to ("android_system_controls" to "set_display_brightness"),
      "android.system.vibrate_short" to ("android_system_controls" to "vibrate"),
      "android.system.wake_lock_acquire_bounded" to ("android_system_controls" to "set_wake_lock"),
      "android.system.wake_lock_release" to ("android_system_controls" to "set_wake_lock"),
      "android.system.flashlight_on" to ("android_system_controls" to "set_flashlight"),
      "android.system.flashlight_off" to ("android_system_controls" to "set_flashlight"),
      "android.system.open_wifi_settings" to ("android_system_controls" to "wifi_open_settings"),
      "android.device.capability_status" to ("android_device_info" to "status"),
      "android.downloads.status" to ("android_downloads" to "download_status"),
      "termux_api.battery_status" to ("termux_api" to "battery_status"),
      "termux_api.volume_status" to ("termux_api" to "volume_status"),
      "termux_api.set_volume" to ("termux_api" to "set_volume"),
      "termux_api.flashlight_on" to ("termux_api" to "set_flashlight"),
      "termux_api.flashlight_off" to ("termux_api" to "set_flashlight"),
      "termux_api.nfc_read" to ("termux_api" to "nfc_read"),
      "termux_api.nfc_write" to ("termux_api" to "nfc_write"),
      "termux_api.location_once" to ("termux_api" to "location"),
      "termux_api.wifi_connection_info" to ("termux_api" to "wifi_connection_info"),
      "termux_api.wifi_last_scan" to ("termux_api" to "wifi_last_scan"),
      "termux_api.infrared_frequencies" to ("termux_api" to "infrared_frequencies"),
      "termux_api.sensor_list" to ("termux_api" to "sensor_list"),
      "termux_api.camera_info" to ("termux_api" to "camera_info"),
      "termux_api.status" to ("termux_api" to "status"),
      "android.device.battery_status" to ("android_device_info" to "battery_status"),
      "android.device.info" to ("android_device_info" to "device_info"),
      "android.device.volume_status" to ("android_device_info" to "volume_status"),
      "android.device.audio_devices" to ("android_device_info" to "audio_devices"),
      "android.device.wake_lock_status" to ("android_device_info" to "wake_lock_status"),
      "android.device.display_brightness" to ("android_device_info" to "display_brightness"),
    )
    assertEquals(NativeCommandCatalog.suggestions.map { it.operationId }.toSet(), expectedDispatch.keys)

    val resolver = DeterministicIntentResolver()
    NativeCommandCatalog.suggestions.forEach { suggestion ->
      val request = (resolver.resolve(suggestion.prompt) as IntentResolution.Resolved).request
      val (expectedTool, expectedOperation) = expectedDispatch.getValue(suggestion.operationId)
      assertEquals("Provider for ${suggestion.operationId}", expectedTool, request.toolName)
      assertEquals(
        "Operation for ${suggestion.operationId}",
        expectedOperation,
        request.arguments.get("operation")?.asString,
      )
    }
  }

  @Test
  fun suggestionsAreSortedAlphabeticallyByVisibleLabel() {
    val labels = NativeCommandCatalog.suggestions.map { it.label }
    assertEquals(labels.sortedBy { it.lowercase() }, labels)
  }
}

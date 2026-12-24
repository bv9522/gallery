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
  private val expectedLabels = listOf(
    "App Data Size",
    "App Memory Usage",
    "App Wake-Lock Status",
    "Audio Devices",
    "Available Sensors",
    "Battery Status",
    "Brief Vibration",
    "Brightness Status",
    "Camera Hardware Info",
    "Clear Background Memory",
    "Delete App Cache",
    "Device Information",
    "Device Memory Usage",
    "Foreground Activity",
    "Get My Location",
    "IR Frequency Support",
    "Keep Awake for 30 Seconds",
    "Launch App by Package",
    "Native Capability Status",
    "Network Interfaces",
    "Open a Web URL",
    "Open Wi-Fi Settings",
    "Read NFC Tag",
    "Release App Wake Lock",
    "Running Processes",
    "Set Brightness to 50%",
    "Set Media Volume",
    "Speak Text",
    "Storage Overview",
    "System Uptime",
    "Termux API Status",
    "Termux Wi-Fi Details",
    "Termux Wi-Fi Scan Results",
    "Turn Flashlight Off",
    "Turn Flashlight On",
    "Write NFC Text",
  )

  private val expectedDispatch = mapOf(
    "android.device_inspection.app_data_size" to ("android_device_inspection" to "app_data_size"),
    "android.device_inspection.app_memory_usage" to ("android_device_inspection" to "app_memory_usage"),
    "android.device.wake_lock_status" to ("android_device_info" to "wake_lock_status"),
    "android.device.audio_devices" to ("android_device_info" to "audio_devices"),
    "termux_api.sensor_list" to ("termux_api" to "sensor_list"),
    "android.device.battery_status" to ("android_device_info" to "battery_status"),
    "android.system.vibrate_short" to ("android_system_controls" to "vibrate"),
    "android.device.display_brightness" to ("android_device_info" to "display_brightness"),
    "termux_api.camera_info" to ("termux_api" to "camera_info"),
    "android.device_inspection.clear_background_memory" to ("android_device_inspection" to "clear_background_memory"),
    "android.device_inspection.delete_app_cache" to ("android_device_inspection" to "delete_app_cache"),
    "android.device.info" to ("android_device_info" to "device_info"),
    "android.device_inspection.device_memory_usage" to ("android_device_inspection" to "device_memory_usage"),
    "android.device_inspection.foreground_activity" to ("android_device_inspection" to "foreground_activity"),
    "termux_api.location_once" to ("termux_api" to "location"),
    "termux_api.infrared_frequencies" to ("termux_api" to "infrared_frequencies"),
    "android.system.wake_lock_acquire_bounded" to ("android_system_controls" to "set_wake_lock"),
    "android.system.launch_app_by_package" to ("android_system_controls" to "launch_app"),
    "android.device.capability_status" to ("android_device_info" to "status"),
    "android.device_inspection.network_interfaces" to ("android_device_inspection" to "network_interfaces"),
    "android.system.open_url" to ("android_system_controls" to "open_url"),
    "android.system.open_wifi_settings" to ("android_system_controls" to "wifi_open_settings"),
    "termux_api.nfc_read" to ("termux_api" to "nfc_read"),
    "android.system.wake_lock_release" to ("android_system_controls" to "set_wake_lock"),
    "android.device_inspection.running_processes" to ("android_device_inspection" to "running_processes"),
    "android.system.set_display_brightness" to ("android_system_controls" to "set_display_brightness"),
    "android.system.set_volume" to ("android_system_controls" to "set_volume"),
    "android.system.speak_text" to ("android_system_controls" to "speak_text"),
    "android.device_inspection.storage_overview" to ("android_device_inspection" to "storage_overview"),
    "android.device_inspection.system_uptime" to ("android_device_inspection" to "system_uptime"),
    "termux_api.status" to ("termux_api" to "status"),
    "termux_api.wifi_connection_info" to ("termux_api" to "wifi_connection_info"),
    "termux_api.wifi_last_scan" to ("termux_api" to "wifi_last_scan"),
    "android.system.flashlight_off" to ("android_system_controls" to "set_flashlight"),
    "android.system.flashlight_on" to ("android_system_controls" to "set_flashlight"),
    "termux_api.nfc_write" to ("termux_api" to "nfc_write"),
  )

  @Test
  fun exactOwnerConfirmedCatalogIsFlatAlphabeticalAndContainsThirtySixCommands() {
    val suggestions = NativeCommandCatalog.suggestions
    val labels = suggestions.map { it.label }

    assertEquals(36, suggestions.size)
    assertEquals(expectedLabels, labels)
    assertEquals(labels.sortedBy { it.lowercase() }, labels)
    assertTrue(suggestions.none { it.label == "Active Downloads" || it.label == "Volume Status" })
  }

  @Test
  fun everyVisibleNativeCommandResolvesToItsDeclaredRegisteredOperation() {
    val resolver = DeterministicIntentResolver()

    NativeCommandCatalog.suggestions.forEach { suggestion ->
      val resolution = resolver.resolve(suggestion.prompt)
      assertTrue(
        "Command '${suggestion.label}' must resolve deterministically.",
        resolution is IntentResolution.Resolved,
      )
      val request = (resolution as IntentResolution.Resolved).request
      assertEquals(suggestion.operationId, request.operationId)
      val (expectedTool, expectedOperation) = expectedDispatch.getValue(suggestion.operationId)
      assertEquals("Provider for ${suggestion.operationId}", expectedTool, request.toolName)
      assertEquals(
        "Operation for ${suggestion.operationId}",
        expectedOperation,
        request.arguments.get("operation")?.asString,
      )
    }
    assertEquals(NativeCommandCatalog.suggestions.map { it.operationId }.toSet(), expectedDispatch.keys)
  }

  @Test
  fun catalogIdentityAndDisplayFieldsAreUniqueAndNonBlank() {
    val suggestions = NativeCommandCatalog.suggestions
    assertTrue(suggestions.all { it.operationId.isNotBlank() && it.label.isNotBlank() && it.prompt.isNotBlank() })
    assertEquals(suggestions.size, suggestions.map { it.operationId }.toSet().size)
    assertEquals(suggestions.size, suggestions.map { it.label }.toSet().size)
    assertEquals(suggestions.size, suggestions.map { it.prompt }.toSet().size)
  }
}

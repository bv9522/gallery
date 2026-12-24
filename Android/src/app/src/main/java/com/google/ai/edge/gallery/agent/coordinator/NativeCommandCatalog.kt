/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.agent.coordinator

/** Flat, user-visible commands with one deterministic operation per suggestion. */
data class NativeCommandSuggestion(
  val operationId: String,
  val label: String,
  val prompt: String,
)

object NativeCommandCatalog {
  val suggestions = listOf(
    NativeCommandSuggestion(
      operationId = "android.device_inspection.app_data_size",
      label = "App Data Size",
      prompt = "app data size for package com.android.settings",
    ),
    NativeCommandSuggestion(
      operationId = "android.device_inspection.app_memory_usage",
      label = "App Memory Usage",
      prompt = "app memory usage for package com.android.settings",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.wake_lock_status",
      label = "App Wake-Lock Status",
      prompt = "wake lock status",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.audio_devices",
      label = "Audio Devices",
      prompt = "audio devices",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.sensor_list",
      label = "Available Sensors",
      prompt = "list phone sensors",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.battery_status",
      label = "Battery Status",
      prompt = "battery status",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.vibrate_short",
      label = "Brief Vibration",
      prompt = "vibrate briefly",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.display_brightness",
      label = "Brightness Status",
      prompt = "display brightness",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.camera_info",
      label = "Camera Hardware Info",
      prompt = "camera info",
    ),
    NativeCommandSuggestion(
      operationId = "android.device_inspection.clear_background_memory",
      label = "Clear Background Memory",
      prompt = "clear background memory",
    ),
    NativeCommandSuggestion(
      operationId = "android.device_inspection.delete_app_cache",
      label = "Delete App Cache",
      prompt = "delete app cache",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.info",
      label = "Device Information",
      prompt = "device information",
    ),
    NativeCommandSuggestion(
      operationId = "android.device_inspection.device_memory_usage",
      label = "Device Memory Usage",
      prompt = "device memory usage",
    ),
    NativeCommandSuggestion(
      operationId = "android.device_inspection.foreground_activity",
      label = "Foreground Activity",
      prompt = "foreground activity",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.location_once",
      label = "Get My Location",
      prompt = "get my location",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.infrared_frequencies",
      label = "IR Frequency Support",
      prompt = "infrared frequencies",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.wake_lock_acquire_bounded",
      label = "Keep Awake for 30 Seconds",
      prompt = "keep phone awake for 30 seconds",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.launch_app_by_package",
      label = "Launch App by Package",
      prompt = "launch app package com.android.settings",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.capability_status",
      label = "Native Capability Status",
      prompt = "native capability status",
    ),
    NativeCommandSuggestion(
      operationId = "android.device_inspection.network_interfaces",
      label = "Network Interfaces",
      prompt = "network interfaces",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.open_url",
      label = "Open a Web URL",
      prompt = "open https://example.com",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.open_wifi_settings",
      label = "Open Wi-Fi Settings",
      prompt = "open wifi settings",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.nfc_read",
      label = "Read NFC Tag",
      prompt = "termux read nfc tag",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.wake_lock_release",
      label = "Release App Wake Lock",
      prompt = "release app wake lock",
    ),
    NativeCommandSuggestion(
      operationId = "android.device_inspection.running_processes",
      label = "Running Processes",
      prompt = "running processes",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.set_display_brightness",
      label = "Set Brightness to 50%",
      prompt = "set brightness to 50 percent",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.set_volume",
      label = "Set Media Volume",
      prompt = "set media volume to 5",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.speak_text",
      label = "Speak Text",
      prompt = "say Hello there",
    ),
    NativeCommandSuggestion(
      operationId = "android.device_inspection.storage_overview",
      label = "Storage Overview",
      prompt = "storage overview",
    ),
    NativeCommandSuggestion(
      operationId = "android.device_inspection.system_uptime",
      label = "System Uptime",
      prompt = "system uptime",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.status",
      label = "Termux API Status",
      prompt = "termux api status",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.wifi_connection_info",
      label = "Termux Wi-Fi Details",
      prompt = "termux wifi connection info",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.wifi_last_scan",
      label = "Termux Wi-Fi Scan Results",
      prompt = "termux wifi scan results",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.flashlight_off",
      label = "Turn Flashlight Off",
      prompt = "turn off flashlight",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.flashlight_on",
      label = "Turn Flashlight On",
      prompt = "turn on flashlight",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.nfc_write",
      label = "Write NFC Text",
      prompt = "termux write nfc tag with text Hello there",
    ),
  ).sortedBy { it.label.lowercase() }
}

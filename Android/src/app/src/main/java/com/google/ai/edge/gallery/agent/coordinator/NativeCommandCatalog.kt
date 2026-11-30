/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.agent.coordinator

/** Small, user-visible set of commands guaranteed to match deterministic intent aliases. */
data class NativeCommandSuggestion(
  val operationId: String,
  val label: String,
  val prompt: String,
)

object NativeCommandCatalog {
  val suggestions = listOf(
    NativeCommandSuggestion(
      operationId = "android.system.launch_app_by_package",
      label = "Launch app by package",
      prompt = "launch app package com.android.settings",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.speak_text",
      label = "Speak text",
      prompt = "say Hello there",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.open_url",
      label = "Open a web URL",
      prompt = "open https://example.com",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.set_volume",
      label = "Set media volume",
      prompt = "set media volume to 5",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.set_display_brightness",
      label = "Set brightness to 50%",
      prompt = "set brightness to 50 percent",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.vibrate_short",
      label = "Brief vibration",
      prompt = "vibrate briefly",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.wake_lock_acquire_bounded",
      label = "Keep awake for 30 seconds",
      prompt = "keep phone awake for 30 seconds",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.wake_lock_release",
      label = "Release app wake lock",
      prompt = "release app wake lock",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.flashlight_on",
      label = "Turn flashlight on",
      prompt = "turn on flashlight",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.flashlight_off",
      label = "Turn flashlight off",
      prompt = "turn off flashlight",
    ),
    NativeCommandSuggestion(
      operationId = "android.system.open_wifi_settings",
      label = "Open Wi-Fi settings",
      prompt = "open wifi settings",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.capability_status",
      label = "Native capability status",
      prompt = "native capability status",
    ),
    NativeCommandSuggestion(
      operationId = "android.downloads.status",
      label = "Active downloads",
      prompt = "active downloads",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.battery_status",
      label = "Termux battery status",
      prompt = "termux battery status",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.volume_status",
      label = "Termux volume status",
      prompt = "termux volume status",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.set_volume",
      label = "Set Termux music volume",
      prompt = "termux set music volume to 5",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.flashlight_on",
      label = "Termux flashlight on",
      prompt = "termux flashlight on",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.flashlight_off",
      label = "Termux flashlight off",
      prompt = "termux flashlight off",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.nfc_read",
      label = "Read NFC tag",
      prompt = "termux read nfc tag",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.nfc_write",
      label = "Write NFC text",
      prompt = "termux write nfc tag with text Hello there",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.battery_status",
      label = "Termux battery status",
      prompt = "termux battery status",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.volume_status",
      label = "Termux volume status",
      prompt = "termux volume status",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.set_volume",
      label = "Set Termux music volume",
      prompt = "termux set music volume to 5",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.flashlight_on",
      label = "Termux flashlight on",
      prompt = "termux flashlight on",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.flashlight_off",
      label = "Termux flashlight off",
      prompt = "termux flashlight off",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.nfc_read",
      label = "Read NFC tag",
      prompt = "termux read nfc tag",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.nfc_write",
      label = "Write NFC text",
      prompt = "termux write nfc tag with text Hello there",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.location_once",
      label = "Get my location",
      prompt = "get my location",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.wifi_connection_info",
      label = "Termux Wi-Fi details",
      prompt = "termux wifi connection info",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.wifi_last_scan",
      label = "Termux Wi-Fi scan results",
      prompt = "termux wifi scan results",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.infrared_frequencies",
      label = "IR frequency support",
      prompt = "infrared frequencies",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.sensor_list",
      label = "Available sensors",
      prompt = "list phone sensors",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.camera_info",
      label = "Camera hardware info",
      prompt = "camera info",
    ),
    NativeCommandSuggestion(
      operationId = "termux_api.status",
      label = "Termux:API status",
      prompt = "termux api status",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.battery_status",
      label = "Battery status",
      prompt = "battery status",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.info",
      label = "Device information",
      prompt = "device info",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.volume_status",
      label = "Volume status",
      prompt = "volume status",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.audio_devices",
      label = "Audio devices",
      prompt = "audio devices",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.wake_lock_status",
      label = "App wake-lock status",
      prompt = "wake lock status",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.display_brightness",
      label = "Brightness status",
      prompt = "display brightness",
    ),
  )
}

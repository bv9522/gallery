/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.agent.coordinator

import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeterministicIntentResolverTest {
  private val resolver = DeterministicIntentResolver()

  @Test
  fun resolvesBatteryAliasesToTypedNativeInvocation() {
    val result = resolver.resolve("What's my battery percentage?", "session-1", "turn-2")
    assertTrue(result is IntentResolution.Resolved)
    val request = (result as IntentResolution.Resolved).request
    assertEquals("android.device.battery_status", request.operationId)
    assertEquals("android_device_info", request.toolName)
    assertEquals("battery_status", request.arguments.get("operation").asString)
    assertEquals("session-1", request.sessionId)
    assertEquals("turn-2", request.userTurnId)
    assertEquals(
      AgentToolInvocation("android_device_info", JsonObject().apply { addProperty("operation", "battery_status") }, "call-1"),
      request.toToolInvocation("call-1"),
    )
  }

  @Test
  fun resolvesNaturalBatteryPhrasingsToSameReadOnlyOperation() {
    val prompts = listOf(
      "show battery",
      "What's the battery like?",
      "How much battery do I have?",
      "Check my battery",
      "How much juice is left?",
      "Is my phone dying?",
    )
    prompts.forEach { prompt ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected battery routing for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("android.device.battery_status", request.operationId)
      assertEquals("android_device_info", request.toolName)
      assertEquals("battery_status", request.arguments.get("operation").asString)
    }
  }

  @Test
  fun resolvesDeviceIdentityWithoutModelInterpretation() {
    val result = resolver.resolve("phone model")
    assertTrue(result is IntentResolution.Resolved)
    assertEquals(
      "device_info",
      (result as IntentResolution.Resolved).request.arguments.get("operation").asString,
    )
  }

  @Test
  fun resolvesVolumeStatusAsReadOnlyNativeOperation() {
    val result = resolver.resolve("volume status")
    assertTrue(result is IntentResolution.Resolved)
    val request = (result as IntentResolution.Resolved).request
    assertEquals("android.device.volume_status", request.operationId)
    assertEquals("android_device_info", request.toolName)
    assertEquals("volume_status", request.arguments.get("operation").asString)
  }

  @Test
  fun resolvesAudioDeviceDiscoveryAsReadOnlyNativeOperation() {
    val result = resolver.resolve("connected audio devices")
    assertTrue(result is IntentResolution.Resolved)
    val request = (result as IntentResolution.Resolved).request
    assertEquals("android.device.audio_devices", request.operationId)
    assertEquals("android_device_info", request.toolName)
    assertEquals("audio_devices", request.arguments.get("operation").asString)
  }

  @Test
  fun resolvesWakeLockStatusAsReadOnlyNativeOperation() {
    val prompts = listOf("wake lock status", "is wake lock held", "check wake lock")
    prompts.forEach { prompt ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected wake-lock routing for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("android.device.wake_lock_status", request.operationId)
      assertEquals("android_device_info", request.toolName)
      assertEquals("wake_lock_status", request.arguments.get("operation").asString)
    }
  }

  @Test
  fun resolvesDisplayBrightnessReadOnlyOperation() {
    val result = resolver.resolve("screen brightness level")
    assertTrue(result is IntentResolution.Resolved)
    val request = (result as IntentResolution.Resolved).request
    assertEquals("android.device.display_brightness", request.operationId)
    assertEquals("android_device_info", request.toolName)
    assertEquals("display_brightness", request.arguments.get("operation").asString)
  }

  @Test
  fun resolvesCommonDeviceAndAudioParaphrasesToTheirReadOnlyOperations() {
    val cases = mapOf(
      "what phone do i have" to "android.device.info",
      "identify my phone" to "android.device.info",
      "show volume status" to "android.device.volume_status",
      "how loud is my phone" to "android.device.volume_status",
      "what audio devices are connected" to "android.device.audio_devices",
      "headphones connected" to "android.device.audio_devices",
      "how bright is my screen" to "android.device.display_brightness",
      "check my brightness" to "android.device.display_brightness",
    )
    cases.forEach { (prompt, expectedOperationId) ->
      val resolution = resolver.resolve(prompt)
      assertTrue("Expected deterministic routing for: $prompt", resolution is IntentResolution.Resolved)
      assertEquals(expectedOperationId, (resolution as IntentResolution.Resolved).request.operationId)
    }
  }

  @Test
  fun resolvesNativeProviderStatusAsReadOnlyDiscovery() {
    val prompts = listOf(
      "native capability status",
      "provider availability",
      "what native capabilities are available",
      "check native capabilities",
    )
    prompts.forEach { prompt ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected capability status route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("android.device.capability_status", request.operationId)
      assertEquals("android_device_info", request.toolName)
      assertEquals("status", request.arguments.get("operation").asString)
    }
  }

  @Test
  fun resolvesActiveDownloadQueriesToReadOnlyDownloadStatus() {
    val prompts = listOf(
      "active downloads",
      "download status",
      "what downloads are active",
      "are any models downloading",
    )
    prompts.forEach { prompt ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected download status route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("android.downloads.status", request.operationId)
      assertEquals("android_downloads", request.toolName)
      assertEquals("download_status", request.arguments.get("operation").asString)
    }
  }

  @Test
  fun resolvesTermuxApiAvailabilityToBoundedReadOnlyProviderStatus() {
    val prompts = listOf(
      "termux api status",
      "check termux api",
      "termux api availability",
      "what termux api commands are available",
    )
    prompts.forEach { prompt ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected Termux:API status route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("termux_api.status", request.operationId)
      assertEquals("termux_api", request.toolName)
      assertEquals("status", request.arguments.get("operation").asString)
    }
  }

  @Test
  fun resolvesExplicitFlashlightMutationsWithTypedBooleanArguments() {
    val cases = mapOf(
      "turn on flashlight" to true,
      "enable flashlight" to true,
      "flashlight off" to false,
      "turn off flashlight" to false,
    )
    cases.forEach { (prompt, enabled) ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected explicit flashlight route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals(if (enabled) "android.system.flashlight_on" else "android.system.flashlight_off", request.operationId)
      assertEquals("android_system_controls", request.toolName)
      assertEquals("set_flashlight", request.arguments.get("operation").asString)
      assertEquals(enabled, request.arguments.get("enabled").asBoolean)
    }
  }

  @Test
  fun resolvesWifiSettingsOpeningWithoutGuessingAnyToggle() {
    val prompts = listOf("open wifi settings", "show wifi settings", "open wireless settings")
    prompts.forEach { prompt ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected settings route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("android.system.open_wifi_settings", request.operationId)
      assertEquals("android_system_controls", request.toolName)
      assertEquals("wifi_open_settings", request.arguments.get("operation").asString)
      assertEquals(1, request.arguments.size())
    }
  }

  @Test
  fun resolvesTermuxApiSensorAndCameraDiscoveryReadOnlyOperations() {
    val cases = mapOf(
      "list phone sensors" to "sensor_list",
      "what sensors does my phone have" to "sensor_list",
      "camera info" to "camera_info",
      "what cameras does my phone have" to "camera_info",
    )
    cases.forEach { (prompt, operation) ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected Termux API discovery for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("termux_api.$operation", request.operationId)
      assertEquals("termux_api", request.toolName)
      assertEquals(operation, request.arguments.get("operation").asString)
    }
  }

  @Test
  fun resolvesVibrationWithFixedBoundedDuration() {
    val prompts = listOf("vibrate briefly", "short vibration", "buzz once")
    prompts.forEach { prompt ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected vibration route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("android.system.vibrate_short", request.operationId)
      assertEquals("android_system_controls", request.toolName)
      assertEquals("vibrate", request.arguments.get("operation").asString)
      assertEquals(250L, request.arguments.get("duration_ms").asLong)
    }
  }

  @Test
  fun resolvesWakeLockReleaseAsExplicitFalseMutation() {
    val prompts = listOf("release app wake lock", "release wake lock", "stop app wake lock")
    prompts.forEach { prompt ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected wake-lock release route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("android.system.wake_lock_release", request.operationId)
      assertEquals("android_system_controls", request.toolName)
      assertEquals("set_wake_lock", request.arguments.get("operation").asString)
      assertEquals(false, request.arguments.get("held").asBoolean)
      assertEquals(2, request.arguments.size())
    }
  }

  @Test
  fun resolvesBrightnessPercentAndAbsoluteLevelToValidatedTypedArguments() {
    val percentCases = mapOf(
      "set brightness to 0 percent" to 0,
      "set brightness to 50 percent" to 128,
      "set screen brightness to 100%" to 255,
    )
    percentCases.forEach { (prompt, expectedLevel) ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected brightness percent route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("android.system.set_display_brightness", request.operationId)
      assertEquals("android_system_controls", request.toolName)
      assertEquals("set_display_brightness", request.arguments.get("operation").asString)
      assertEquals(expectedLevel, request.arguments.get("level").asInt)
    }
    val absolute = resolver.resolve("set brightness level to 128")
    assertTrue(absolute is IntentResolution.Resolved)
    assertEquals(128, (absolute as IntentResolution.Resolved).request.arguments.get("level").asInt)
  }

  @Test
  fun outOfRangeBrightnessDoesNotDeterministicallyDispatch() {
    assertEquals(IntentResolution.Unsupported, resolver.resolve("set brightness to 101 percent"))
    assertEquals(IntentResolution.Unsupported, resolver.resolve("set brightness level to 256"))
  }

  @Test
  fun resolvesInfraredFrequencyDiscoveryAsReadOnlyTermuxOperation() {
    val prompts = listOf("infrared frequencies", "supported ir frequencies", "check infrared support")
    prompts.forEach { prompt ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected IR discovery route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("termux_api.infrared_frequencies", request.operationId)
      assertEquals("termux_api", request.toolName)
      assertEquals("infrared_frequencies", request.arguments.get("operation").asString)
    }
  }

  @Test
  fun resolvesExplicitVolumeStreamAndLevelParameters() {
    val cases = mapOf(
      "set media volume to 5" to ("MUSIC" to 5),
      "set music volume to 8" to ("MUSIC" to 8),
      "set notification volume to 3" to ("NOTIFICATION" to 3),
      "set alarm volume to 4" to ("ALARM" to 4),
    )
    cases.forEach { (prompt, expected) ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected volume mutation route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("android.system.set_volume", request.operationId)
      assertEquals("android_system_controls", request.toolName)
      assertEquals("set_volume", request.arguments.get("operation").asString)
      assertEquals(expected.first, request.arguments.get("stream").asString)
      assertEquals(expected.second, request.arguments.get("volume").asInt)
    }
  }

  @Test
  fun outOfRangeVolumeDoesNotResolveParameterizedRoute() {
    assertEquals(IntentResolution.Unsupported, resolver.resolve("set media volume to 101"))
  }

  @Test
  fun resolvesBoundedWakeLockAcquisitionAndConvertsSeconds() {
    val cases = mapOf(
      "keep phone awake for 1 second" to 1_000L,
      "keep the phone awake for 30 seconds" to 30_000L,
      "hold wake lock for 300 seconds" to 300_000L,
    )
    cases.forEach { (prompt, durationMs) ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected bounded wake-lock route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("android.system.wake_lock_acquire_bounded", request.operationId)
      assertEquals("android_system_controls", request.toolName)
      assertEquals("set_wake_lock", request.arguments.get("operation").asString)
      assertEquals(true, request.arguments.get("held").asBoolean)
      assertEquals(durationMs, request.arguments.get("duration_ms").asLong)
    }
  }

  @Test
  fun wakeLockAcquisitionRejectsDurationsOutsideBound() {
    assertEquals(IntentResolution.Unsupported, resolver.resolve("keep phone awake for 0 seconds"))
    assertEquals(IntentResolution.Unsupported, resolver.resolve("keep phone awake for 301 seconds"))
  }

  @Test
  fun resolvesExplicitTermuxWifiInformationToApprovalGatedOperations() {
    val cases = mapOf(
      "termux wifi connection info" to "wifi_connection_info",
      "termux wifi details" to "wifi_connection_info",
      "termux wifi scan results" to "wifi_last_scan",
      "termux last wifi scan" to "wifi_last_scan",
    )
    cases.forEach { (prompt, operation) ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected explicit Wi-Fi query route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("termux_api.$operation", request.operationId)
      assertEquals("termux_api", request.toolName)
      assertEquals(operation, request.arguments.get("operation").asString)
    }
  }

  @Test
  fun resolvesExplicitLocationRequestsToApprovalGatedTermuxOperation() {
    val prompts = listOf("get my location", "current location", "where am i", "termux location")
    prompts.forEach { prompt ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected explicit location route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("termux_api.location_once", request.operationId)
      assertEquals("termux_api", request.toolName)
      assertEquals("location", request.arguments.get("operation").asString)
      assertEquals(1, request.arguments.size())
    }
  }

  @Test
  fun resolvesExplicitHttpUrlsWithoutChangingTheUrlArgument() {
    val urls = listOf(
      "open https://example.com/path?q=1" to "https://example.com/path?q=1",
      "visit http://example.org" to "http://example.org",
      "go to https://example.net/page#section" to "https://example.net/page#section",
    )
    urls.forEach { (prompt, expectedUrl) ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected explicit URL route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("android.system.open_url", request.operationId)
      assertEquals("android_system_controls", request.toolName)
      assertEquals("open_url", request.arguments.get("operation").asString)
      assertEquals(expectedUrl, request.arguments.get("url").asString)
      assertEquals(2, request.arguments.size())
    }
  }

  @Test
  fun rejectsNonHttpOrMalformedUrlsFromParameterizedRoute() {
    assertEquals(IntentResolution.Unsupported, resolver.resolve("open file:///etc/passwd"))
    assertEquals(IntentResolution.Unsupported, resolver.resolve("open javascript:alert(1)"))
    assertEquals(IntentResolution.Unsupported, resolver.resolve("open https://bad host"))
  }

  @Test
  fun resolvesExplicitSpeechTextWithLengthBound() {
    val result = resolver.resolve("say Hello, Coco!")
    assertTrue(result is IntentResolution.Resolved)
    val request = (result as IntentResolution.Resolved).request
    assertEquals("android.system.speak_text", request.operationId)
    assertEquals("android_system_controls", request.toolName)
    assertEquals("speak_text", request.arguments.get("operation").asString)
    assertEquals("Hello, Coco!", request.arguments.get("speech_text").asString)
    assertEquals(2, request.arguments.size())
  }

  @Test
  fun speechTextOverLimitDoesNotResolve() {
    assertEquals(IntentResolution.Unsupported, resolver.resolve("say " + "x".repeat(1001)))
  }

  @Test
  fun resolvesExplicitPackageLaunchToValidatedNativeOperation() {
    val prompts = listOf(
      "launch app package com.android.settings",
      "open app package com.google.android.apps.maps",
    )
    prompts.forEach { prompt ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected package-launch route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("android.system.launch_app_by_package", request.operationId)
      assertEquals("android_system_controls", request.toolName)
      assertEquals("launch_app", request.arguments.get("operation").asString)
      assertTrue(request.arguments.get("package_name").asString.contains("."))
      assertEquals(2, request.arguments.size())
    }
  }

  @Test
  fun rejectsPackageLaunchWithoutQualifiedPackageName() {
    assertEquals(IntentResolution.Unsupported, resolver.resolve("launch app package calculator"))
  }

  @Test
  fun resolvesExplicitTermuxBatteryAndVolumeStatus() {
    val cases = mapOf(
      "termux battery status" to "battery_status",
      "termux battery level" to "battery_status",
      "termux volume status" to "volume_status",
    )
    cases.forEach { (prompt, operation) ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected Termux status route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("termux_api.$operation", request.operationId)
      assertEquals("termux_api", request.toolName)
      assertEquals(operation, request.arguments.get("operation").asString)
    }
  }

  @Test
  fun resolvesExplicitTermuxVolumeMutationWithStreamAndLevel() {
    val cases = mapOf(
      "termux set music volume to 5" to ("music" to 5),
      "termux set notification volume to 3" to ("notification" to 3),
      "termux set alarm volume to 4" to ("alarm" to 4),
    )
    cases.forEach { (prompt, expected) ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected Termux volume route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("termux_api.set_volume", request.operationId)
      assertEquals("termux_api", request.toolName)
      assertEquals("set_volume", request.arguments.get("operation").asString)
      assertEquals(expected.first, request.arguments.get("stream").asString)
      assertEquals(expected.second, request.arguments.get("volume").asInt)
    }
  }

  @Test
  fun resolvesTermuxFlashlightAndNfcMutationsWithExplicitArguments() {
    val flashlight = resolver.resolve("termux flashlight on")
    assertTrue(flashlight is IntentResolution.Resolved)
    val flashlightRequest = (flashlight as IntentResolution.Resolved).request
    assertEquals("termux_api.flashlight_on", flashlightRequest.operationId)
    assertEquals("set_flashlight", flashlightRequest.arguments.get("operation").asString)
    assertEquals(true, flashlightRequest.arguments.get("enabled").asBoolean)

    val nfcRead = resolver.resolve("termux read nfc tag")
    assertTrue(nfcRead is IntentResolution.Resolved)
    val nfcReadRequest = (nfcRead as IntentResolution.Resolved).request
    assertEquals("termux_api.nfc_read", nfcReadRequest.operationId)
    assertEquals("nfc_read", nfcReadRequest.arguments.get("operation").asString)

    val nfcWrite = resolver.resolve("termux write nfc tag with text Hello there")
    assertTrue(nfcWrite is IntentResolution.Resolved)
    val nfcWriteRequest = (nfcWrite as IntentResolution.Resolved).request
    assertEquals("termux_api.nfc_write", nfcWriteRequest.operationId)
    assertEquals("nfc_write", nfcWriteRequest.arguments.get("operation").asString)
    assertEquals("Hello there", nfcWriteRequest.arguments.get("ndef_text").asString)
  }

  @Test
  fun termuxNfcWriteTextBoundIsEnforcedBeforeDispatch() {
    assertEquals(IntentResolution.Unsupported, resolver.resolve("termux write nfc tag with text " + "x".repeat(513)))
  }

  @Test
  fun resolvesExplicitTermuxBatteryAndVolumeStatus() {
    val cases = mapOf(
      "termux battery status" to "battery_status",
      "termux battery level" to "battery_status",
      "termux volume status" to "volume_status",
    )
    cases.forEach { (prompt, operation) ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected Termux status route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("termux_api.$operation", request.operationId)
      assertEquals("termux_api", request.toolName)
      assertEquals(operation, request.arguments.get("operation").asString)
    }
  }

  @Test
  fun resolvesExplicitTermuxVolumeMutationWithStreamAndLevel() {
    val cases = mapOf(
      "termux set music volume to 5" to ("music" to 5),
      "termux set notification volume to 3" to ("notification" to 3),
      "termux set alarm volume to 4" to ("alarm" to 4),
    )
    cases.forEach { (prompt, expected) ->
      val result = resolver.resolve(prompt)
      assertTrue("Expected Termux volume route for: $prompt", result is IntentResolution.Resolved)
      val request = (result as IntentResolution.Resolved).request
      assertEquals("termux_api.set_volume", request.operationId)
      assertEquals("termux_api", request.toolName)
      assertEquals("set_volume", request.arguments.get("operation").asString)
      assertEquals(expected.first, request.arguments.get("stream").asString)
      assertEquals(expected.second, request.arguments.get("volume").asInt)
    }
  }

  @Test
  fun resolvesTermuxFlashlightAndNfcMutationsWithExplicitArguments() {
    val flashlight = resolver.resolve("termux flashlight on")
    assertTrue(flashlight is IntentResolution.Resolved)
    val flashlightRequest = (flashlight as IntentResolution.Resolved).request
    assertEquals("termux_api.flashlight_on", flashlightRequest.operationId)
    assertEquals("set_flashlight", flashlightRequest.arguments.get("operation").asString)
    assertEquals(true, flashlightRequest.arguments.get("enabled").asBoolean)

    val nfcRead = resolver.resolve("termux read nfc tag")
    assertTrue(nfcRead is IntentResolution.Resolved)
    val nfcReadRequest = (nfcRead as IntentResolution.Resolved).request
    assertEquals("termux_api.nfc_read", nfcReadRequest.operationId)
    assertEquals("nfc_read", nfcReadRequest.arguments.get("operation").asString)

    val nfcWrite = resolver.resolve("termux write nfc tag with text Hello there")
    assertTrue(nfcWrite is IntentResolution.Resolved)
    val nfcWriteRequest = (nfcWrite as IntentResolution.Resolved).request
    assertEquals("termux_api.nfc_write", nfcWriteRequest.operationId)
    assertEquals("nfc_write", nfcWriteRequest.arguments.get("operation").asString)
    assertEquals("Hello there", nfcWriteRequest.arguments.get("ndef_text").asString)
  }

  @Test
  fun termuxNfcWriteTextBoundIsEnforcedBeforeDispatch() {
    assertEquals(IntentResolution.Unsupported, resolver.resolve("termux write nfc tag with text " + "x".repeat(513)))
  }

  @Test
  fun unknownPhrasingDoesNotGuessOrDispatch() {
    assertEquals(IntentResolution.Unsupported, resolver.resolve("tell me something interesting"))
  }

  @Test
  fun conflictingExactAliasIsReportedAsAmbiguous() {
    val ambiguous = DeterministicIntentResolver(
      listOf(
        DeterministicOperation("one", "tool_a", "read_a", setOf("status")),
        DeterministicOperation("two", "tool_b", "read_b", setOf("status")),
      )
    ).resolve("status")
    assertTrue(ambiguous is IntentResolution.Ambiguous)
    assertEquals(setOf("one", "two"), (ambiguous as IntentResolution.Ambiguous).operationIds)
  }

  @Test
  fun duplicateOperationIdsAreRejected() {
    val error = runCatching {
      DeterministicIntentResolver(
        listOf(
          DeterministicOperation("same", "tool_a", "a", setOf("a")),
          DeterministicOperation("same", "tool_b", "b", setOf("b")),
        )
      )
    }.exceptionOrNull()
    assertTrue(error is IllegalArgumentException)
    assertFalse(error?.message.isNullOrBlank())
  }

  @Test
  fun requestCarriesExplicitBackendOnlyWhenCatalogSpecifiesIt() {
    val request = DeterministicOperation(
      id = "shell.read",
      toolName = "execute_shell",
      operation = "execute",
      aliases = setOf("read shell"),
      requestedBackend = "SHIZUKU",
    ).request()
    assertEquals("SHIZUKU", request.requestedBackend)
    assertEquals(null, resolver.resolve("battery") .let { (it as IntentResolution.Resolved).request.requestedBackend })
  }
}

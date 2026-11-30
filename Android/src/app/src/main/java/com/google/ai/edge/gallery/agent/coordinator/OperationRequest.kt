/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.agent.coordinator

import com.google.gson.JsonObject
import java.net.URI
import java.util.Locale
import kotlin.math.roundToInt

/** Stable, model-independent description of one requested application operation. */
data class OperationRequest(
  val operationId: String,
  val toolName: String,
  val arguments: JsonObject,
  val requestedBackend: String? = null,
  val sessionId: String? = null,
  val userTurnId: String? = null,
  val source: Source = Source.DETERMINISTIC_INTENT,
) {
  enum class Source { DETERMINISTIC_INTENT, NATIVE_UI, MODEL_ADAPTER }

  fun toToolInvocation(callId: String): AgentToolInvocation =
    AgentToolInvocation(toolName, arguments.deepCopy(), callId)
}

/** Deterministic catalog supports exact aliases and tightly bounded parameter patterns. */
data class DeterministicParameterizedAlias(
  val pattern: Regex,
  val argumentMapper: (MatchResult) -> JsonObject?,
)

data class DeterministicRawParameterizedAlias(
  val pattern: Regex,
  val argumentMapper: (MatchResult) -> JsonObject?,
)

data class DeterministicOperation(
  val id: String,
  val toolName: String,
  val operation: String,
  val aliases: Set<String>,
  val requestedBackend: String? = null,
  val operationArguments: JsonObject = JsonObject(),
  val parameterizedAliases: List<DeterministicParameterizedAlias> = emptyList(),
  val rawParameterizedAliases: List<DeterministicRawParameterizedAlias> = emptyList(),
) {
  init {
    require(!operationArguments.has("operation")) {
      "Operation arguments must not override the operation discriminator."
    }
  }
  fun request(
    sessionId: String? = null,
    userTurnId: String? = null,
    dynamicArguments: JsonObject = JsonObject(),
  ): OperationRequest {
    require(!dynamicArguments.has("operation")) {
      "Dynamic arguments must not override the operation discriminator."
    }
    return OperationRequest(
      operationId = id,
      toolName = toolName,
      arguments = JsonObject().apply {
        addProperty("operation", operation)
        operationArguments.entrySet().forEach { (key, value) -> add(key, value.deepCopy()) }
        dynamicArguments.entrySet().forEach { (key, value) -> add(key, value.deepCopy()) }
      },
      requestedBackend = requestedBackend,
      sessionId = sessionId,
      userTurnId = userTurnId,
    )
  }
}

sealed interface IntentResolution {
  data class Resolved(val request: OperationRequest) : IntentResolution
  data class Ambiguous(val operationIds: Set<String>) : IntentResolution
  data object Unsupported : IntentResolution
}

/**
 * Exact-alias and tightly bounded numeric-pattern resolver, not a keyword or fuzzy router.
 * Unknown and ambiguous requests fail closed; this catalog never authorizes an operation.
 */
class DeterministicIntentResolver(
  operations: List<DeterministicOperation> = DEFAULT_OPERATIONS,
) {
  private val operations = operations.toList()
  private val operationsById = this.operations.associateBy { it.id }
  private val aliases: Map<String, Set<String>>

  init {
    require(operationsById.size == operations.size) { "Operation IDs must be unique." }
    val mutableAliases = mutableMapOf<String, MutableSet<String>>()
    operations.forEach { operation ->
      require(operation.id.isNotBlank() && operation.toolName.isNotBlank() && operation.operation.isNotBlank()) {
        "Operation identity and dispatch fields must not be blank."
      }
      require(operation.aliases.isNotEmpty() || operation.parameterizedAliases.isNotEmpty() || operation.rawParameterizedAliases.isNotEmpty()) {
      "Every deterministic operation needs an exact or parameterized alias."
    }
    operation.parameterizedAliases.forEach { alias ->
      require(alias.pattern.pattern.isNotBlank()) { "Parameterized aliases need a non-empty pattern." }
    }
    operation.rawParameterizedAliases.forEach { alias ->
      require(alias.pattern.pattern.isNotBlank()) { "Raw parameterized aliases need a non-empty pattern." }
    }
      operation.aliases.forEach { alias ->
        val normalized = normalize(alias)
        require(normalized.isNotBlank()) { "Operation aliases must contain searchable text." }
        mutableAliases.getOrPut(normalized) { mutableSetOf() }.add(operation.id)
      }
    }
    aliases = mutableAliases.mapValues { it.value.toSet() }
  }

  fun resolve(
    userText: String,
    sessionId: String? = null,
    userTurnId: String? = null,
  ): IntentResolution {
    val normalized = normalize(userText.replace("%", " percent"))
    val exactMatches = aliases[normalized].orEmpty()
    if (exactMatches.isNotEmpty()) {
      if (exactMatches.size > 1) return IntentResolution.Ambiguous(exactMatches)
      return IntentResolution.Resolved(operationsById.getValue(exactMatches.single()).request(sessionId, userTurnId))
    }
    val parameterizedMatches = operations.flatMap { operation ->
      operation.parameterizedAliases.mapNotNull { alias ->
        alias.pattern.matchEntire(normalized)?.let { match ->
          alias.argumentMapper(match)?.let { args -> operation to args }
        }
      }
    }
    val rawParameterizedMatches = operations.flatMap { operation ->
      operation.rawParameterizedAliases.mapNotNull { alias ->
        alias.pattern.matchEntire(userText.trim())?.let { match ->
          alias.argumentMapper(match)?.let { args -> operation to args }
        }
      }
    }
    val allParameterizedMatches = parameterizedMatches + rawParameterizedMatches
    if (allParameterizedMatches.isEmpty()) return IntentResolution.Unsupported
    if (allParameterizedMatches.size > 1) {
      return IntentResolution.Ambiguous(allParameterizedMatches.map { it.first.id }.toSet())
    }
    val (operation, dynamicArguments) = allParameterizedMatches.single()
    return IntentResolution.Resolved(operation.request(sessionId, userTurnId, dynamicArguments))
  }

  private fun normalize(value: String): String =
    value.lowercase(Locale.ROOT).replace("'", "").replace("’", "").replace(Regex("[^a-z0-9]+"), " ").trim().replace(Regex("\\s+"), " ")

  companion object {
    val DEFAULT_OPERATIONS = listOf(
      DeterministicOperation(
        id = "android.system.vibrate_short",
        toolName = "android_system_controls",
        operation = "vibrate",
        aliases = setOf("vibrate briefly", "short vibration", "buzz once", "make phone vibrate"),
        operationArguments = JsonObject().apply { addProperty("duration_ms", 250L) },
      ),
      DeterministicOperation(
        id = "android.system.wake_lock_acquire_bounded",
        toolName = "android_system_controls",
        operation = "set_wake_lock",
        aliases = emptySet(),
        parameterizedAliases = listOf(
          DeterministicParameterizedAlias(Regex("^keep (?:the )?phone awake for ([0-9]{1,3}) seconds$")) { match ->
            val seconds = match.groupValues[1].toIntOrNull()
            if (seconds == null || seconds !in 1..300) null
            else JsonObject().apply {
              addProperty("held", true)
              addProperty("duration_ms", seconds * 1000L)
            }
          },
          DeterministicParameterizedAlias(Regex("^hold (?:the )?wake lock for ([0-9]{1,3}) seconds$")) { match ->
            val seconds = match.groupValues[1].toIntOrNull()
            if (seconds == null || seconds !in 1..300) null
            else JsonObject().apply {
              addProperty("held", true)
              addProperty("duration_ms", seconds * 1000L)
            }
          },
        ),
      ),
      DeterministicOperation(
        id = "android.system.wake_lock_release",
        toolName = "android_system_controls",
        operation = "set_wake_lock",
        aliases = setOf("release app wake lock", "release wake lock", "stop app wake lock"),
        operationArguments = JsonObject().apply { addProperty("held", false) },
      ),
      DeterministicOperation(
        id = "android.system.set_volume",
        toolName = "android_system_controls",
        operation = "set_volume",
        aliases = emptySet(),
        parameterizedAliases = listOf(
          DeterministicParameterizedAlias(Regex("^set (?:media|music) volume to ([0-9]{1,3})$")) { match ->
            val level = match.groupValues[1].toIntOrNull()
            if (level == null || level !in 0..100) null
            else JsonObject().apply {
              addProperty("stream", "MUSIC")
              addProperty("volume", level)
            }
          },
          DeterministicParameterizedAlias(Regex("^set notification volume to ([0-9]{1,3})$")) { match ->
            val level = match.groupValues[1].toIntOrNull()
            if (level == null || level !in 0..100) null
            else JsonObject().apply {
              addProperty("stream", "NOTIFICATION")
              addProperty("volume", level)
            }
          },
          DeterministicParameterizedAlias(Regex("^set alarm volume to ([0-9]{1,3})$")) { match ->
            val level = match.groupValues[1].toIntOrNull()
            if (level == null || level !in 0..100) null
            else JsonObject().apply {
              addProperty("stream", "ALARM")
              addProperty("volume", level)
            }
          },
        ),
      ),
      DeterministicOperation(
        id = "android.system.set_display_brightness",
        toolName = "android_system_controls",
        operation = "set_display_brightness",
        aliases = emptySet(),
        parameterizedAliases = listOf(
          DeterministicParameterizedAlias(
            Regex("^set (?:screen )?brightness to ([0-9]{1,3}) percent$"),
          ) { match ->
            val percent = match.groupValues[1].toIntOrNull()
            if (percent == null || percent !in 0..100) null
            else JsonObject().apply { addProperty("level", (percent * 255 / 100.0).roundToInt()) }
          },
          DeterministicParameterizedAlias(
            Regex("^set (?:screen )?brightness level to ([0-9]{1,3})$"),
          ) { match ->
            val level = match.groupValues[1].toIntOrNull()
            if (level == null || level !in 0..255) null
            else JsonObject().apply { addProperty("level", level) }
          },
        ),
      ),
      DeterministicOperation(
        id = "android.system.flashlight_on",
        toolName = "android_system_controls",
        operation = "set_flashlight",
        aliases = setOf("turn on flashlight", "flashlight on", "enable flashlight", "switch flashlight on"),
        operationArguments = JsonObject().apply { addProperty("enabled", true) },
      ),
      DeterministicOperation(
        id = "android.system.flashlight_off",
        toolName = "android_system_controls",
        operation = "set_flashlight",
        aliases = setOf("turn off flashlight", "flashlight off", "disable flashlight", "switch flashlight off"),
        operationArguments = JsonObject().apply { addProperty("enabled", false) },
      ),
      DeterministicOperation(
        id = "android.system.launch_app_by_package",
        toolName = "android_system_controls",
        operation = "launch_app",
        aliases = emptySet(),
        rawParameterizedAliases = listOf(
          DeterministicRawParameterizedAlias(Regex("^(?:launch|open) app package ([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)$", RegexOption.IGNORE_CASE)) { match ->
            val packageName = match.groupValues[1]
            if (packageName.length > 255) null
            else JsonObject().apply { addProperty("package_name", packageName) }
          },
        ),
      ),
      DeterministicOperation(
        id = "android.system.speak_text",
        toolName = "android_system_controls",
        operation = "speak_text",
        aliases = emptySet(),
        rawParameterizedAliases = listOf(
          DeterministicRawParameterizedAlias(Regex("^(?:say|speak|read aloud) (.+)$", RegexOption.IGNORE_CASE)) { match ->
            val speech = match.groupValues[1].trim()
            if (speech.isBlank() || speech.length > 1000) null
            else JsonObject().apply { addProperty("speech_text", speech) }
          },
        ),
      ),
      DeterministicOperation(
        id = "android.system.open_url",
        toolName = "android_system_controls",
        operation = "open_url",
        aliases = emptySet(),
        rawParameterizedAliases = listOf(
          DeterministicRawParameterizedAlias(Regex("^(?:open|visit|go to) (https?://[^\\s]+)$", RegexOption.IGNORE_CASE)) { match ->
            val url = match.groupValues[1]
            val parsed = runCatching { URI(url) }.getOrNull()
            if (
              url.length > 2048 ||
              parsed == null ||
              parsed.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https") ||
              parsed.host.isNullOrBlank() ||
              parsed.userInfo != null
            ) null
            else JsonObject().apply { addProperty("url", url) }
          },
        ),
      ),
      DeterministicOperation(
        id = "android.system.open_wifi_settings",
        toolName = "android_system_controls",
        operation = "wifi_open_settings",
        aliases = setOf("open wifi settings", "show wifi settings", "open wireless settings", "take me to wifi settings"),
      ),
      DeterministicOperation(
        id = "android.device.capability_status",
        toolName = "android_device_info",
        operation = "status",
        aliases = setOf(
          "native capability status", "native provider status", "provider availability",
          "android capability status", "check native capabilities",
          "what native capabilities are available", "what android capabilities are available",
          "native capabilities", "device capability status",
        ),
      ),
      DeterministicOperation(
        id = "android.downloads.status",
        toolName = "android_downloads",
        operation = "download_status",
        aliases = setOf(
          "download status", "active downloads", "show downloads", "check downloads",
          "model download status", "check model downloads", "what downloads are active",
          "are any models downloading", "gallery download status",
        ),
      ),
      DeterministicOperation(
        id = "termux_api.battery_status",
        toolName = "termux_api",
        operation = "battery_status",
        aliases = setOf("termux battery status", "termux battery level", "termux show battery"),
      ),
      DeterministicOperation(
        id = "termux_api.volume_status",
        toolName = "termux_api",
        operation = "volume_status",
        aliases = setOf("termux volume status", "termux audio volume status", "termux show volume"),
      ),
      DeterministicOperation(
        id = "termux_api.set_volume",
        toolName = "termux_api",
        operation = "set_volume",
        aliases = emptySet(),
        parameterizedAliases = listOf(
          DeterministicParameterizedAlias(Regex("^termux set (?:media|music) volume to ([0-9]{1,3})$")) { match ->
            val level = match.groupValues[1].toIntOrNull()
            if (level == null || level !in 0..100) null
            else JsonObject().apply { addProperty("stream", "music"); addProperty("volume", level) }
          },
          DeterministicParameterizedAlias(Regex("^termux set (notification|alarm|ring|system|call) volume to ([0-9]{1,3})$")) { match ->
            val stream = match.groupValues[1]
            val level = match.groupValues[2].toIntOrNull()
            if (level == null || level !in 0..100) null
            else JsonObject().apply { addProperty("stream", stream); addProperty("volume", level) }
          },
        ),
      ),
      DeterministicOperation(
        id = "termux_api.flashlight_on",
        toolName = "termux_api",
        operation = "set_flashlight",
        aliases = setOf("termux flashlight on", "termux torch on", "termux turn flashlight on"),
        operationArguments = JsonObject().apply { addProperty("enabled", true) },
      ),
      DeterministicOperation(
        id = "termux_api.flashlight_off",
        toolName = "termux_api",
        operation = "set_flashlight",
        aliases = setOf("termux flashlight off", "termux torch off", "termux turn flashlight off"),
        operationArguments = JsonObject().apply { addProperty("enabled", false) },
      ),
      DeterministicOperation(
        id = "termux_api.nfc_read",
        toolName = "termux_api",
        operation = "nfc_read",
        aliases = setOf("termux read nfc tag", "termux nfc read", "read nfc tag with termux api"),
      ),
      DeterministicOperation(
        id = "termux_api.nfc_write",
        toolName = "termux_api",
        operation = "nfc_write",
        aliases = emptySet(),
        rawParameterizedAliases = listOf(
          DeterministicRawParameterizedAlias(Regex("^termux write nfc tag with text (.+)$", RegexOption.IGNORE_CASE)) { match ->
            val text = match.groupValues[1].trim()
            if (text.isBlank() || text.length > 512) null
            else JsonObject().apply { addProperty("ndef_text", text) }
          },
        ),
      ),
      DeterministicOperation(
        id = "termux_api.battery_status",
        toolName = "termux_api",
        operation = "battery_status",
        aliases = setOf("termux battery status", "termux battery level", "termux show battery"),
      ),
      DeterministicOperation(
        id = "termux_api.volume_status",
        toolName = "termux_api",
        operation = "volume_status",
        aliases = setOf("termux volume status", "termux audio volume status", "termux show volume"),
      ),
      DeterministicOperation(
        id = "termux_api.set_volume",
        toolName = "termux_api",
        operation = "set_volume",
        aliases = emptySet(),
        parameterizedAliases = listOf(
          DeterministicParameterizedAlias(Regex("^termux set (?:media|music) volume to ([0-9]{1,3})$")) { match ->
            val level = match.groupValues[1].toIntOrNull()
            if (level == null || level !in 0..100) null
            else JsonObject().apply { addProperty("stream", "music"); addProperty("volume", level) }
          },
          DeterministicParameterizedAlias(Regex("^termux set (notification|alarm|ring|system|call) volume to ([0-9]{1,3})$")) { match ->
            val stream = match.groupValues[1]
            val level = match.groupValues[2].toIntOrNull()
            if (level == null || level !in 0..100) null
            else JsonObject().apply { addProperty("stream", stream); addProperty("volume", level) }
          },
        ),
      ),
      DeterministicOperation(
        id = "termux_api.flashlight_on",
        toolName = "termux_api",
        operation = "set_flashlight",
        aliases = setOf("termux flashlight on", "termux torch on", "termux turn flashlight on"),
        operationArguments = JsonObject().apply { addProperty("enabled", true) },
      ),
      DeterministicOperation(
        id = "termux_api.flashlight_off",
        toolName = "termux_api",
        operation = "set_flashlight",
        aliases = setOf("termux flashlight off", "termux torch off", "termux turn flashlight off"),
        operationArguments = JsonObject().apply { addProperty("enabled", false) },
      ),
      DeterministicOperation(
        id = "termux_api.nfc_read",
        toolName = "termux_api",
        operation = "nfc_read",
        aliases = setOf("termux read nfc tag", "termux nfc read", "read nfc tag with termux api"),
      ),
      DeterministicOperation(
        id = "termux_api.nfc_write",
        toolName = "termux_api",
        operation = "nfc_write",
        aliases = emptySet(),
        rawParameterizedAliases = listOf(
          DeterministicRawParameterizedAlias(Regex("^termux write nfc tag with text (.+)$", RegexOption.IGNORE_CASE)) { match ->
            val text = match.groupValues[1].trim()
            if (text.isBlank() || text.length > 512) null
            else JsonObject().apply { addProperty("ndef_text", text) }
          },
        ),
      ),
      DeterministicOperation(
        id = "termux_api.location_once",
        toolName = "termux_api",
        operation = "location",
        aliases = setOf("get my location", "current location", "where am i", "show my location", "termux location"),
      ),
      DeterministicOperation(
        id = "termux_api.wifi_connection_info",
        toolName = "termux_api",
        operation = "wifi_connection_info",
        aliases = setOf("termux wifi connection info", "termux wifi details", "read current wifi details via termux api"),
      ),
      DeterministicOperation(
        id = "termux_api.wifi_last_scan",
        toolName = "termux_api",
        operation = "wifi_last_scan",
        aliases = setOf("termux wifi scan results", "termux last wifi scan", "read wifi scan results via termux api"),
      ),
      DeterministicOperation(
        id = "termux_api.infrared_frequencies",
        toolName = "termux_api",
        operation = "infrared_frequencies",
        aliases = setOf("infrared frequencies", "supported ir frequencies", "what ir frequencies are supported", "check infrared support"),
      ),
      DeterministicOperation(
        id = "termux_api.sensor_list",
        toolName = "termux_api",
        operation = "sensor_list",
        aliases = setOf("list phone sensors", "sensor list", "what sensors does my phone have", "show available sensors"),
      ),
      DeterministicOperation(
        id = "termux_api.camera_info",
        toolName = "termux_api",
        operation = "camera_info",
        aliases = setOf("camera info", "phone camera information", "what cameras does my phone have", "show camera hardware info"),
      ),
      DeterministicOperation(
        id = "termux_api.status",
        toolName = "termux_api",
        operation = "status",
        aliases = setOf(
          "termux api status", "check termux api", "termux api availability",
          "termux api provider status", "what termux api commands are available",
        ),
      ),
      DeterministicOperation(
        id = "android.device.battery_status",
        toolName = "android_device_info",
        operation = "battery_status",
        aliases = setOf(
          "battery", "battery status", "battery level", "battery percentage",
          "show battery", "show battery status", "check battery", "check my battery",
          "whats my battery like", "what is my battery like", "how is my battery",
          "how is my battery doing", "how much battery", "how much battery do i have",
          "how much battery is left", "how much juice", "how much juice is left",
          "battery percent", "battery remaining", "is my phone dying",
          "tell me my battery status", "whats my battery percentage",
        ),
      ),
      DeterministicOperation(
        id = "android.device.info",
        toolName = "android_device_info",
        operation = "device_info",
        aliases = setOf(
          "device info", "device information", "phone info", "phone model", "what device is this",
          "show device info", "show phone info", "tell me my device", "what phone do i have",
          "what is my phone", "identify my phone", "device details", "phone details",
        ),
      ),
      DeterministicOperation(
        id = "android.device.volume_status",
        toolName = "android_device_info",
        operation = "volume_status",
        aliases = setOf(
          "volume status", "volume levels", "audio volume status", "show volume", "show volume status",
          "check volume", "check my volume", "what are my volume levels", "how loud is my phone",
          "audio levels", "sound volume",
        ),
      ),
      DeterministicOperation(
        id = "android.device.audio_devices",
        toolName = "android_device_info",
        operation = "audio_devices",
        aliases = setOf(
          "audio devices", "connected audio devices", "list audio devices", "show audio devices",
          "what audio devices are connected", "what is connected to audio", "connected sound devices",
          "headphones connected", "is audio connected",
        ),
      ),
      DeterministicOperation(
        id = "android.device.wake_lock_status",
        toolName = "android_device_info",
        operation = "wake_lock_status",
        aliases = setOf(
          "wake lock status", "wake lock", "is wake lock held",
          "is a wake lock active", "check wake lock", "wake lock active",
        ),
      ),
      DeterministicOperation(
        id = "android.device.display_brightness",
        toolName = "android_device_info",
        operation = "display_brightness",
        aliases = setOf(
          "display brightness", "brightness status", "screen brightness level", "show brightness",
          "check brightness", "check my brightness", "what is my brightness", "how bright is my screen",
          "screen brightness", "brightness level",
        ),
      ),
    )
  }
}

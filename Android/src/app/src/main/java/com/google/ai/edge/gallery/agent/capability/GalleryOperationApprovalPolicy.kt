/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.agent.capability

import com.google.ai.edge.gallery.tools.AskNativeCapabilityPermissionAction
import com.google.ai.edge.gallery.tools.ToolAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.withTimeoutOrNull

/** Trusted application-side impact classifications; never read from tool arguments. */
enum class GalleryOperationImpact {
  NON_DESTRUCTIVE,
  FILE_DELETION,
  FILE_MOVING,
  FILE_GENERATION,
  BACKGROUND_MEMORY_CLEAR,
  APP_CACHE_TRIMMING,
}

/** The single policy for Gallery's additional, one-time confirmation layer. */
object GalleryOperationApprovalPolicy {
  private val confirmationRequired = setOf(
    GalleryOperationImpact.FILE_DELETION,
    GalleryOperationImpact.FILE_MOVING,
    GalleryOperationImpact.FILE_GENERATION,
    GalleryOperationImpact.BACKGROUND_MEMORY_CLEAR,
    GalleryOperationImpact.APP_CACHE_TRIMMING,
  )

  fun requiresConfirmation(impact: GalleryOperationImpact): Boolean = impact in confirmationRequired

  /** Capability identity is trusted metadata selected by the registered provider implementation. */
  fun impactFor(capability: AndroidCapability): GalleryOperationImpact = when (capability) {
    AndroidCapability.FILE_DELETE,
    AndroidCapability.DOCUMENT_TREE_DELETE -> GalleryOperationImpact.FILE_DELETION

    AndroidCapability.FILE_MOVE,
    AndroidCapability.FILE_RENAME,
    AndroidCapability.DOCUMENT_TREE_MOVE,
    AndroidCapability.DOCUMENT_TREE_RENAME -> GalleryOperationImpact.FILE_MOVING

    AndroidCapability.FILE_CREATE,
    AndroidCapability.FILE_WRITE,
    AndroidCapability.FILE_COPY,
    AndroidCapability.FILE_METADATA_WRITE,
    AndroidCapability.DOCUMENT_TREE_CREATE,
    AndroidCapability.DOCUMENT_TREE_WRITE,
    AndroidCapability.DOCUMENT_TREE_COPY,
    AndroidCapability.DOCUMENT_TREE_METADATA_WRITE -> GalleryOperationImpact.FILE_GENERATION

    AndroidCapability.DEVICE_INFO,
    AndroidCapability.BATTERY_STATUS,
    AndroidCapability.FLASHLIGHT_CONTROL,
    AndroidCapability.VOLUME_CONTROL,
    AndroidCapability.AUDIO_DEVICE_INFO,
    AndroidCapability.DISPLAY_BRIGHTNESS,
    AndroidCapability.VIBRATION_CONTROL,
    AndroidCapability.WAKE_LOCK,
    AndroidCapability.SENSOR_READ,
    AndroidCapability.SENSOR_STREAM,
    AndroidCapability.LOCATION_READ,
    AndroidCapability.LOCATION_UPDATES,
    AndroidCapability.WIFI_CONNECTION_INFO,
    AndroidCapability.WIFI_SCAN,
    AndroidCapability.WIFI_CONTROL,
    AndroidCapability.BLUETOOTH_DISCOVERY,
    AndroidCapability.BLUETOOTH_LE_SCAN,
    AndroidCapability.BLUETOOTH_GATT,
    AndroidCapability.NFC_READ,
    AndroidCapability.NFC_WRITE,
    AndroidCapability.INFRARED_CONTROL,
    AndroidCapability.USB_DEVICE_DISCOVERY,
    AndroidCapability.USB_DEVICE_IO,
    AndroidCapability.APP_DISCOVERY,
    AndroidCapability.APP_LAUNCH,
    AndroidCapability.OPEN_URL,
    AndroidCapability.CONTACT_READ,
    AndroidCapability.CALL_LOG_READ,
    AndroidCapability.TELEPHONY_INFO,
    AndroidCapability.SMS_READ,
    AndroidCapability.SMS_COMPOSE,
    AndroidCapability.PHONE_CALL_DIAL,
    AndroidCapability.CLIPBOARD_READ,
    AndroidCapability.CLIPBOARD_WRITE,
    AndroidCapability.NOTIFICATION_POST,
    AndroidCapability.NOTIFICATION_READ,
    AndroidCapability.NOTIFICATION_CHANNEL_MANAGEMENT,
    AndroidCapability.CAMERA_INFO,
    AndroidCapability.CAMERA_CAPTURE,
    AndroidCapability.MICROPHONE_RECORD,
    AndroidCapability.SPEECH_RECOGNITION,
    AndroidCapability.TEXT_TO_SPEECH,
    AndroidCapability.BIOMETRIC_AUTH,
    AndroidCapability.KEYSTORE_OPERATION,
    AndroidCapability.DOWNLOAD_MANAGEMENT,
    AndroidCapability.MEDIA_SCAN,
    AndroidCapability.MEDIA_PLAYBACK,
    AndroidCapability.MEDIA_SESSION_CONTROL,
    AndroidCapability.SHARE_CONTENT,
    AndroidCapability.WALLPAPER_CONTROL,
    AndroidCapability.BACKGROUND_SCHEDULE,
    AndroidCapability.FILE_LIST,
    AndroidCapability.FILE_READ,
    AndroidCapability.FILE_SEARCH,
    AndroidCapability.FILE_METADATA_READ,
    AndroidCapability.DOCUMENT_TREE_LIST,
    AndroidCapability.DOCUMENT_TREE_READ,
    AndroidCapability.DOCUMENT_TREE_SEARCH,
    AndroidCapability.DOCUMENT_TREE_METADATA_READ,
    AndroidCapability.SCREEN_CAPTURE,
    AndroidCapability.UI_TREE_READ,
    AndroidCapability.UI_GESTURE,
    AndroidCapability.UI_TEXT_INPUT -> GalleryOperationImpact.NON_DESTRUCTIVE
  }

  /** Exact registered operation names for the dedicated typed maintenance tool. */
  fun impactForDeviceInspectionOperation(operation: String): GalleryOperationImpact = when (operation) {
    "clear_background_memory" -> GalleryOperationImpact.BACKGROUND_MEMORY_CLEAR
    "delete_app_cache" -> GalleryOperationImpact.APP_CACHE_TRIMMING
    "app_data_size", "app_memory_usage", "device_memory_usage", "foreground_activity",
    "network_interfaces", "running_processes", "storage_overview", "system_uptime" ->
      GalleryOperationImpact.NON_DESTRUCTIVE
    else -> throw IllegalArgumentException("Unregistered device inspection operation.")
  }
}

/** Confirmation transport shared by every capability and typed maintenance operation. */
fun interface GalleryOperationApprovalRequester {
  suspend fun requestApproval(
    impact: GalleryOperationImpact,
    actionLabel: String,
    summary: String,
  ): Boolean
}

/** Bridges the centralized impact policy to the existing Agent Chat action channel. */
class ChannelGalleryOperationApprovalRequester(
  private val actionChannel: SendChannel<ToolAction>,
  private val approvalTimeoutMs: Long = DEFAULT_APPROVAL_TIMEOUT_MS,
) : GalleryOperationApprovalRequester {
  override suspend fun requestApproval(
    impact: GalleryOperationImpact,
    actionLabel: String,
    summary: String,
  ): Boolean {
    if (!GalleryOperationApprovalPolicy.requiresConfirmation(impact)) return true
    val action = AskNativeCapabilityPermissionAction(actionLabel, summary)
    return try {
      withTimeoutOrNull(approvalTimeoutMs) {
        actionChannel.send(action)
        action.result.await()
      } ?: false
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      false
    } finally {
      if (!action.result.isCompleted) action.result.complete(false)
    }
  }

  companion object {
    const val DEFAULT_APPROVAL_TIMEOUT_MS = 120_000L
  }
}

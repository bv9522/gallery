/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.agent.capability

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import com.google.ai.edge.gallery.agent.coordinator.AgentTool
import com.google.ai.edge.gallery.agent.coordinator.AgentToolOutcome
import com.google.ai.edge.gallery.agent.coordinator.AgentToolResult
import com.google.ai.edge.gallery.agent.coordinator.ShellExecutionBackend
import com.google.ai.edge.gallery.agent.coordinator.ShellExecutionRequest
import com.google.ai.edge.gallery.agent.coordinator.ShellExecutionRouter
import com.google.ai.edge.gallery.tools.ToolAction
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.SendChannel
import java.io.File
import java.net.NetworkInterface
import java.util.Collections

internal data class AppStorageUsage(
  val appBytes: Long,
  val dataBytes: Long,
  val cacheBytes: Long,
)

internal data class DeviceStorageUsage(
  val totalBytes: Long,
  val availableBytes: Long,
)

internal data class DeviceNetworkInterface(
  val name: String,
  val isUp: Boolean,
  val addresses: List<String>,
)

/** Distinguishes a successful empty enumeration from an unavailable platform result. */
internal sealed interface NetworkInterfaceEnumeration {
  data class Available(val interfaces: List<DeviceNetworkInterface>) : NetworkInterfaceEnumeration
  data class Unavailable(val reason: String) : NetworkInterfaceEnumeration
}

/** Platform reads are kept behind this seam so unavailable Android APIs are explicit and testable. */
internal interface AndroidDeviceInspectionDataSource {
  fun isInstalledPackage(packageName: String): Boolean
  fun hasPackageUsageStatsAccess(): Boolean
  fun appStorageUsage(packageName: String): AppStorageUsage
  fun readProcMemInfo(): String
  fun deviceStorageUsage(): DeviceStorageUsage
  fun networkInterfaces(): NetworkInterfaceEnumeration
  fun uptimeMillis(): Long
}

internal class AndroidDeviceInspectionPlatform(
  private val context: Context,
) : AndroidDeviceInspectionDataSource {
  override fun isInstalledPackage(packageName: String): Boolean = try {
    context.packageManager.getApplicationInfo(packageName, 0)
    true
  } catch (_: PackageManager.NameNotFoundException) {
    false
  } catch (_: SecurityException) {
    false
  }

  override fun hasPackageUsageStatsAccess(): Boolean {
    val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
    return appOps.checkOpNoThrow(
      AppOpsManager.OPSTR_GET_USAGE_STATS,
      Process.myUid(),
      context.packageName,
    ) == AppOpsManager.MODE_ALLOWED
  }

  override fun appStorageUsage(packageName: String): AppStorageUsage {
    val manager = context.getSystemService(StorageStatsManager::class.java)
      ?: throw IllegalStateException("Android StorageStatsManager is unavailable.")
    val stats = manager.queryStatsForPackage(
      StorageManager.UUID_DEFAULT,
      packageName,
      Process.myUserHandle(),
    )
    return AppStorageUsage(stats.appBytes, stats.dataBytes, stats.cacheBytes)
  }

  override fun readProcMemInfo(): String = File("/proc/meminfo").readText(Charsets.US_ASCII)

  override fun deviceStorageUsage(): DeviceStorageUsage {
    val stat = StatFs(Environment.getDataDirectory().absolutePath)
    val total = stat.blockCountLong * stat.blockSizeLong
    val available = stat.availableBlocksLong * stat.blockSizeLong
    return DeviceStorageUsage(total, available.coerceAtMost(total))
  }

  override fun networkInterfaces(): NetworkInterfaceEnumeration = try {
    val enumeration = NetworkInterface.getNetworkInterfaces()
      ?: return NetworkInterfaceEnumeration.Unavailable("Android returned no network-interface enumeration.")
    NetworkInterfaceEnumeration.Available(
      Collections.list(enumeration)
        .take(MAX_NETWORK_INTERFACES)
        .map { network ->
          DeviceNetworkInterface(
            name = network.name.take(MAX_INTERFACE_NAME_CHARS),
            isUp = runCatching { network.isUp }.getOrDefault(false),
            addresses = Collections.list(network.inetAddresses)
              .take(MAX_ADDRESSES_PER_INTERFACE)
              .mapNotNull { it.hostAddress?.take(MAX_ADDRESS_CHARS) },
          )
        },
    )
  } catch (error: Exception) {
    NetworkInterfaceEnumeration.Unavailable(
      "Android network-interface enumeration failed (${error.javaClass.simpleName}).",
    )
  }

  override fun uptimeMillis(): Long = SystemClock.elapsedRealtime()

  private companion object {
    const val MAX_NETWORK_INTERFACES = 64
    const val MAX_INTERFACE_NAME_CHARS = 64
    const val MAX_ADDRESSES_PER_INTERFACE = 16
    const val MAX_ADDRESS_CHARS = 128
  }
}

/**
 * Typed device inspection and maintenance tool. Shell calls are fixed templates routed only through
 * the existing Shizuku-capable ShellExecutionRouter; this tool never accepts shell text.
 */
class AndroidDeviceInspectionTool internal constructor(
  private val platform: AndroidDeviceInspectionDataSource,
  private val shellRouter: ShellExecutionRouter,
  private val approvalRequester: GalleryOperationApprovalRequester,
) : AgentTool {
  constructor(
    context: Context,
    shellRouter: ShellExecutionRouter,
    actionChannel: SendChannel<ToolAction>,
  ) : this(
    AndroidDeviceInspectionPlatform(context.applicationContext),
    shellRouter,
    ChannelGalleryOperationApprovalRequester(actionChannel),
  )

  override val name: String = "android_device_inspection"
  override val description: String =
    "Read bounded device, app-storage, memory, process, foreground-activity, network-interface, and uptime information. Clear Background Memory and Delete App Cache request explicit one-time Gallery confirmation. App memory uses a fixed package-scoped Shizuku command; this tool never accepts shell text or claims Shizuku is root."

  override val parametersSchema: JsonObject
    get() = JsonObject().apply {
      addProperty("type", "object")
      add("properties", JsonObject().apply {
        add("operation", JsonObject().apply {
          addProperty("type", "string")
          add("enum", JsonArray().apply { OPERATIONS.forEach { add(it) } })
        })
        add("package_name", JsonObject().apply {
          addProperty("type", "string")
          addProperty("pattern", PACKAGE_NAME_PATTERN.pattern)
          addProperty("maxLength", MAX_PACKAGE_NAME_LENGTH)
          addProperty("description", "Exact installed package name selected for an app-specific report.")
        })
      })
      add("required", JsonArray().apply { add("operation") })
      addProperty("additionalProperties", false)
    }

  override suspend fun execute(arguments: JsonObject): AgentToolResult {
    val operation = arguments.string("operation")
      ?: return failure("A registered device inspection operation is required.")
    val acceptedArguments = when (operation) {
      "app_data_size", "app_memory_usage" -> setOf("operation", "package_name")
      in OPERATIONS -> setOf("operation")
      else -> return failure("Unsupported device inspection operation '$operation'.")
    }
    val unexpected = arguments.keySet() - acceptedArguments
    if (unexpected.isNotEmpty()) {
      return failure("Unexpected argument(s) for '$operation': ${unexpected.sorted().joinToString(", ")}.")
    }

    return try {
      when (operation) {
        "app_data_size" -> appDataSize(arguments)
        "app_memory_usage" -> appMemoryUsage(arguments)
        "clear_background_memory" -> clearBackgroundMemory()
        "delete_app_cache" -> deleteAppCache()
        "device_memory_usage" -> deviceMemoryUsage()
        "foreground_activity" -> foregroundActivity()
        "network_interfaces" -> networkInterfaces()
        "running_processes" -> runningProcesses()
        "storage_overview" -> storageOverview()
        "system_uptime" -> systemUptime()
        else -> failure("Unsupported device inspection operation '$operation'.")
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      failure(error.message ?: error.javaClass.simpleName)
    }
  }

  private fun appDataSize(arguments: JsonObject): AgentToolResult {
    val packageValidation = verifiedPackage(arguments)
    if (packageValidation is PackageValidation.Invalid) return packageValidation.result
    val packageName = (packageValidation as PackageValidation.Valid).packageName
    if (!platform.hasPackageUsageStatsAccess()) {
      return unavailable(
        "App Data Size requires Android Usage access (PACKAGE_USAGE_STATS). Enable Gallery under " +
          "Settings > Apps > Special app access > Usage access, then retry. No permission was changed.",
      )
    }
    val usage = platform.appStorageUsage(packageName)
    return AgentToolResult(
      buildString {
        appendLine("package=$packageName")
        appendLine("code_bytes=${usage.appBytes}")
        appendLine("data_bytes=${usage.dataBytes}")
        appendLine("cache_bytes=${usage.cacheBytes}")
        append("reported_total_bytes=${usage.appBytes + usage.dataBytes}")
      },
    )
  }

  private suspend fun appMemoryUsage(arguments: JsonObject): AgentToolResult {
    val packageValidation = verifiedPackage(arguments)
    if (packageValidation is PackageValidation.Invalid) return packageValidation.result
    val packageName = (packageValidation as PackageValidation.Valid).packageName
    return runFixedShell(
      command = "dumpsys meminfo $packageName",
      label = "App memory usage for $packageName",
      timeoutMs = READ_TIMEOUT_MS,
      maxOutputChars = APP_MEMORY_OUTPUT_CHARS,
    )
  }

  private suspend fun clearBackgroundMemory(): AgentToolResult {
    val impact = GalleryOperationApprovalPolicy.impactForDeviceInspectionOperation("clear_background_memory")
    val approved = approvalRequester.requestApproval(
      impact = impact,
      actionLabel = "CLEAR_BACKGROUND_MEMORY",
      summary = "Ask Android to kill eligible cached/background processes using am kill-all. " +
        "Android selects eligible processes; Gallery does not promise a specific amount of RAM reclaimed.",
    )
    if (!approved) return denied("Clear Background Memory was not approved.")
    return runFixedShell(
      command = CLEAR_BACKGROUND_MEMORY_COMMAND,
      label = "Clear Background Memory",
      timeoutMs = MUTATION_TIMEOUT_MS,
      maxOutputChars = DEFAULT_OUTPUT_CHARS,
      successNote = "Android completed the am kill-all request. This is best-effort; no specific amount of RAM reclaimed is promised.",
    )
  }

  private suspend fun deleteAppCache(): AgentToolResult {
    val impact = GalleryOperationApprovalPolicy.impactForDeviceInspectionOperation("delete_app_cache")
    val approved = approvalRequester.requestApproval(
      impact = impact,
      actionLabel = "DELETE_APP_CACHE",
      summary = "Request one batch Android cache-trimming operation with a 1 GiB free-space target. " +
        "Android controls which cache data is eligible and may not empty every app's cache. " +
        "There is no app-by-app selection or follow-up confirmation.",
    )
    if (!approved) return denied("Delete App Cache was not approved.")
    return runFixedShell(
      command = DELETE_APP_CACHE_COMMAND,
      label = "Delete App Cache",
      timeoutMs = MUTATION_TIMEOUT_MS,
      maxOutputChars = DEFAULT_OUTPUT_CHARS,
      successNote = "Android completed the batch pm trim-caches request with a 1 GiB free-space target. " +
        "Android controls which caches can be trimmed; this may not empty every app's cache.",
    )
  }

  private fun deviceMemoryUsage(): AgentToolResult {
    val memory = parseMemoryInfo(platform.readProcMemInfo())
      ?: return failure("Could not read MemTotal and MemAvailable from /proc/meminfo.")
    return AgentToolResult(
      "total_bytes=${memory.first}\navailable_bytes=${memory.second}\nused_bytes=${memory.first - memory.second}",
    )
  }

  private suspend fun foregroundActivity(): AgentToolResult {
    val result = runFixedShellRaw(
      command = FOREGROUND_ACTIVITY_COMMAND,
      label = "Foreground activity inspection",
      timeoutMs = READ_TIMEOUT_MS,
      maxOutputChars = DEVICE_INSPECTION_OUTPUT_CHARS,
    )
    if (result !is ShellRead.Success) return result.toAgentToolResult()
    val component = FOREGROUND_ACTIVITY_PATTERNS.firstNotNullOfOrNull { pattern ->
      pattern.find(result.result.stdout)?.groupValues?.getOrNull(1)
    }
    return if (component != null) {
      AgentToolResult("foreground_activity=$component")
    } else {
      failure(
        "Android did not expose a recognized foreground activity record. Bounded dumpsys output: " +
          result.result.stdout.take(2_000),
      )
    }
  }

  private fun networkInterfaces(): AgentToolResult {
    val enumeration = try {
      platform.networkInterfaces()
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      return unavailable("Network-interface information is unavailable. Enumeration failed (${error.javaClass.simpleName}).")
    }
    return when (enumeration) {
    is NetworkInterfaceEnumeration.Unavailable -> unavailable(
      "Network-interface information is unavailable. ${enumeration.reason.take(256)}",
    )
    is NetworkInterfaceEnumeration.Available -> {
      val interfaces = enumeration.interfaces.take(MAX_NETWORK_INTERFACES)
      if (interfaces.isEmpty()) return AgentToolResult("Android successfully reported zero network interfaces.")
      AgentToolResult(
        interfaces.joinToString("\n") { network ->
          "${network.name} up=${network.isUp} addresses=${network.addresses.take(MAX_ADDRESSES_PER_INTERFACE).joinToString(",")}"
        },
      )
    }
    }
  }

  private suspend fun runningProcesses(): AgentToolResult = runFixedShell(
    command = RUNNING_PROCESSES_COMMAND,
    label = "Running Processes",
    timeoutMs = READ_TIMEOUT_MS,
    maxOutputChars = DEVICE_INSPECTION_OUTPUT_CHARS,
    successNote = "Process list supplied by Android's ps command. Results are bounded and may be platform-limited.",
  )

  private fun storageOverview(): AgentToolResult {
    val storage = platform.deviceStorageUsage()
    val total = storage.totalBytes.coerceAtLeast(0)
    val available = storage.availableBytes.coerceIn(0, total)
    return AgentToolResult(
      "volume=data\ntotal_bytes=$total\nused_bytes=${total - available}\navailable_bytes=$available",
    )
  }

  private fun systemUptime(): AgentToolResult {
    val uptime = platform.uptimeMillis().coerceAtLeast(0)
    val totalSeconds = uptime / 1_000
    val days = totalSeconds / SECONDS_PER_DAY
    val hours = (totalSeconds % SECONDS_PER_DAY) / SECONDS_PER_HOUR
    val minutes = (totalSeconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val seconds = totalSeconds % SECONDS_PER_MINUTE
    return AgentToolResult(
      "uptime_ms=$uptime\nformatted=${days}d ${hours}h ${minutes}m ${seconds}s",
    )
  }

  private fun verifiedPackage(arguments: JsonObject): PackageValidation {
    val packageName = arguments.string("package_name")
    if (packageName == null || packageName.length > MAX_PACKAGE_NAME_LENGTH ||
      !PACKAGE_NAME_PATTERN.matches(packageName)
    ) {
      return PackageValidation.Invalid(failure("package_name must be a valid, exact installed package identifier."))
    }
    if (!platform.isInstalledPackage(packageName)) {
      return PackageValidation.Invalid(
        failure("Package '$packageName' is not installed or is not visible to Gallery."),
      )
    }
    return PackageValidation.Valid(packageName)
  }

  private sealed interface PackageValidation {
    data class Valid(val packageName: String) : PackageValidation
    data class Invalid(val result: AgentToolResult) : PackageValidation
  }

  private suspend fun runFixedShell(
    command: String,
    label: String,
    timeoutMs: Long,
    maxOutputChars: Int,
    successNote: String? = null,
  ): AgentToolResult {
    val outcome = runFixedShellRaw(command, label, timeoutMs, maxOutputChars)
    if (outcome !is ShellRead.Success) return outcome.toAgentToolResult()
    val shell = outcome.result
    return AgentToolResult(
      buildString {
        appendLine(label)
        if (successNote != null) appendLine(successNote)
        if (shell.stdout.isNotBlank()) {
          appendLine("STDOUT:")
          append(shell.stdout.trimEnd())
          appendLine()
        }
        if (shell.stderr.isNotBlank()) {
          appendLine("STDERR:")
          append(shell.stderr.trimEnd())
          appendLine()
        }
        append("output_truncated=${shell.outputTruncated}")
      }.trimEnd(),
    )
  }

  private suspend fun runFixedShellRaw(
    command: String,
    label: String,
    timeoutMs: Long,
    maxOutputChars: Int,
  ): ShellRead {
    val result = try {
      shellRouter.execute(
        ShellExecutionRequest(
          backend = ShellExecutionBackend.SHIZUKU,
          command = command,
          workingDirectory = "/",
          timeoutMs = timeoutMs,
          maxOutputChars = maxOutputChars,
        ),
      )
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      return ShellRead.Failure(
        failure("$label failed: ${error.message ?: error.javaClass.simpleName}"),
      )
    }
    if (!result.succeeded) {
      val detail = result.error ?: result.stderr.take(1_000).ifBlank { "exit=${result.exitCode}" }
      val message = "$label failed through ${result.backend} (exit=${result.exitCode}, timed_out=${result.timedOut}): $detail"
      return ShellRead.Failure(
        AgentToolResult(
          message,
          isSuccessful = false,
          outcome = if (result.unavailable) AgentToolOutcome.UNAVAILABLE else AgentToolOutcome.FAILED,
        ),
      )
    }
    return ShellRead.Success(result)
  }

  private sealed interface ShellRead {
    data class Success(val result: com.google.ai.edge.gallery.agent.coordinator.ShellExecutionResult) : ShellRead
    data class Failure(val result: AgentToolResult) : ShellRead
    fun toAgentToolResult(): AgentToolResult = (this as Failure).result
  }

  private fun failure(message: String) = AgentToolResult(message, isSuccessful = false)
  private fun denied(message: String) = AgentToolResult(
    message,
    isSuccessful = false,
    outcome = AgentToolOutcome.DENIED,
  )
  private fun unavailable(message: String) = AgentToolResult(
    message,
    isSuccessful = false,
    outcome = AgentToolOutcome.UNAVAILABLE,
  )

  private fun JsonObject.string(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf { it.isNotBlank() }

  companion object {
    private val OPERATIONS = listOf(
      "app_data_size", "app_memory_usage", "clear_background_memory", "delete_app_cache",
      "device_memory_usage", "foreground_activity", "network_interfaces", "running_processes",
      "storage_overview", "system_uptime",
    )
    private val PACKAGE_NAME_PATTERN = Regex("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+")
    private val FOREGROUND_ACTIVITY_PATTERNS = listOf(
      Regex("(?m)^\\s*mResumedActivity:\\s*ActivityRecord\\{[^}]*?\\bu\\d+\\s+([^\\s}]+)"),
      Regex("(?m)^\\s*topResumedActivity=ActivityRecord\\{[^}]*?\\bu\\d+\\s+([^\\s}]+)"),
      Regex("(?m)^\\s*ResumedActivity:\\s*ActivityRecord\\{[^}]*?\\bu\\d+\\s+([^\\s}]+)"),
    )
    const val MAX_PACKAGE_NAME_LENGTH = 255
    const val DEFAULT_OUTPUT_CHARS = 16 * 1_024
    const val DEVICE_INSPECTION_OUTPUT_CHARS = 32 * 1_024
    const val APP_MEMORY_OUTPUT_CHARS = 16 * 1_024
    const val READ_TIMEOUT_MS = 15_000L
    const val MUTATION_TIMEOUT_MS = 30_000L
    const val CLEAR_BACKGROUND_MEMORY_COMMAND = "am kill-all"
    const val DELETE_APP_CACHE_COMMAND = "pm trim-caches 1073741824" // 1 GiB free-space target.
    const val FOREGROUND_ACTIVITY_COMMAND = "dumpsys activity activities"
    const val RUNNING_PROCESSES_COMMAND = "ps -A -o USER,PID,PPID,NAME"
    const val MAX_NETWORK_INTERFACES = 64
    const val MAX_ADDRESSES_PER_INTERFACE = 16
    private const val SECONDS_PER_MINUTE = 60L
    private const val SECONDS_PER_HOUR = 60L * SECONDS_PER_MINUTE
    private const val SECONDS_PER_DAY = 24L * SECONDS_PER_HOUR

    internal fun parseMemoryInfo(content: String): Pair<Long, Long>? {
      fun kilobytes(key: String): Long? = Regex("(?m)^$key:\\s*(\\d+)\\s+kB\\s*$")
        .find(content)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it >= 0 }?.times(1_024)
      val total = kilobytes("MemTotal") ?: return null
      val available = kilobytes("MemAvailable") ?: run {
        val free = kilobytes("MemFree") ?: return null
        val buffers = kilobytes("Buffers") ?: 0L
        val cached = kilobytes("Cached") ?: 0L
        free + buffers + cached
      }
      return total to available.coerceIn(0, total)
    }
  }
}

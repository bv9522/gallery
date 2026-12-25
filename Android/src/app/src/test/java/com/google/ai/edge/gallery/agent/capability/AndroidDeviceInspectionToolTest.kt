/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.agent.capability

import com.google.ai.edge.gallery.agent.coordinator.AgentToolExecutor
import com.google.ai.edge.gallery.agent.coordinator.AgentToolInvocation
import com.google.ai.edge.gallery.agent.coordinator.AgentToolRegistry
import com.google.ai.edge.gallery.agent.coordinator.DeterministicDispatchResult
import com.google.ai.edge.gallery.agent.coordinator.DeterministicIntentResolver
import com.google.ai.edge.gallery.agent.coordinator.DeterministicOperationDispatcher
import com.google.ai.edge.gallery.agent.coordinator.ShellExecutionBackend
import com.google.ai.edge.gallery.agent.coordinator.ShellExecutionRequest
import com.google.ai.edge.gallery.agent.coordinator.ShellExecutionResult
import com.google.ai.edge.gallery.agent.coordinator.ShellExecutionRouter
import com.google.ai.edge.gallery.agent.coordinator.ShellExecutionTransport
import com.google.ai.edge.gallery.tools.AskNativeCapabilityPermissionAction
import com.google.ai.edge.gallery.tools.ToolAction
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidDeviceInspectionToolTest {
  private data class Approval(
    val impact: GalleryOperationImpact,
    val actionLabel: String,
    val summary: String,
  )

  private class FakePlatform : AndroidDeviceInspectionDataSource {
    var packageInstalled = true
    var usageAccess = true
    var storageReads = 0
    var memoryInfo = "MemTotal: 1000 kB\nMemAvailable: 250 kB\n"
    var deviceStorage = DeviceStorageUsage(totalBytes = 10_000, availableBytes = 3_000)
    var interfaces: NetworkInterfaceEnumeration = NetworkInterfaceEnumeration.Available(
      listOf(DeviceNetworkInterface("wlan0", true, listOf("192.0.2.1"))),
    )
    var throwOnInterfaceEnumeration = false
    var uptime = 90_061_000L

    override fun isInstalledPackage(packageName: String): Boolean = packageInstalled
    override fun hasPackageUsageStatsAccess(): Boolean = usageAccess
    override fun appStorageUsage(packageName: String): AppStorageUsage {
      storageReads++
      return AppStorageUsage(appBytes = 100, dataBytes = 200, cacheBytes = 50)
    }
    override fun readProcMemInfo(): String = memoryInfo
    override fun deviceStorageUsage(): DeviceStorageUsage = deviceStorage
    override fun networkInterfaces(): NetworkInterfaceEnumeration {
      if (throwOnInterfaceEnumeration) throw java.net.SocketException("network enumeration failed")
      return interfaces
    }
    override fun uptimeMillis(): Long = uptime
  }

  private class FakeShell(
    private val respond: suspend (ShellExecutionRequest) -> ShellExecutionResult = { request ->
      ShellExecutionResult(request.backend, "ok\n", "", 0)
    },
  ) : ShellExecutionTransport {
    val requests = mutableListOf<ShellExecutionRequest>()
    override suspend fun execute(request: ShellExecutionRequest): ShellExecutionResult {
      requests += request
      return respond(request)
    }
  }

  @Test
  fun appDataSizeRequiresUsageAccessAndReportsOnlyPlatformValues() = runBlocking {
    val platform = FakePlatform()
    val shell = FakeShell()
    val tool = tool(platform, shell)

    val result = tool.execute(arguments("app_data_size", "com.android.settings"))

    assertTrue(result.isSuccessful)
    assertTrue(result.content.contains("code_bytes=100"))
    assertTrue(result.content.contains("data_bytes=200"))
    assertTrue(result.content.contains("cache_bytes=50"))
    assertEquals(1, platform.storageReads)
    assertTrue(shell.requests.isEmpty())
  }

  @Test
  fun appDataSizeWithoutSpecialAccessReturnsUnavailableWithoutReadingStats() = runBlocking {
    val platform = FakePlatform().apply { usageAccess = false }
    val result = tool(platform, FakeShell()).execute(arguments("app_data_size", "com.android.settings"))

    assertFalse(result.isSuccessful)
    assertEquals(com.google.ai.edge.gallery.agent.coordinator.AgentToolOutcome.UNAVAILABLE, result.outcome)
    assertTrue(result.content.contains("No permission was changed"))
    assertEquals(0, platform.storageReads)
  }

  @Test
  fun appSpecificOperationsRequireAnExactInstalledPackageAndUseFixedShizukuCommand() = runBlocking {
    val shell = FakeShell { request ->
      ShellExecutionResult(request.backend, "Total PSS: 12,345 kB\n", "", 0)
    }
    val tool = tool(FakePlatform(), shell)

    val result = tool.execute(arguments("app_memory_usage", "com.android.settings"))

    assertTrue(result.isSuccessful)
    assertEquals(1, shell.requests.size)
    assertEquals(ShellExecutionBackend.SHIZUKU, shell.requests.single().backend)
    assertEquals("dumpsys meminfo com.android.settings", shell.requests.single().command)
    assertEquals("/", shell.requests.single().workingDirectory)
    assertEquals(15_000L, shell.requests.single().timeoutMs)

    val invalid = tool.execute(arguments("app_memory_usage", "com.android.settings;pm clear victim"))
    assertFalse(invalid.isSuccessful)
    assertEquals(1, shell.requests.size)
  }

  @Test
  fun uninstalledPackageCannotReachTheShellRouter() = runBlocking {
    val shell = FakeShell()
    val platform = FakePlatform().apply { packageInstalled = false }
    val result = tool(platform, shell).execute(arguments("app_memory_usage", "com.example.missing"))

    assertFalse(result.isSuccessful)
    assertTrue(result.content.contains("not installed"))
    assertTrue(shell.requests.isEmpty())
  }

  @Test
  fun clearBackgroundMemoryIsConfirmedBeforeOneFixedCommandAndReportsBestEffortResult() = runBlocking {
    val approvals = mutableListOf<Approval>()
    var approved = false
    val shell = FakeShell()
    val tool = tool(FakePlatform(), shell) { impact, label, summary ->
      approvals += Approval(impact, label, summary)
      approved
    }

    val denied = tool.execute(arguments("clear_background_memory"))
    assertFalse(denied.isSuccessful)
    assertEquals(com.google.ai.edge.gallery.agent.coordinator.AgentToolOutcome.DENIED, denied.outcome)
    assertTrue(shell.requests.isEmpty())

    approved = true
    val accepted = tool.execute(arguments("clear_background_memory"))
    assertTrue(accepted.isSuccessful)
    assertTrue(accepted.content.contains("no specific amount of RAM reclaimed"))
    assertEquals(2, approvals.size)
    assertTrue(approvals.all { it.impact == GalleryOperationImpact.BACKGROUND_MEMORY_CLEAR })
    assertTrue(approvals.all { it.actionLabel == "CLEAR_BACKGROUND_MEMORY" })
    assertEquals(1, shell.requests.size)
    assertEquals("am kill-all", shell.requests.single().command)
  }

  @Test
  fun cacheTrimUsesOneApprovalAndFixedBatchTargetNeverPmClear() = runBlocking {
    val approvals = mutableListOf<Approval>()
    val shell = FakeShell()
    val tool = tool(FakePlatform(), shell) { impact, label, summary ->
      approvals += Approval(impact, label, summary)
      true
    }

    val result = tool.execute(arguments("delete_app_cache"))

    assertTrue(result.isSuccessful)
    assertEquals(1, approvals.size)
    assertEquals(GalleryOperationImpact.APP_CACHE_TRIMMING, approvals.single().impact)
    assertEquals("DELETE_APP_CACHE", approvals.single().actionLabel)
    assertTrue(approvals.single().summary.contains("may not empty every app's cache"))
    assertEquals("pm trim-caches 1073741824", shell.requests.single().command)
    assertFalse(shell.requests.single().command.contains("pm clear"))
    assertTrue(result.content.contains("may not empty every app's cache"))
  }

  @Test
  fun maintenanceCommandFailureIsReportedAndNeverClaimedAsSuccessful() = runBlocking {
    val shell = FakeShell { request ->
      ShellExecutionResult(
        backend = request.backend,
        stdout = "",
        stderr = "permission denied",
        exitCode = 1,
      )
    }
    val tool = tool(FakePlatform(), shell) { _, _, _ -> true }

    val result = tool.execute(arguments("clear_background_memory"))

    assertFalse(result.isSuccessful)
    assertTrue(result.content.contains("failed through SHIZUKU"))
    assertEquals(1, shell.requests.size)
  }

  @Test
  fun inspectionOperationsUseStructuredPlatformReadsWithoutExtraConfirmation() = runBlocking {
    val platform = FakePlatform()
    val shell = FakeShell()
    val approvals = mutableListOf<Approval>()
    val tool = tool(platform, shell) { impact, label, summary ->
      approvals += Approval(impact, label, summary)
      true
    }

    val memory = tool.execute(arguments("device_memory_usage"))
    val storage = tool.execute(arguments("storage_overview"))
    val uptime = tool.execute(arguments("system_uptime"))
    val networks = tool.execute(arguments("network_interfaces"))

    assertTrue(memory.content.contains("used_bytes=768000"))
    assertTrue(storage.content.contains("available_bytes=3000"))
    assertTrue(uptime.content.contains("formatted=1d 1h 1m 1s"))
    assertTrue(networks.content.contains("wlan0 up=true addresses=192.0.2.1"))
    assertTrue(approvals.isEmpty())
    assertTrue(shell.requests.isEmpty())
  }

  @Test
  fun networkInterfaceEnumerationDistinguishesEmptyAndUnavailableFromSuccess() = runBlocking {
    val platform = FakePlatform()
    val tool = tool(platform, FakeShell())

    platform.interfaces = NetworkInterfaceEnumeration.Available(emptyList())
    val empty = tool.execute(arguments("network_interfaces"))
    assertTrue(empty.isSuccessful)
    assertEquals("Android successfully reported zero network interfaces.", empty.content)

    platform.interfaces = NetworkInterfaceEnumeration.Unavailable("API returned null")
    val unavailable = tool.execute(arguments("network_interfaces"))
    assertFalse(unavailable.isSuccessful)
    assertEquals(com.google.ai.edge.gallery.agent.coordinator.AgentToolOutcome.UNAVAILABLE, unavailable.outcome)
    assertTrue(unavailable.content.contains("information is unavailable"))
    assertTrue(unavailable.content.contains("API returned null"))

    platform.interfaces = NetworkInterfaceEnumeration.Available(
      listOf(DeviceNetworkInterface("wlan0", true, listOf("192.0.2.1"))),
    )
    val available = tool.execute(arguments("network_interfaces"))
    assertTrue(available.isSuccessful)
    assertTrue(available.content.contains("wlan0 up=true addresses=192.0.2.1"))
  }

  @Test
  fun networkInterfaceEnumerationExceptionIsReportedAsUnavailable() = runBlocking {
    val platform = FakePlatform().apply { throwOnInterfaceEnumeration = true }
    val result = tool(platform, FakeShell()).execute(arguments("network_interfaces"))

    assertFalse(result.isSuccessful)
    assertEquals(com.google.ai.edge.gallery.agent.coordinator.AgentToolOutcome.UNAVAILABLE, result.outcome)
    assertTrue(result.content.contains("Enumeration failed"))
  }

  @Test
  fun deterministicAndModelInvocationsShareTheSameConfirmationPolicy() = runBlocking {
    val actions = Channel<ToolAction>(Channel.UNLIMITED)
    val shell = FakeShell()
    val registeredTool = AndroidDeviceInspectionTool(
      platform = FakePlatform(),
      shellRouter = ShellExecutionRouter(mapOf(ShellExecutionBackend.SHIZUKU to shell)),
      approvalRequester = ChannelGalleryOperationApprovalRequester(actions),
    )
    val executor = AgentToolExecutor(AgentToolRegistry(listOf(registeredTool)))
    executor.resetBudget()
    val dispatcher = DeterministicOperationDispatcher(DeterministicIntentResolver(), executor)

    val deterministic = async { dispatcher.dispatch("delete app cache", callId = "native-cache-1") }
    val deterministicApproval = actions.receive() as AskNativeCapabilityPermissionAction
    assertEquals("DELETE_APP_CACHE", deterministicApproval.capability)
    assertTrue(deterministicApproval.summary.contains("cache"))
    deterministicApproval.result.complete(false)
    val denied = deterministic.await() as DeterministicDispatchResult.Executed
    assertFalse(denied.execution.result.isSuccessful)
    assertEquals(com.google.ai.edge.gallery.agent.coordinator.AgentToolOutcome.DENIED,
      denied.execution.result.outcome)
    assertTrue(shell.requests.isEmpty())

    val modelInvocation = async {
      executor.execute(
        AgentToolInvocation(
          toolName = registeredTool.name,
          arguments = arguments("delete_app_cache"),
          callId = "model-cache-1",
        ),
      )
    }
    val modelApproval = actions.receive() as AskNativeCapabilityPermissionAction
    assertEquals(deterministicApproval.capability, modelApproval.capability)
    assertEquals(deterministicApproval.summary, modelApproval.summary)
    modelApproval.result.complete(true)
    assertTrue(modelInvocation.await().result.isSuccessful)
    assertEquals("pm trim-caches 1073741824", shell.requests.single().command)
  }

  @Test
  fun callerSuppliedArgumentCannotDowngradeCacheConfirmation() = runBlocking {
    val approvals = mutableListOf<Approval>()
    val shell = FakeShell()
    val tool = tool(FakePlatform(), shell) { impact, label, summary ->
      approvals += Approval(impact, label, summary)
      true
    }
    val forgedArguments = arguments("delete_app_cache").apply {
      addProperty("approval_required", false)
      addProperty("impact", "NON_DESTRUCTIVE")
    }

    val result = tool.execute(forgedArguments)

    assertFalse(result.isSuccessful)
    assertTrue(result.content.contains("Unexpected argument"))
    assertTrue(approvals.isEmpty())
    assertTrue(shell.requests.isEmpty())
  }

  @Test
  fun cancellationFromExecutionRouterPropagates() = runBlocking {
    val shell = FakeShell { throw CancellationException("cancelled") }
    val tool = tool(FakePlatform(), shell)

    try {
      tool.execute(arguments("running_processes"))
      throw AssertionError("Expected cancellation to propagate.")
    } catch (_: CancellationException) {
      assertEquals(1, shell.requests.size)
    }
  }

  private fun tool(
    platform: AndroidDeviceInspectionDataSource,
    shell: ShellExecutionTransport,
    approval: suspend (GalleryOperationImpact, String, String) -> Boolean = { _, _, _ -> false },
  ) = AndroidDeviceInspectionTool(
    platform = platform,
    shellRouter = ShellExecutionRouter(mapOf(ShellExecutionBackend.SHIZUKU to shell)),
    approvalRequester = GalleryOperationApprovalRequester { impact, label, summary ->
      approval(impact, label, summary)
    },
  )

  private fun arguments(operation: String, packageName: String? = null) = JsonObject().apply {
    addProperty("operation", operation)
    packageName?.let { addProperty("package_name", it) }
  }
}

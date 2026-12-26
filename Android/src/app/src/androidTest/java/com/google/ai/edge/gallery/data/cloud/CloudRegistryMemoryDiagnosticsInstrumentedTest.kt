/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.data.cloud

import android.os.Debug
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.datastore.core.DataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.ai.edge.gallery.CloudModelRegistrySerializer
import com.google.ai.edge.gallery.proto.CloudModelRegistryData
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in CI diagnostics for separating Registry initialization cost from resolver-suite
 * accumulation. These tests report measurements; they intentionally do not enforce a memory
 * threshold, because emulator heap limits differ from physical devices.
 */
@RunWith(AndroidJUnit4::class)
class CloudRegistryMemoryDiagnosticsInstrumentedTest {
  @Test
  fun experiment1MeasuresSingleRegistryInitializationPeakAndRetainedMemory() {
    val result = kotlinx.coroutines.runBlocking { initializeFreshRegistry(iteration = 1) }
    assertTrue("Bundled Registry should contain records", result.recordCount > 0)
    Log.i(TAG, "EXPERIMENT_1_SINGLE_LOAD ${result.describe()}")
  }

  @Test
  fun experiment2MeasuresRepeatedFreshRegistryInitializationAndRetention() {
    repeat(REPEATED_LOAD_COUNT) { index ->
      val result = kotlinx.coroutines.runBlocking { initializeFreshRegistry(iteration = index + 1) }
      System.gc()
      System.runFinalization()
      System.gc()
      Thread.sleep(GC_SETTLE_MILLIS)
      val afterGc = captureMemory()
      Log.i(
        TAG,
        "EXPERIMENT_2_REPEATED_LOAD iteration=${index + 1} " +
          "peakHeapMB=${toMb(result.peakHeapBytes)} " +
          "afterInit=${result.afterInitialize.describe()} " +
          "afterOverview=${result.afterOverview.describe()} " +
          "afterScopeCancelAndGc=${afterGc.describe()} " +
          "maxHeapMB=${toMb(afterGc.maxHeapBytes)}",
      )
    }
  }

  private suspend fun initializeFreshRegistry(iteration: Int): RegistryLoadMeasurements {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "registry-memory-${iteration}-${UUID.randomUUID()}.pb")
    val dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    try {
      val dataStore = DataStoreFactory.create(
        scope = dataStoreScope,
        serializer = CloudModelRegistrySerializer,
        produceFile = { file },
      )
      val repository = CloudModelRegistryRepository(
        dataStore = dataStore,
        seedSource = CloudModelRegistrySeedSource {
          context.assets.open("cloud_model_registry_seed.bin")
        },
      )

      val before = captureMemory()
      val runtime = Runtime.getRuntime()
      val peakHeap = AtomicLong(before.usedHeapBytes)
      val sampling = AtomicBoolean(true)
      val sampler = Thread({
        while (sampling.get()) {
          val used = runtime.totalMemory() - runtime.freeMemory()
          peakHeap.accumulateAndGet(used) { previous, observed -> maxOf(previous, observed) }
          try {
            Thread.sleep(SAMPLE_INTERVAL_MILLIS)
          } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            break
          }
        }
      }, "registry-memory-sampler").apply {
        isDaemon = true
        start()
      }

      val startedAt = SystemClock.elapsedRealtime()
      try {
        val migration = repository.initialize()
        val afterInitialize = captureMemory()
        val overview = repository.overview()
        val afterOverview = captureMemory()
        assertEquals(migration.records, overview.records.size)
        return RegistryLoadMeasurements(
          iteration = iteration,
          processId = Process.myPid(),
          packageName = context.packageName,
          elapsedMillis = SystemClock.elapsedRealtime() - startedAt,
          recordCount = overview.records.size,
          before = before,
          afterInitialize = afterInitialize,
          afterOverview = afterOverview,
          peakHeapBytes = peakHeap.get(),
        )
      } finally {
        sampling.set(false)
        sampler.join(SAMPLER_JOIN_MILLIS)
      }
    } finally {
      dataStoreScope.cancel()
      file.delete()
    }
  }

  private data class RegistryLoadMeasurements(
    val iteration: Int,
    val processId: Int,
    val packageName: String,
    val elapsedMillis: Long,
    val recordCount: Int,
    val before: MemorySample,
    val afterInitialize: MemorySample,
    val afterOverview: MemorySample,
    val peakHeapBytes: Long,
  ) {
    fun describe(): String =
      "iteration=$iteration pid=$processId package=$packageName " +
        "elapsedMs=$elapsedMillis records=$recordCount " +
        "before={${before.describe()}} " +
        "afterInitialize={${afterInitialize.describe()}} " +
        "afterOverview={${afterOverview.describe()}} " +
        "sampledPeakHeapMB=${toMb(peakHeapBytes)}"
  }

  private data class MemorySample(
    val usedHeapBytes: Long,
    val maxHeapBytes: Long,
    val nativeHeapBytes: Long,
    val pssKilobytes: Long,
  ) {
    fun describe(): String =
      "heapUsedMB=${toMb(usedHeapBytes)} " +
        "heapMaxMB=${toMb(maxHeapBytes)} " +
        "nativeHeapMB=${toMb(nativeHeapBytes)} " +
        "pssMB=${if (pssKilobytes >= 0) pssKilobytes / 1024 else -1}"
  }

  private companion object {
    const val TAG = "CloudRegistryMemory"
    const val REPEATED_LOAD_COUNT = 3
    const val SAMPLE_INTERVAL_MILLIS = 10L
    const val SAMPLER_JOIN_MILLIS = 1_000L
    const val GC_SETTLE_MILLIS = 200L

    fun captureMemory(): MemorySample {
      val runtime = Runtime.getRuntime()
      return MemorySample(
        usedHeapBytes = runtime.totalMemory() - runtime.freeMemory(),
        maxHeapBytes = runtime.maxMemory(),
        nativeHeapBytes = Debug.getNativeHeapAllocatedSize(),
        pssKilobytes = runCatching { Debug.getPss() }.getOrDefault(-1L),
      )
    }

    fun toMb(bytes: Long): Long = bytes / (1024L * 1024L)
  }
}

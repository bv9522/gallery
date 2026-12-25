/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.testing

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.test.runner.AndroidJUnitRunner
import java.io.InputStreamReader

/** Keeps device-hosted UI tests on screen and prevents a locked device hiding Compose hierarchies. */
class GalleryAndroidJUnitRunner : AndroidJUnitRunner() {
  override fun onCreate(arguments: Bundle?) {
    super.onCreate(arguments)
    (targetContext.applicationContext as Application).registerActivityLifecycleCallbacks(
      object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
          activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
      }
    )
  }

  override fun onStart() {
    runShellCommand("input keyevent KEYCODE_WAKEUP")
    Thread.sleep(1_000)
    runShellCommand("wm dismiss-keyguard")
    Thread.sleep(1_000)

    val windowState = runShellCommand("dumpsys window")
    check(!windowState.contains("isKeyguardShowing=true")) {
      "Compose instrumentation requires an awake, unlocked device. " +
        "The keyguard is still showing; unlock the test device and rerun connected tests."
    }

    super.onStart()
  }

  private fun runShellCommand(command: String): String {
    val descriptor: ParcelFileDescriptor = uiAutomation.executeShellCommand(command)
    return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
      InputStreamReader(input).buffered().use { it.readText() }
    }
  }
}

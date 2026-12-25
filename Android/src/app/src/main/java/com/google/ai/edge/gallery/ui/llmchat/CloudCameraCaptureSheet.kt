/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.ui.llmchat

import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlipCameraAndroid
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.ai.edge.gallery.R
import java.util.concurrent.Executors

private const val CLOUD_CAMERA_TAG = "CloudCameraCapture"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CloudCameraCaptureSheet(
  onCaptured: (Bitmap) -> Unit,
  onDismiss: () -> Unit,
  onCaptureError: () -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val previewUseCase = remember { Preview.Builder().build() }
  val captureUseCase = remember {
    val preferredSize = Size(512, 512)
    val selector =
      ResolutionSelector.Builder()
        .setResolutionStrategy(
          ResolutionStrategy(
            preferredSize,
            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
          )
        )
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        .build()
    ImageCapture.Builder().setResolutionSelector(selector).build()
  }
  val executor = remember { Executors.newSingleThreadExecutor() }
  var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
  var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
  var frontCameraAvailable by remember { mutableStateOf(false) }

  fun bindCamera() {
    cameraProvider?.let { provider ->
      try {
        val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
        provider.unbindAll()
        provider.bindToLifecycle(lifecycleOwner, selector, previewUseCase, captureUseCase)
      } catch (error: Exception) {
        Log.w(CLOUD_CAMERA_TAG, "Camera preview could not be started.", error)
        onCaptureError()
      }
    }
  }

  LaunchedEffect(Unit) {
    try {
      val provider = ProcessCameraProvider.awaitInstance(context)
      cameraProvider = provider
      frontCameraAvailable = provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
      bindCamera()
    } catch (error: Exception) {
      Log.w(CLOUD_CAMERA_TAG, "Camera could not be opened.", error)
      onCaptureError()
    }
  }
  LaunchedEffect(cameraProvider, lensFacing) { bindCamera() }
  DisposableEffect(Unit) {
    onDispose {
      cameraProvider?.unbindAll()
      if (!executor.isShutdown) executor.shutdown()
    }
  }

  ModalBottomSheet(onDismissRequest = onDismiss) {
    Box(modifier = Modifier.fillMaxSize()) {
      AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { previewView ->
          PreviewView(previewView).also {
          previewUseCase.surfaceProvider = it.surfaceProvider
          cameraProvider?.let { provider ->
            runCatching {
              val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
              provider.bindToLifecycle(lifecycleOwner, selector, previewUseCase, captureUseCase)
            }.onFailure { error ->
              Log.w(CLOUD_CAMERA_TAG, "Camera preview could not be bound.", error)
              onCaptureError()
            }
          }
        }
        },
        update = { previewUseCase.surfaceProvider = it.surfaceProvider },
      )
      IconButton(
        onClick = onDismiss,
        colors = IconButtonDefaults.iconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
      ) {
        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_close_icon))
      }
      IconButton(
        onClick = {
          captureUseCase.takePicture(
            executor,
            object : ImageCapture.OnImageCapturedCallback() {
              override fun onCaptureSuccess(image: ImageProxy) {
                try {
                  val bitmap = image.toBitmap()
                  val rotation = image.imageInfo.rotationDegrees
                  val rotated = if (rotation == 0) bitmap else {
                    val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                    Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                  }
                  val scale = minOf(1f, 512f / maxOf(rotated.width, rotated.height))
                  val bounded = if (scale < 1f) {
                    Bitmap.createScaledBitmap(
                      rotated,
                      (rotated.width * scale).toInt().coerceAtLeast(1),
                      (rotated.height * scale).toInt().coerceAtLeast(1),
                      true,
                    )
                  } else rotated
                  onCaptured(bounded)
                } catch (error: Exception) {
                  Log.w(CLOUD_CAMERA_TAG, "Captured image could not be decoded.", error)
                  onCaptureError()
                } finally {
                  image.close()
                }
              }

              override fun onError(exception: ImageCaptureException) {
                Log.w(CLOUD_CAMERA_TAG, "Photo could not be captured.", exception)
                onCaptureError()
              }
            },
          )
        },
        colors = IconButtonDefaults.iconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp).size(64.dp)
          .border(2.dp, MaterialTheme.colorScheme.onPrimary, CircleShape),
      ) {
        Icon(Icons.Rounded.PhotoCamera, contentDescription = stringResource(R.string.cd_camera_shutter_icon), tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(36.dp))
      }
      if (frontCameraAvailable) {
        IconButton(
          onClick = {
            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
              CameraSelector.LENS_FACING_FRONT
            } else CameraSelector.LENS_FACING_BACK
          },
          colors = IconButtonDefaults.iconButtonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
          modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 40.dp, end = 32.dp).size(48.dp),
        ) {
          Icon(Icons.Rounded.FlipCameraAndroid, contentDescription = stringResource(R.string.cd_toggle_front_back_camera_icon))
        }
      }
    }
  }
}

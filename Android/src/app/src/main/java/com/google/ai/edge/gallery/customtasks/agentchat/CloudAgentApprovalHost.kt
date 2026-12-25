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

package com.google.ai.edge.gallery.customtasks.agentchat

import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.ui.common.BaseGalleryWebViewClient
import com.google.ai.edge.gallery.ui.common.GalleryWebView
import com.google.ai.edge.gallery.tools.AskArtifactGenerationPermissionAction
import com.google.ai.edge.gallery.tools.AskInfoToolAction
import com.google.ai.edge.gallery.tools.AskMcpToolCallPermissionAction
import com.google.ai.edge.gallery.tools.AskNativeCapabilityPermissionAction
import com.google.ai.edge.gallery.tools.AskRemoteImageGenerationPermissionAction
import com.google.ai.edge.gallery.tools.AskShellCommandPermissionAction
import com.google.ai.edge.gallery.tools.AuthenticateBiometricToolAction
import com.google.ai.edge.gallery.tools.CallJsToolAction
import com.google.ai.edge.gallery.tools.CapturePhotoToolAction
import com.google.ai.edge.gallery.tools.OpenAccessibilitySettingsToolAction
import com.google.ai.edge.gallery.tools.OpenDocumentTreeToolAction
import com.google.ai.edge.gallery.tools.OpenMediaSessionSettingsToolAction
import com.google.ai.edge.gallery.tools.PermissionResult
import com.google.ai.edge.gallery.tools.PlayMediaToolAction
import com.google.ai.edge.gallery.tools.RequestPermissionToolAction
import com.google.ai.edge.gallery.tools.ShareContentToolAction
import com.google.ai.edge.gallery.tools.SkillProgressToolAction
import com.google.ai.edge.gallery.tools.SkillResultToolAction
import com.google.ai.edge.gallery.tools.SpeakTextToolAction
import com.google.ai.edge.gallery.tools.ToolAction
import com.google.ai.edge.gallery.ui.common.tts.TtsPlaybackController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Approval surface for cloud Agent sessions. Tool execution remains in the native coordinator;
 * this host only completes the exact approval requests emitted through the shared action channel.
 * Actions without a cloud-capable UI handler fail closed rather than being silently accepted.
 */
private const val TAG = "CloudAgentApprovalHost"

@Composable
fun CloudAgentApprovalHost(
  actionChannel: ReceiveChannel<ToolAction>?,
  mcpManagerViewModel: McpManagerViewModel,
  ttsController: TtsPlaybackController?,
  onSkillProgress: (SkillProgressToolAction) -> Unit,
  onSkillResult: (SkillResultToolAction) -> Unit,
) {
  var mcpAction by remember { mutableStateOf<AskMcpToolCallPermissionAction?>(null) }
  var nativeAction by remember { mutableStateOf<AskNativeCapabilityPermissionAction?>(null) }
  var shellAction by remember { mutableStateOf<AskShellCommandPermissionAction?>(null) }
  var artifactAction by remember { mutableStateOf<AskArtifactGenerationPermissionAction?>(null) }
  var remoteImageAction by remember { mutableStateOf<AskRemoteImageGenerationPermissionAction?>(null) }
  var askInfoAction by remember { mutableStateOf<AskInfoToolAction?>(null) }
  var askInfoValue by remember { mutableStateOf("") }
  var jsAction by remember { mutableStateOf<CallJsToolAction?>(null) }
  var skillWebView by remember { mutableStateOf<WebView?>(null) }
  var needsSkillWebView by remember { mutableStateOf(false) }
  var permissionAction by remember { mutableStateOf<RequestPermissionToolAction?>(null) }
  var photoAction by remember { mutableStateOf<CapturePhotoToolAction?>(null) }
  var documentTreeAction by remember { mutableStateOf<OpenDocumentTreeToolAction?>(null) }
  var mediaAction by remember { mutableStateOf<PlayMediaToolAction?>(null) }
  var biometricAction by remember { mutableStateOf<AuthenticateBiometricToolAction?>(null) }
  val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    permissionAction?.result?.complete(granted)
    permissionAction = null
  }
  val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
    photoAction?.result?.complete(success)
    photoAction = null
  }
  val documentTreeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
    documentTreeAction?.result?.complete(uri?.toString())
    documentTreeAction = null
  }
  val context = LocalContext.current
  val skillWebViewClient = remember(context) { CloudSkillWebViewClient(context) }
  val skillJavascriptBridge = remember { CloudSkillJavascriptBridge() }

  LaunchedEffect(actionChannel) {
    val channel = actionChannel ?: return@LaunchedEffect
    for (action in channel) {
      when (action) {
        is AskNativeCapabilityPermissionAction -> {
          nativeAction = action
          action.result.await()
          nativeAction = null
        }
        is AskShellCommandPermissionAction -> {
          shellAction = action
          action.result.await()
          shellAction = null
        }
        is AskArtifactGenerationPermissionAction -> {
          artifactAction = action
          action.result.await()
          artifactAction = null
        }
        is AskRemoteImageGenerationPermissionAction -> {
          remoteImageAction = action
          action.result.await()
          remoteImageAction = null
        }
        is AskMcpToolCallPermissionAction -> {
          mcpAction = action
          action.result.await()
          mcpAction = null
        }
        is RequestPermissionToolAction -> {
          permissionAction = action
          permissionLauncher.launch(action.permission)
          action.result.await()
          permissionAction = null
        }
        is AskInfoToolAction -> {
          askInfoValue = ""
          askInfoAction = action
          action.result.await()
          askInfoAction = null
        }
        is CallJsToolAction -> {
          needsSkillWebView = true
          jsAction = action
          action.result.await()
          jsAction = null
        }
        is AuthenticateBiometricToolAction -> {
          biometricAction = action
          val activity = context.findFragmentActivity()
          if (activity == null) {
            action.result.complete(null)
          } else {
            runCatching {
              val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                  override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    action.result.complete(result)
                    action.cancelPrompt = null
                  }
                  override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    action.result.complete(null)
                    action.cancelPrompt = null
                  }
                },
              )
              action.cancelPrompt = { activity.runOnUiThread { prompt.cancelAuthentication() } }
              val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle(action.title)
                .setSubtitle(action.subtitle)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButtonText("Cancel")
                .build()
              if (action.cryptoObject == null) prompt.authenticate(promptInfo)
              else prompt.authenticate(promptInfo, action.cryptoObject)
            }.onFailure {
              action.cancelPrompt = null
              action.result.complete(null)
            }
            action.result.await()
          }
          biometricAction = null
        }
        is CapturePhotoToolAction -> {
          photoAction = action
          runCatching { photoLauncher.launch(Uri.parse(action.contentUri)) }
            .onFailure {
              Log.w(TAG, "Could not launch the camera activity.", it)
              action.result.complete(false)
            }
          action.result.await()
          photoAction = null
        }
        is OpenDocumentTreeToolAction -> {
          documentTreeAction = action
          runCatching { documentTreeLauncher.launch(null) }
            .onFailure {
              Log.w(TAG, "Could not launch the document tree picker.", it)
              action.result.complete(null)
            }
          action.result.await()
          documentTreeAction = null
        }
        is PlayMediaToolAction -> {
          mediaAction = action
          action.result.await()
          mediaAction = null
        }
        is SpeakTextToolAction -> {
          val controller = ttsController
          if (controller != null && controller.isAvailable) {
            controller.startPlayback(
              messageId = "cloud-agent-speech-${System.currentTimeMillis()}",
              text = action.text,
              includeIncompleteTail = true,
              capabilityName = "llm_agent_chat",
            )
            action.result.complete(true)
          } else {
            action.result.complete(false)
          }
        }
        is ShareContentToolAction -> {
          runCatching {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
              type = action.mimeType
              action.text?.let { putExtra(Intent.EXTRA_TEXT, it) }
              action.contentUri?.let { value ->
                val uri = Uri.parse(value)
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(context.contentResolver, action.displayName ?: "Shared file", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
              }
            }
            context.startActivity(Intent.createChooser(sendIntent, action.chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
          }.onSuccess { action.result.complete(true) }
            .onFailure { action.result.complete(false) }
        }
        is OpenMediaSessionSettingsToolAction -> {
          val opened = runCatching {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
          }.isSuccess
          action.result.complete(opened)
        }
        is OpenAccessibilitySettingsToolAction -> {
          val opened = runCatching {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
          }.isSuccess
          action.result.complete(opened)
        }
        is SkillProgressToolAction -> onSkillProgress(action)
        is SkillResultToolAction -> onSkillResult(action)
      }
    }
  }

  val pendingActions by rememberUpdatedState(
    listOfNotNull(
      mcpAction,
      nativeAction,
      shellAction,
      artifactAction,
      remoteImageAction,
      askInfoAction,
      jsAction,
      permissionAction,
      photoAction,
      documentTreeAction,
      mediaAction,
      biometricAction,
    )
  )
  DisposableEffect(actionChannel) {
    onDispose {
      pendingActions.forEach { pending ->
        when (pending) {
          is AskMcpToolCallPermissionAction -> pending.result.complete(PermissionResult.DENY)
          is AskNativeCapabilityPermissionAction -> pending.result.complete(false)
          is AskShellCommandPermissionAction -> pending.result.complete(false)
          is AskArtifactGenerationPermissionAction -> pending.result.complete(false)
          is AskRemoteImageGenerationPermissionAction -> pending.result.complete(false)
          is AskInfoToolAction -> pending.result.complete("")
          is CallJsToolAction -> pending.result.complete("{\"error\":\"Cloud Agent screen closed during skill execution.\"}")
          is RequestPermissionToolAction -> pending.result.complete(false)
          is CapturePhotoToolAction -> pending.result.complete(false)
          is OpenDocumentTreeToolAction -> pending.result.complete(null)
          is PlayMediaToolAction -> pending.result.complete(false)
          is AuthenticateBiometricToolAction -> {
            pending.cancelPrompt?.invoke()
            pending.result.complete(null)
          }
        }
      }
    }
  }

  LaunchedEffect(jsAction, skillWebView) {
    val action = jsAction ?: return@LaunchedEffect
    val webView = skillWebView ?: return@LaunchedEffect
    try {
      withTimeout(15_000L) {
        suspendCancellableCoroutine<Unit> { continuation ->
          skillWebViewClient.setPageLoadListener {
            skillWebViewClient.setPageLoadListener(null)
            if (continuation.isActive) continuation.resume(Unit)
          }
          webView.post { webView.loadUrl(action.url) }
          continuation.invokeOnCancellation {
            skillWebViewClient.setPageLoadListener(null)
            webView.post { webView.stopLoading() }
          }
        }
      }
      val result = withTimeout(60_000L) {
        suspendCancellableCoroutine<String> { continuation ->
          skillJavascriptBridge.onResult = { value ->
            if (continuation.isActive) continuation.resume(value)
          }
          val safeData = JSONObject.quote(action.data)
          val safeSecret = JSONObject.quote(action.secret)
          val script = """
            (async function() {
              var startTs = Date.now();
              while (typeof ai_edge_gallery_get_result !== 'function') {
                await new Promise(resolve => setTimeout(resolve, 100));
                if (Date.now() - startTs > 10000) {
                  throw new Error('Skill entry point was not ready.');
                }
              }
              var result = await ai_edge_gallery_get_result($safeData, $safeSecret);
              AiEdgeGallery.onResultReady(result);
            })().catch(function(error) {
              AiEdgeGallery.onResultReady(JSON.stringify({error: String(error)}));
            });
          """.trimIndent()
          webView.post { webView.evaluateJavascript(script, null) }
          continuation.invokeOnCancellation { skillJavascriptBridge.onResult = null }
        }
      }
      action.result.complete(result)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      Log.w("CloudAgentApprovalHost", "Cloud Agent skill JavaScript execution failed.", error)
      val message = JSONObject.quote(error.message ?: error.javaClass.simpleName)
      action.result.complete("{\"error\":$message}")
    } finally {
      skillJavascriptBridge.onResult = null
      skillWebViewClient.setPageLoadListener(null)
    }
  }

  // Do not create a platform WebView during chat startup. It is only needed for JS skills.
  if (needsSkillWebView) {
    GalleryWebView(
      modifier = Modifier.size(1.dp),
      onWebViewCreated = { webView ->
        skillWebView = webView
        webView.addJavascriptInterface(skillJavascriptBridge, "AiEdgeGallery")
      },
      customWebViewClient = skillWebViewClient,
    )
  }

  askInfoAction?.let { action ->
    SecretEditorDialog(
      title = action.dialogTitle,
      fieldLabel = action.fieldLabel,
      value = askInfoValue,
      onValueChange = { askInfoValue = it },
      onDone = {
        action.result.complete(askInfoValue)
        askInfoAction = null
      },
      onDismiss = {
        action.result.complete("")
        askInfoAction = null
      },
    )
  }

  mediaAction?.let { action ->
    AgentMediaPlaybackDialog(
      action = action,
      onDismiss = { mediaAction = null },
    )
  }

  mcpAction?.let { action ->
    McpToolCallPermissionDialog(
      toolName = action.toolName,
      argument = action.argument,
      onResult = { result ->
        action.result.complete(result)
        if (result == PermissionResult.ALWAYS_ALLOW) {
          val server = mcpManagerViewModel.uiState.value.mcpServers.firstOrNull { state ->
            state.mcpServer.toolsList.any { it.name == action.toolName }
          }
          server?.mcpServer?.url?.let { url ->
            mcpManagerViewModel.setMcpToolAlwaysAllow(url, action.toolName, true)
          }
        }
      },
    )
  }
  nativeAction?.let { action ->
    NativeCapabilityPermissionDialog(
      capability = action.capability,
      summary = action.summary,
      onResult = { action.result.complete(it) },
    )
  }
  shellAction?.let { action ->
    ShellCommandPermissionDialog(
      backend = action.backend,
      command = action.command,
      workingDirectory = action.workingDirectory,
      timeoutMs = action.timeoutMs,
      maxOutputChars = action.maxOutputChars,
      onResult = { action.result.complete(it) },
    )
  }
  artifactAction?.let { action ->
    ArtifactGenerationPermissionDialog(
      format = action.format,
      fileName = action.fileName,
      destination = action.destination,
      estimatedBytes = action.estimatedBytes,
      overwrite = action.overwrite,
      onResult = { action.result.complete(it) },
    )
  }
  remoteImageAction?.let { action ->
    AlertDialog(
      onDismissRequest = { action.result.complete(false) },
      title = { Text("Allow remote image generation?") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Provider: ${action.providerId}", fontWeight = FontWeight.Bold)
          Text("Prompt: ${action.prompt}")
          Text("Output: ${action.outputMimeType}")
          if (action.sourceImageLabels.isNotEmpty()) {
            Text("Source images: ${action.sourceImageLabels.joinToString()}")
          }
          Text(
            "This sends the displayed prompt and listed source images to the named provider.",
            color = MaterialTheme.colorScheme.error,
          )
        }
      },
      confirmButton = {
        TextButton(onClick = { action.result.complete(true) }) { Text("Allow once") }
      },
      dismissButton = {
        TextButton(onClick = { action.result.complete(false) }) { Text("Deny") }
      },
    )
  }
}


private class CloudSkillWebViewClient(context: Context) : BaseGalleryWebViewClient(context) {
  private var pageLoadListener: (() -> Unit)? = null

  fun setPageLoadListener(listener: (() -> Unit)?) {
    pageLoadListener = listener
  }

  override fun onPageFinished(view: WebView?, url: String?) {
    super.onPageFinished(view, url)
    pageLoadListener?.invoke()
  }
}

private class CloudSkillJavascriptBridge {
  @Volatile var onResult: ((String) -> Unit)? = null

  @JavascriptInterface
  fun onResultReady(result: String) {
    onResult?.invoke(result)
  }
}


private fun Context.findFragmentActivity(): FragmentActivity? =
  when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
  }

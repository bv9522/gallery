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

import android.content.Context
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.LocalContext
import com.google.ai.edge.gallery.common.LOCAL_URL_BASE
import com.google.ai.edge.gallery.ui.common.BaseGalleryWebViewClient
import com.google.ai.edge.gallery.ui.common.GalleryWebView
import org.json.JSONObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.MaterialTheme
import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.tools.*
import com.google.ai.edge.gallery.ui.common.tts.TtsPlaybackController
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.launch

/**
 * Approval surface for cloud Agent sessions. Tool execution remains in the native coordinator;
 * this host only completes the exact approval requests emitted through the shared action channel.
 * Actions without a cloud-capable UI handler fail closed rather than being silently accepted.
 */
@Composable
fun CloudAgentApprovalHost(
  actionChannel: ReceiveChannel<ToolAction>?,
  mcpManagerViewModel: McpManagerViewModel,
  ttsController: TtsPlaybackController?,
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
        is RequestPermissionToolAction -> action.result.complete(false)
        is AskInfoToolAction -> {
          askInfoValue = ""
          askInfoAction = action
          action.result.await()
          askInfoAction = null
        }
        is CallJsToolAction -> {
          jsAction = action
          action.result.await()
          jsAction = null
        }
        is AuthenticateBiometricToolAction -> action.result.complete(null)
        is CapturePhotoToolAction -> action.result.complete(false)
        is OpenDocumentTreeToolAction -> action.result.complete(null)
        is PlayMediaToolAction -> action.result.complete(false)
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
        is CallJsToolAction -> action.result.complete("{\"error\":\"This action is not available in cloud Agent chat yet.\"}")
        is ShareContentToolAction -> action.result.complete(false)
        is OpenMediaSessionSettingsToolAction -> action.result.complete(false)
        is OpenAccessibilitySettingsToolAction -> action.result.complete(false)
        is SkillProgressToolAction -> Unit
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
    } catch (error: Exception) {
      Log.w("CloudAgentApprovalHost", "Cloud Agent skill JavaScript execution failed.", error)
      val message = JSONObject.quote(error.message ?: error.javaClass.simpleName)
      action.result.complete("{\\"error\\":$message}")
    } finally {
      skillJavascriptBridge.onResult = null
      skillWebViewClient.setPageLoadListener(null)
    }
  }

  GalleryWebView(
    modifier = Modifier.size(1.dp),
    onWebViewCreated = { webView ->
      skillWebView = webView
      webView.addJavascriptInterface(skillJavascriptBridge, "AiEdgeGallery")
    },
    customWebViewClient = skillWebViewClient,
  )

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

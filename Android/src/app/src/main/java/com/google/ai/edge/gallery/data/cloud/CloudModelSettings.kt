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

package com.google.ai.edge.gallery.data.cloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

data class RestoredCloudModelSettings(
  val temperature: Float?,
  val maxOutputTokens: Int,
  val thinkingLevel: CloudThinkingLevel?,
)

/** Parses saved settings defensively; invalid values fall back to provider defaults and limits. */
internal fun restoreCloudModelSettings(
  settingsJson: String?,
  outputTokenLimit: Int,
  supportedThinkingLevels: Set<CloudThinkingLevel> = emptySet(),
): RestoredCloudModelSettings {
  require(outputTokenLimit > 0)
  val settings = settingsJson?.let {
    runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull()
  }
  val temperature = (settings?.get("temperature") as? JsonPrimitive)
    ?.doubleOrNull?.toFloat()?.takeIf { it.isFinite() && it in 0f..2f }
  val savedOutputLimit = (settings?.get("maxOutputTokens") as? JsonPrimitive)?.intOrNull
    ?.takeIf { it > 0 }
  val maxOutputTokens = savedOutputLimit?.coerceAtMost(outputTokenLimit) ?: outputTokenLimit
  val thinkingLevel = (settings?.get("thinkingLevel") as? JsonPrimitive)
    ?.content?.let { runCatching { CloudThinkingLevel.valueOf(it) }.getOrNull() }
    ?.takeIf { it in supportedThinkingLevels }
  return RestoredCloudModelSettings(temperature, maxOutputTokens, thinkingLevel)
}

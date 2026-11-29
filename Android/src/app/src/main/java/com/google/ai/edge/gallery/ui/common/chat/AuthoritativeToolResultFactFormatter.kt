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

package com.google.ai.edge.gallery.ui.common.chat

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/** A display row derived directly from the retained structured tool result, never model text. */
data class AuthoritativeToolFactRow(
  val path: String,
  val value: String,
  val type: String,
)

/** Deterministic, presentation-only flattening of source-backed structured values. */
object AuthoritativeToolResultFactFormatter {
  fun rows(value: JsonElement?): List<AuthoritativeToolFactRow> {
    if (value == null) return emptyList()
    val result = mutableListOf<AuthoritativeToolFactRow>()
    appendRows(result, "value", value)
    return result
  }

  fun copyText(rows: List<AuthoritativeToolFactRow>): String =
    rows.joinToString("\n") { "${it.path} = ${it.value} [${it.type}]" }

  private fun appendRows(
    rows: MutableList<AuthoritativeToolFactRow>,
    path: String,
    value: JsonElement,
  ) {
    when (value) {
      is JsonObject -> {
        if (value.size() == 0) rows += AuthoritativeToolFactRow(path, "{}", "object")
        value.entrySet().forEach { (key, child) ->
          appendRows(rows, if (path == "value") key else "$path.$key", child)
        }
      }
      is JsonArray -> {
        if (value.size() == 0) rows += AuthoritativeToolFactRow(path, "[]", "array")
        value.forEachIndexed { index, child -> appendRows(rows, "$path[$index]", child) }
      }
      is JsonPrimitive -> when {
        value.isString -> rows += AuthoritativeToolFactRow(path, value.asString, "string")
        value.isBoolean -> rows += AuthoritativeToolFactRow(path, value.asBoolean.toString(), "boolean")
        value.isNumber -> rows += AuthoritativeToolFactRow(path, value.toString(), "number")
        else -> rows += AuthoritativeToolFactRow(path, value.toString(), "primitive")
      }
      is JsonNull -> rows += AuthoritativeToolFactRow(path, "null", "null")
      else -> rows += AuthoritativeToolFactRow(path, value.toString(), "value")
    }
  }
}

/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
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
  const val MAX_FACT_ROWS = 128
  const val MAX_NESTING_DEPTH = 12
  const val MAX_STRING_VALUE_CHARS = 512
  private const val MAX_FACT_PATH_CHARS = 512

  fun rows(value: JsonElement?): List<AuthoritativeToolFactRow> {
    if (value == null) return emptyList()
    val result = mutableListOf<AuthoritativeToolFactRow>()
    appendRows(result, "value", value, depth = 0)
    return result
  }

  fun copyText(rows: List<AuthoritativeToolFactRow>): String =
    rows.joinToString("\n") { "${it.path} = ${it.value} [${it.type}]" }

  private fun appendRows(
    rows: MutableList<AuthoritativeToolFactRow>,
    path: String,
    value: JsonElement,
    depth: Int,
  ) {
    if (rows.size >= MAX_FACT_ROWS) return
    val boundedPath = boundPath(path)
    if (depth >= MAX_NESTING_DEPTH && (value is JsonObject || value is JsonArray)) {
      addFact(rows, AuthoritativeToolFactRow(boundedPath, "Nested value omitted (depth limit).", "truncated"))
      return
    }
    when (value) {
      is JsonObject -> {
        if (value.size() == 0) addFact(rows, AuthoritativeToolFactRow(boundedPath, "{}", "object"))
        value.entrySet().forEach { (key, child) ->
          if (rows.size >= MAX_FACT_ROWS) return
          appendRows(rows, if (path == "value") key else "$path.$key", child, depth + 1)
        }
      }
      is JsonArray -> {
        if (value.size() == 0) addFact(rows, AuthoritativeToolFactRow(boundedPath, "[]", "array"))
        value.forEachIndexed { index, child ->
          if (rows.size >= MAX_FACT_ROWS) return
          appendRows(rows, "$path[$index]", child, depth + 1)
        }
      }
      is JsonPrimitive -> when {
        value.isString -> {
          val raw = value.asString
          val truncated = raw.length > MAX_STRING_VALUE_CHARS
          addFact(rows, AuthoritativeToolFactRow(
            boundedPath,
            if (truncated) raw.take(MAX_STRING_VALUE_CHARS) + "…" else raw,
            if (truncated) "string (truncated)" else "string",
          ))
        }
        value.isBoolean -> addFact(rows, AuthoritativeToolFactRow(boundedPath, value.asBoolean.toString(), "boolean"))
        value.isNumber -> addFact(rows, AuthoritativeToolFactRow(boundedPath, value.toString(), "number"))
        else -> addFact(rows, AuthoritativeToolFactRow(boundedPath, value.toString(), "primitive"))
      }
      is JsonNull -> addFact(rows, AuthoritativeToolFactRow(boundedPath, "null", "null"))
      else -> addFact(rows, AuthoritativeToolFactRow(boundedPath, value.toString(), "value"))
    }
  }

  private fun addFact(rows: MutableList<AuthoritativeToolFactRow>, fact: AuthoritativeToolFactRow) {
    if (rows.size < MAX_FACT_ROWS - 1) {
      rows += fact
    } else if (rows.size == MAX_FACT_ROWS - 1) {
      rows += AuthoritativeToolFactRow("…", "Additional facts omitted (row limit).", "truncated")
    }
  }

  private fun boundPath(path: String): String =
    if (path.length <= MAX_FACT_PATH_CHARS) path
    else path.take(MAX_FACT_PATH_CHARS - 1) + "…"
}

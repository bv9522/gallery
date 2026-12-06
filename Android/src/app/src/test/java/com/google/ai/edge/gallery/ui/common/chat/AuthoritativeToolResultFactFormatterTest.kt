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

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthoritativeToolResultFactFormatterTest {
  @Test
  fun flattensTypedNestedFactsWithoutChangingNumericLexemes() {
    val value = JsonParser.parseString(
      """{"battery_percent":51,"temperature_celsius":25.700,"charging":false,"state":"DISCHARGING","samples":[1,2.50,null],"empty_object":{},"empty_array":[]}"""
    )

    val rows = AuthoritativeToolResultFactFormatter.rows(value)

    assertEquals(
      listOf(
        AuthoritativeToolFactRow("battery_percent", "51", "number"),
        AuthoritativeToolFactRow("temperature_celsius", "25.700", "number"),
        AuthoritativeToolFactRow("charging", "false", "boolean"),
        AuthoritativeToolFactRow("state", "DISCHARGING", "string"),
        AuthoritativeToolFactRow("samples[0]", "1", "number"),
        AuthoritativeToolFactRow("samples[1]", "2.50", "number"),
        AuthoritativeToolFactRow("samples[2]", "null", "null"),
        AuthoritativeToolFactRow("empty_object", "{}", "object"),
        AuthoritativeToolFactRow("empty_array", "[]", "array"),
      ),
      rows,
    )
  }

  @Test
  fun handlesTopLevelScalarAndEmptyStructuredValues() {
    assertEquals(
      listOf(AuthoritativeToolFactRow("value", "42", "number")),
      AuthoritativeToolResultFactFormatter.rows(JsonParser.parseString("42")),
    )
    assertTrue(AuthoritativeToolResultFactFormatter.rows(null).isEmpty())
  }

  @Test
  fun copiedFactsIncludePathsValuesAndTypes() {
    val rows = AuthoritativeToolResultFactFormatter.rows(
      JsonParser.parseString("""{"voltage_millivolts":3686,"brand":"samsung"}""")
    )

    assertEquals(
      "voltage_millivolts = 3686 [number]\nbrand = samsung [string]",
      AuthoritativeToolResultFactFormatter.copyText(rows),
    )
  }
  @Test
  fun boundsLongStringFactsAndPreservesTruncationLabel() {
    val rows = AuthoritativeToolResultFactFormatter.rows(
      JsonParser.parseString("""{"long":"${"x".repeat(600)}"}""")
    )

    assertEquals(1, rows.size)
    assertEquals(AuthoritativeToolResultFactFormatter.MAX_STRING_VALUE_CHARS + 1, rows.single().value.length)
    assertEquals("string (truncated)", rows.single().type)
    assertTrue(rows.single().value.endsWith("…"))
  }

  @Test
  fun capsFactRowsAndAddsAnExplicitOmissionRow() {
    val values = (0 until 200).joinToString(",")
    val rows = AuthoritativeToolResultFactFormatter.rows(JsonParser.parseString("[$values]"))

    assertEquals(AuthoritativeToolResultFactFormatter.MAX_FACT_ROWS, rows.size)
    assertEquals("truncated", rows.last().type)
    assertTrue(rows.last().value.contains("omitted"))
  }

  @Test
  fun capsNestedObjectFactDepth() {
    var nested = JsonParser.parseString("1")
    repeat(AuthoritativeToolResultFactFormatter.MAX_NESTING_DEPTH + 2) {
      nested = com.google.gson.JsonObject().apply { add("child", nested) }
    }

    val rows = AuthoritativeToolResultFactFormatter.rows(nested)

    assertTrue(rows.any { it.type == "truncated" && it.value.contains("depth limit") })
    assertTrue(rows.size <= AuthoritativeToolResultFactFormatter.MAX_FACT_ROWS)
  }

}

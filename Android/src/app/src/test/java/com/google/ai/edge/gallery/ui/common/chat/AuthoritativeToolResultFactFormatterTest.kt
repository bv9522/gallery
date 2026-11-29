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
}

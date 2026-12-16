/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.sudiptokumar.functionkeyboard.ime.keyboard3.touch

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.io.File

class TopRowNumbersTest : FunSpec({

    context("Gboard-style top row numbers") {
        test("qwertyuiop maps to 1234567890 by position") {
            val row = "qwertyuiop".map { it.toString() }
            row.indices.map { TopRowNumbers.digitFor(row, it) } shouldBe
                listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        }

        test("shift row QWERTYUIOP maps the same") {
            val row = "QWERTYUIOP".map { it.toString() }
            TopRowNumbers.digitFor(row, 0) shouldBe "1"
            TopRowNumbers.digitFor(row, 9) shouldBe "0"
        }

        test("other Latin top rows map by position") {
            val azerty = "azertyuiop".map { it.toString() }
            TopRowNumbers.digitFor(azerty, 0) shouldBe "1"
            TopRowNumbers.digitFor(azerty, 9) shouldBe "0"
        }

        test("non-Latin rows are unaffected") {
            val bangla = listOf("ক", "খ", "গ", "ঘ", "ঙ", "চ", "ছ", "জ", "ঝ", "ঞ")
            TopRowNumbers.isLatinTopRow(bangla) shouldBe false
            TopRowNumbers.digitFor(bangla, 0) shouldBe null
        }

        test("short or mixed rows do not match") {
            TopRowNumbers.digitFor("asdfghjkl".map { it.toString() }, 0) shouldBe null
            TopRowNumbers.digitFor(listOf("q", "w", null, "r", "t", "y", "u", "i", "o", "p"), 0) shouldBe null
            TopRowNumbers.digitFor("1234567890".map { it.toString() }, 0) shouldBe null
        }
    }

    context("symbols layouts") {
        val keyboardDir = File(
            "src/main/assets/extensions/" +
                "io.github.sudiptokumar.functionkeyboard.k3.foundation/keyboard"
        )

        test("every layout has complete Gboard-style symbol pages, no gaps") {
            val files = keyboardDir.listFiles { f -> f.extension == "xml" }.orEmpty()
            files.isNotEmpty() shouldBe true
            for (file in files) {
                val xml = file.readText()
                for (layerId in listOf("symbol-1", "symbol-2")) {
                    val layer = Regex(
                        """<layer id="$layerId">(.*?)</layer>""", RegexOption.DOT_MATCHES_ALL
                    ).find(xml)?.groupValues?.get(1)
                    (layer != null) shouldBe true
                    layer!!.contains("gap") shouldBe false
                }
                xml.contains("sym-bullet sym-sqrt sym-pi sym-divide sym-multiply sym-section sym-delta") shouldBe true
                xml.contains("sym-percent sym-copyright sym-registered sym-trademark sym-check") shouldBe true
            }
        }
    }
})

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

/**
 * Gboard-style long-press numbers for the top letter row: holding the ten
 * keys of a Latin top row types 1..9, 0 by position (q=1 ... p=0 on
 * QWERTY, same positions on QWERTZ/AZERTY/Colemak). Non-Latin rows (e.g.
 * Bangla) never match, so they are unaffected.
 */
object TopRowNumbers {
    val DIGITS: List<String> = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")

    /** True when [rowOutputs] is a ten-key row of single ASCII letters. */
    fun isLatinTopRow(rowOutputs: List<String?>): Boolean {
        return rowOutputs.size == DIGITS.size && rowOutputs.all { output ->
            output != null && output.length == 1 &&
                (output[0] in 'a'..'z' || output[0] in 'A'..'Z')
        }
    }

    /** Digit for the key at [index] in a Latin top row, or null. */
    fun digitFor(rowOutputs: List<String?>, index: Int): String? {
        return if (isLatinTopRow(rowOutputs)) DIGITS.getOrNull(index) else null
    }
}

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

package io.github.sudiptokumar.functionkeyboard.ime.functionrow

/**
 * Placeholders an insert-text custom macro may contain. They are expanded
 * when the macro key is tapped, never when it is saved, so e.g. `{date}`
 * always inserts the day of the tap:
 *
 * - `{clipboard}` — current clipboard text (empty when there is none)
 * - `{selection}` — text selected in the editor (empty when none); the
 *   expanded macro replaces the selection, so this wraps the selection
 * - `{date}` — current date, `yyyy-MM-dd`
 * - `{time}` — current time, `HH:mm`
 * - `{uuid}` — a fresh random UUID
 * - `{|}` — where the cursor lands after insertion (first one wins,
 *   further markers are dropped); without it the cursor stays at the end
 *
 * Unknown placeholders such as `{foo}` are inserted verbatim, and there is
 * no escaping: a literal `{clipboard}` cannot be expressed. Pure Kotlin so
 * expansion and cursor placement are unit tested on the JVM; the caller
 * supplies the live values in [Context].
 */
object MacroTemplate {

    /** Live values for one expansion, supplied by the IME controller. */
    data class Context(
        val clipboard: String = "",
        val selection: String = "",
        val date: String = "",
        val time: String = "",
        val uuid: String = "",
    )

    /**
     * The expanded [text] and the [cursorOffset] within it where the
     * cursor should land, or null to leave the cursor at the end.
     */
    data class Expanded(
        val text: String,
        val cursorOffset: Int?,
    )

    private const val CURSOR_MARKER = "|"

    fun expand(template: String, context: Context): Expanded {
        val out = StringBuilder(template.length)
        var cursorOffset: Int? = null
        var index = 0
        while (index < template.length) {
            val open = template.indexOf('{', index)
            if (open < 0) {
                out.append(template, index, template.length)
                break
            }
            val close = template.indexOf('}', open + 1)
            if (close < 0) {
                out.append(template, index, template.length)
                break
            }
            val replacement = when (template.substring(open + 1, close)) {
                "clipboard" -> context.clipboard
                "selection" -> context.selection
                "date" -> context.date
                "time" -> context.time
                "uuid" -> context.uuid
                CURSOR_MARKER -> {
                    if (cursorOffset == null) {
                        cursorOffset = out.length + (open - index)
                    }
                    ""
                }
                else -> null
            }
            if (replacement == null) {
                // Unknown placeholder: keep it verbatim and move past it.
                out.append(template, index, close + 1)
            } else {
                out.append(template, index, open)
                out.append(replacement)
            }
            index = close + 1
        }
        return Expanded(out.toString(), cursorOffset)
    }
}

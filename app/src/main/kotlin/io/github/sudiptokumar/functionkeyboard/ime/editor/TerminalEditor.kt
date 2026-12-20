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

package io.github.sudiptokumar.functionkeyboard.ime.editor

import android.text.InputType

/**
 * Detects terminal / SSH / code editors, where dictionary help does more
 * harm than good: commands and identifiers must reach the app exactly as
 * typed. When the terminal-aware setting is on, such editors get no
 * autocorrect, no suggestions, no learning, no composing region, no
 * sentence auto-capitalization and no glide typing (raw tap typing only).
 *
 * Detection is deliberately conservative and uses only signals the editor
 * itself provides:
 * - a known terminal, SSH, remote-desktop or code-editor package, or
 * - a raw input type ([InputType.TYPE_NULL]), which is how terminals ask
 *   for key events instead of text, or
 * - a text field that explicitly asks for no suggestions.
 *
 * The core check takes plain values so it can be unit tested on the JVM.
 */
object TerminalEditor {

    /** Packages whose editors are terminals, SSH clients or code editors. */
    private val TERMINAL_PACKAGES: Set<String> = setOf(
        // Terminals
        "com.termux",
        "jackpal.androidterm",
        "jackpal.androidterm2",
        "com.termoneplus",
        "com.offsec.nethunter",
        "com.offsec.nhterm",
        "com.android.virtualization.terminal",
        // SSH clients
        "org.connectbot",
        "com.sonelli.juicessh",
        "com.juicessh",
        "com.server.auditor.ssh.client",
        // Remote desktop (the remote side is a raw keyboard target)
        "com.iiordanov.bVNC",
        "com.iiordanov.freebVNC",
        "com.realvnc.viewer.android",
        "com.microsoft.rdc.androidx",
        // Code editors / IDEs
        "com.spck",
        "com.foxdebug.acode",
        "com.foxdebug.acodefree",
        "com.aide.ui",
        "com.itsaky.androidide",
        "com.aor.droidedit",
        "com.aor.droidedit.pro",
        "com.spartacusrex.spartacuside",
    )

    /** Package prefixes covering add-on apps of a terminal (e.g. Termux:API). */
    private val TERMINAL_PACKAGE_PREFIXES: List<String> = listOf(
        "com.termux.",
    )

    fun isTerminalEditor(packageName: String?, inputType: Int): Boolean {
        if (packageName != null &&
            (packageName in TERMINAL_PACKAGES ||
                TERMINAL_PACKAGE_PREFIXES.any { packageName.startsWith(it) })
        ) {
            return true
        }
        return when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_NULL -> true
            InputType.TYPE_CLASS_TEXT ->
                inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
            else -> false
        }
    }

    fun isTerminalEditor(info: FlorisEditorInfo): Boolean =
        isTerminalEditor(info.packageName, info.inputAttributes.raw)
}

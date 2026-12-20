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
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class TerminalEditorTest : FunSpec({

    val plainText = InputType.TYPE_CLASS_TEXT or
        InputType.TYPE_TEXT_VARIATION_NORMAL or
        InputType.TYPE_TEXT_FLAG_AUTO_CORRECT

    context("package detection") {
        test("known terminal, SSH and code editor packages are terminal editors") {
            for (pkg in listOf(
                "com.termux",
                "com.termux.api",
                "jackpal.androidterm",
                "org.connectbot",
                "com.sonelli.juicessh",
                "com.server.auditor.ssh.client",
                "com.spck",
                "com.foxdebug.acodefree",
                "com.itsaky.androidide",
            )) {
                TerminalEditor.isTerminalEditor(pkg, plainText) shouldBe true
            }
        }

        test("ordinary apps are not terminal editors") {
            for (pkg in listOf(
                "com.whatsapp",
                "com.google.android.gm",
                "org.telegram.messenger",
                "com.termuxx.fake",
                null,
            )) {
                TerminalEditor.isTerminalEditor(pkg, plainText) shouldBe false
            }
        }
    }

    context("input type detection") {
        test("TYPE_NULL raw editors are terminal editors in any app") {
            TerminalEditor.isTerminalEditor("com.example.app", InputType.TYPE_NULL) shouldBe true
            TerminalEditor.isTerminalEditor(null, InputType.TYPE_NULL) shouldBe true
        }

        test("no-suggestions text fields are terminal editors") {
            val noSuggestions = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            TerminalEditor.isTerminalEditor("com.example.app", noSuggestions) shouldBe true
        }

        test("plain, password, email and number fields are not") {
            TerminalEditor.isTerminalEditor("com.example.app", plainText) shouldBe false
            TerminalEditor.isTerminalEditor(
                "com.example.app",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            ) shouldBe false
            TerminalEditor.isTerminalEditor(
                "com.example.app",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            ) shouldBe false
            TerminalEditor.isTerminalEditor(
                "com.example.app",
                InputType.TYPE_CLASS_NUMBER,
            ) shouldBe false
        }
    }
})

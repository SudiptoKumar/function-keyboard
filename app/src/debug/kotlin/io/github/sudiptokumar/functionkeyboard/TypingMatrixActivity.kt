/*
 * Copyright (C) 2026 The Function Keyboard Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package io.github.sudiptokumar.functionkeyboard

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.inputmethod.EditorInfoCompat

/**
 * Debug-build-only typing matrix fields for the emulator proof
 * (.github/scripts/v154-typing.sh). Never in release/beta: this
 * source set is debug only, so no test surface ships to users.
 * One field per editor kind the keyboard must treat differently:
 * normal (autocorrect/suggestions), password, raw (TYPE_NULL),
 * and no-personalized-learning.
 */
class TypingMatrixActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        fun field(label: String, hint: String, configure: EditText.() -> Unit) {
            root.addView(TextView(this).apply { text = label })
            root.addView(
                EditText(this).apply {
                    this.hint = hint
                    minHeight = 140
                    configure()
                },
            )
        }
        field("Normal field", "matrix-normal") {
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            imeOptions = EditorInfo.IME_ACTION_DONE
            requestFocus()
        }
        field("Password field", "matrix-password") {
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        field("Raw field", "matrix-raw") {
            inputType = InputType.TYPE_NULL
        }
        field("No-learning field", "matrix-nolearn") {
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            imeOptions = EditorInfo.IME_ACTION_DONE or
                EditorInfoCompat.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        setContentView(root)
    }
}

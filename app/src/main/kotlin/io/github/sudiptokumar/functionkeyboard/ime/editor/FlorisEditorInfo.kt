/*
 * Copyright (C) 2022-2026 The FlorisBoard Contributors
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

import android.view.inputmethod.EditorInfo
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.emoji2.text.EmojiCompat
import org.k3lp.runtime.K3TextRange

class FlorisEditorInfo private constructor(
    val base: EditorInfo,
    /**
     * Unique editor-session identity assigned by the IME service on
     * start-input. Same package/field-id/input-type in a later
     * session is a different field instance and gets a new id.
     */
    val sessionId: Long = 0L,
) {
    val inputAttributes = InputAttributes.wrap(base.inputType)

    val imeOptions = ImeOptions.wrap(base.imeOptions)

    val isRichInputEditor: Boolean
        get() = inputAttributes.type != InputAttributes.Type.NULL

    val isRawInputEditor: Boolean
        get() = !isRichInputEditor

    val isPasswordEditor: Boolean
        get() = when (inputAttributes.variation) {
            InputAttributes.Variation.PASSWORD,
            InputAttributes.Variation.VISIBLE_PASSWORD,
            InputAttributes.Variation.WEB_PASSWORD,
                -> true
            else -> false
        }

    val packageName: String?
        get() = base.packageName

    /**
     * View identity where the platform exposes it (autofill id,
     * API 36+; EditorInfo has no public window token). It counts
     * only for a true restart of the same editor: rotation
     * recreates the view and legitimately changes it, and it
     * collides across conversations, so for a detached reopen
     * it is neither proof nor veto (gate round 7).
     */
    val viewIdentity: String?
        get() = if (android.os.Build.VERSION.SDK_INT >= 36) {
            runCatching { base.autofillId?.toString() }.getOrNull()
        } else {
            null
        }

    /** Stronger identity for editor-session preservation (H3). */
    val voiceEditorIdentity
        get() = io.github.sudiptokumar.functionkeyboard.ime.voice
            .VoiceEditorIdentity(
                packageName = base.packageName,
                fieldId = base.fieldId,
                fieldName = base.fieldName,
                inputType = base.inputType,
                imeOptions = base.imeOptions,
                hintText = base.hintText?.toString(),
                label = base.label?.toString(),
                privateImeOptions = base.privateImeOptions,
                viewIdentity = viewIdentity,
            )

    /** Stable identity of this field, for dictation editor-token checks. */
    val voiceEditorToken
        get() = io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceEditorToken(
            packageName = base.packageName,
            fieldId = base.fieldId,
            inputType = base.inputType,
            isPassword = isPasswordEditor,
            fieldName = base.fieldName,
            privateImeOptions = base.privateImeOptions,
            viewIdentity = viewIdentity,
            imeOptions = base.imeOptions,
            sessionId = sessionId,
        )

    val initialSelection: K3TextRange
        get() = if (base.initialSelStart >= 0 && base.initialSelEnd >= 0) {
            K3TextRange(base.initialSelStart, base.initialSelEnd)
        } else {
            K3TextRange.Zero
        }

    val initialCapsMode: InputAttributes.CapsMode
        get() = InputAttributes.CapsMode.fromFlags(base.initialCapsMode)

    fun getInitialTextBeforeCursor(n: Int): CharSequence? {
        if (n < 1) return null
        return EditorInfoCompat.getInitialTextBeforeCursor(base, n, 0)
    }

    fun getInitialTextAfterCursor(n: Int): CharSequence? {
        if (n < 1) return null
        return EditorInfoCompat.getInitialTextAfterCursor(base, n, 0)
    }

    fun getInitialSelectedText(): CharSequence? {
        return EditorInfoCompat.getInitialSelectedText(base, 0)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as FlorisEditorInfo

        if (inputAttributes.raw != other.inputAttributes.raw) return false
        if (imeOptions.raw != other.imeOptions.raw) return false
        if (packageName != other.packageName) return false
        if (initialSelection != other.initialSelection) return false
        if (initialCapsMode != other.initialCapsMode) return false
        if (extractedActionLabel != other.extractedActionLabel) return false
        if (extractedActionId != other.extractedActionId) return false

        return true
    }

    override fun hashCode(): Int {
        var result = inputAttributes.raw.hashCode()
        result = 31 * result + imeOptions.raw.hashCode()
        result = 31 * result + packageName.hashCode()
        result = 31 * result + initialSelection.hashCode()
        result = 31 * result + initialCapsMode.hashCode()
        result = 31 * result + extractedActionLabel.hashCode()
        result = 31 * result + extractedActionId
        return result
    }

    val contentMimeTypes: Array<String>
        get() = EditorInfoCompat.getContentMimeTypes(base)

    val extractedActionLabel: String?
        get() = base.actionLabel?.toString()

    val extractedActionId: Int
        get() = base.actionId

    val emojiCompatMetadataVersion: Int
        get() = base.extras?.getInt(EmojiCompat.EDITOR_INFO_METAVERSION_KEY, 0) ?: 0

    val emojiCompatReplaceAll: Boolean
        get() = base.extras?.getBoolean(EmojiCompat.EDITOR_INFO_REPLACE_ALL_KEY, false) ?: false

    companion object {
        val Unspecified = FlorisEditorInfo(EditorInfo())

        fun wrap(editorInfo: EditorInfo, sessionId: Long = 0L) =
            FlorisEditorInfo(editorInfo, sessionId)
    }
}

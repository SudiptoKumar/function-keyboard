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

package io.github.sudiptokumar.functionkeyboard.ime.keyboard3

import android.content.ClipDescription
import android.content.ContentUris
import android.content.Intent
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import io.github.sudiptokumar.functionkeyboard.FlorisApplication
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ClipboardFileStorage
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ClipboardItem
import io.github.sudiptokumar.functionkeyboard.ime.editor.FlorisEditorInfo
import io.github.sudiptokumar.functionkeyboard.ime.editor.ImeOptions
import io.github.sudiptokumar.functionkeyboard.lib.devtools.flogDebug
import io.github.sudiptokumar.functionkeyboard.lib.android.AndroidVersion
import org.k3lp.runtime.K3Editor
import org.k3lp.runtime.K3SurroundingText
import org.k3lp.runtime.K3TextRange
import java.lang.ref.WeakReference
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract

/**
 * True when the editor lives in our own process (Settings
 * preview field). Synchronous InputConnection getters are IPC
 * to the editor main thread; when that is our own main thread,
 * blocked waiting for the reply, the call stalls until the
 * framework timeout and returns null (Karn hang, v1.5.5 audit).
 * Same-process getters must never run; callers trust the local
 * content model instead.
 */
object SameProcessEditor {
    private const val OWN_PACKAGE = "io.github.sudiptokumar.functionkeyboard"

    fun isOwnPackage(packageName: String?): Boolean =
        packageName == OWN_PACKAGE ||
            packageName?.startsWith("$OWN_PACKAGE.") == true
}

open class ImeEditor(
    val ic: WeakReference<InputConnection>,
    val info: FlorisEditorInfo,
) : K3Editor {
    val isSameProcessEditor: Boolean
        get() = SameProcessEditor.isOwnPackage(info.packageName)

    fun getSurroundingText(charsBefore: Int, charsAfter: Int): K3SurroundingText {
        if (isSameProcessEditor) return K3SurroundingText.Empty
        val ic = ic.get() ?: return K3SurroundingText.Empty
        // TODO maybe use eet for getSurroundingText??
//        val eet = ic.getExtractedText(
//            ExtractedTextRequest().apply {
//                token = -1
//                flags = 0
//                hintMaxLines = 10
//                hintMaxChars = 10000
//            },
//            0,
//        )
//        eet.
        val textBeforeCursor = ic.getTextBeforeCursor(charsBefore, 0) ?: return K3SurroundingText.Empty
        val textAfterCursor = ic.getTextAfterCursor(charsAfter, 0) ?: return K3SurroundingText.Empty
        val textSelected = ic.getSelectedText(0) ?: ""
        //val surroundingText = TextUtils.concat(textBeforeCursor, textSelected, textAfterCursor)
        return K3SurroundingText(
            textBefore = textBeforeCursor.toString(),
            textSelected = textSelected.toString(),
            textAfter = textAfterCursor.toString(),
        )
    }

    // Own method, not a K3Editor override: k3lp 0.1.0 (the
    // pinned release, v1.5.4) removed replaceSelection from the
    // interface; the snapshot had it. Behaviour unchanged.
    open fun replaceSelection(text: String, newComposition: K3TextRange?) {
        val ic = ic.get() ?: return
        ic.batchEdit {
            ic.finishComposingText()
            ic.commitText(text, 1)
            if (newComposition != null) {
                ic.setCompositionAssumingNoneSet(newComposition)
            }
        }
    }

    override fun replaceText(
        range: IntRange,
        text: String,
        newSelection: K3TextRange,
        newComposition: K3TextRange?,
    ) {
        val ic = ic.get() ?: return
        val isNewCursorBeforeText = newSelection.isCollapsed() && newSelection.start <= range.first
        val isNewCursorAfterText = newSelection.isCollapsed() && newSelection.end >= range.first + text.length
        val isNewCursorWithinText = !isNewCursorBeforeText && !isNewCursorAfterText
        val newCursorPosition = when {
            isNewCursorBeforeText -> newSelection.start - range.first
            isNewCursorAfterText -> newSelection.end - (range.first + text.length) + 1
            else -> 1 // isNewCursorWithinText
        }
        flogDebug { "isNewCursor beforeText=$isNewCursorBeforeText afterText=$isNewCursorAfterText withinText=$isNewCursorWithinText, newCursorPosition = $newCursorPosition" }
        ic.batchEdit {
            // Karn bug (2026-12-16): autocorrect ate the trailing space.
            // The typed word is a composing region; the API 34 branch never
            // finished it, so the composition span survived over the
            // replacement ("support ") and the next commit replaced that
            // span, swallowing the space ("suportall"). Finish composing
            // before replacing, on every API level.
            ic.finishComposingText()
            if (AndroidVersion.ATLEAST_API34_U) {
                ic.replaceText(range.first, range.last + 1, text, newCursorPosition, null)
            } else {
                ic.setSelection(range.first, range.last + 1)
                ic.commitText(text, newCursorPosition)
            }
            if (isNewCursorWithinText) {
                ic.setSelection(newSelection.start, newSelection.end)
            }
            if (newComposition != null) {
                ic.setCompositionAssumingNoneSet(newComposition)
            }
        }
    }

    /**
     * Replaces [range] (inclusive) with [text] via the classic
     * finish-composing + set-selection + commitText sequence and leaves the
     * cursor after [text]. Used for autocorrect/suggestion commits: the
     * API 34 replaceText path left the old composing word able to resurface
     * and swallow the trailing space (Karn bug 2026-12-16: "teh " showed
     * "the " then reverted to "teh" merged with the next word).
     */
    fun replaceRangeCommit(range: IntRange, text: String) {
        val ic = ic.get() ?: return
        // AOSP-style autocorrect commit: delete the typed word, then commit
        // the replacement. setSelection+commit inside a batch was ignored /
        // reverted by Compose-based editors, resurrecting the original word
        // and eating the trailing space (Karn bug 2026-12-16).
        ic.finishComposingText()
        ic.deleteSurroundingText(range.last - range.first + 1, 0)
        ic.commitText(text, 1)
    }

    /** Moves the cursor to [position]; raw editors may ignore this. */
    fun setSelection(position: Int) {
        val ic = ic.get() ?: return
        ic.setSelection(position, position)
    }

    /** Selects [start]..[end] (selection-delete highlight). */
    fun setSelectionRange(start: Int, end: Int) {
        val ic = ic.get() ?: return
        ic.finishComposingText()
        ic.setSelection(start, end)
    }

    /**
     * Selects [start]..[end] without finishing composing text.
     * Detached-tail insertion restores the user's selection with
     * this, so a word the user is typing meanwhile is not ended.
     */
    fun setSelectionRangeRaw(start: Int, end: Int) {
        val ic = ic.get() ?: return
        ic.setSelection(start, end)
    }

    /**
     * The editor's actual selection from extracted text, or null
     * when the editor does not provide it. Used to tell a stale
     * selection echo from the editor's real cursor position.
     */
    fun getExtractedSelection(): K3TextRange? {
        val extracted = getExtractedText(maxChars = 1_000) ?: return null
        return K3TextRange(
            extracted.startOffset + extracted.selectionStart,
            extracted.startOffset + extracted.selectionEnd,
        )
    }

    /** Extracted editor text with absolute offsets, or null. */
    data class Extracted(
        val text: String,
        val startOffset: Int,
        val selectionStart: Int,
        val selectionEnd: Int,
    ) {
        val absoluteSelection: K3TextRange
            get() = K3TextRange(
                startOffset + selectionStart,
                startOffset + selectionEnd,
            )
    }

    /**
     * Wide extracted text for detached-anchor search and editor
     * identity proof (gate round 4 M2/H3). Null when the editor
     * provides no extracted text: callers must treat that as
     * "unknown", never as an empty field.
     */
    fun getExtractedText(maxChars: Int = 100_000): Extracted? {
        if (isSameProcessEditor) return null
        val ic = ic.get() ?: return null
        val extracted = runCatching {
            ic.getExtractedText(
                ExtractedTextRequest().apply {
                    hintMaxChars = maxChars
                    hintMaxLines = 10_000
                },
                0,
            )
        }.getOrNull() ?: return null
        val text = extracted.text?.toString() ?: return null
        if (extracted.selectionStart < 0 ||
            extracted.selectionEnd < extracted.selectionStart
        ) {
            return null
        }
        return Extracted(
            text = text,
            startOffset = extracted.startOffset,
            selectionStart = extracted.selectionStart,
            selectionEnd = extracted.selectionEnd,
        )
    }

    /**
     * Surrounding text, or null when the editor returns null for
     * either side (gate round 4 M2): unknown context must not
     * read as an empty field or an empty anchor.
     */
    fun getSurroundingTextOrNull(
        charsBefore: Int,
        charsAfter: Int,
    ): K3SurroundingText? {
        if (isSameProcessEditor) return null
        val ic = ic.get() ?: return null
        val before = ic.getTextBeforeCursor(charsBefore, 0)
            ?: return null
        val after = ic.getTextAfterCursor(charsAfter, 0)
            ?: return null
        val selected = ic.getSelectedText(0) ?: ""
        return K3SurroundingText(
            textBefore = before.toString(),
            textSelected = selected.toString(),
            textAfter = after.toString(),
        )
    }

    /**
     * Live dictation partial as composing text in the field itself
     * (Gboard-like), replacing the previous composing partial.
     */
    /**
     * Returns whether the editor accepted the composing text.
     * Web/terminal/non-rich editors may refuse it; the caller then
     * falls back to commit-only dictation instead of desyncing.
     */
    fun setVoiceComposingText(text: String): Boolean {
        val ic = ic.get() ?: return false
        return ic.setComposingText(text, 1)
    }

    /**
     * Commits a finished dictation segment, replacing the composing
     * partial. Deliberately no finishComposingText first: finishing
     * would keep the partial and then duplicate it with the segment.
     */
    /** Returns whether the editor accepted the committed text. */
    fun commitVoiceText(text: String): Boolean {
        val ic = ic.get() ?: return false
        return ic.commitText(text, 1)
    }

    /** Discards only the composing partial (dictation cancelled). */
    fun discardVoiceComposingText(): Boolean {
        val ic = ic.get() ?: return false
        val cleared = ic.setComposingText("", 1)
        val finished = ic.finishComposingText()
        return cleared && finished
    }

    fun finishComposingText() {
        val ic = ic.get() ?: return
        ic.finishComposingText()
    }

    fun performContextMenuAction(actionId: Int): Boolean {
        val ic = ic.get() ?: return false
        return ic.performContextMenuAction(actionId)
    }

    fun performClipboardCopy(): Boolean {
        val ic = ic.get() ?: return false
        return ic.performContextMenuAction(android.R.id.copy)
    }

    fun performClipboardCut(): Boolean {
        val ic = ic.get() ?: return false
        return ic.performContextMenuAction(android.R.id.cut)
    }

    fun performClipboardPaste(): Boolean {
        val ic = ic.get() ?: return false
        return ic.performContextMenuAction(android.R.id.paste)
    }

    fun performClipboardPasteMedia(item: ClipboardItem): Boolean {
        val ic = ic.get() ?: return false
        val uri = item.uri ?: return false
        val mimeTypes = item.mimeTypes
        val id = ContentUris.parseId(uri)
        val appContext = FlorisApplication.getHack() // TODO this is a hack
        val file = ClipboardFileStorage.getFileForId(appContext, id)
        if (!file.exists()) return false
        val inputContentInfo = InputContentInfoCompat(
            uri,
            ClipDescription("clipboard media file", mimeTypes.toTypedArray()),
            null,
        )
        ic.finishComposingText()
        val flags = InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION
        return InputConnectionCompat.commitContent(ic, info.base, inputContentInfo, flags, null)
    }

    fun performSelectAll(): Boolean {
        val ic = ic.get() ?: return false
        ic.finishComposingText()
        return if (info.isRawInputEditor) {
            sendDownUpKeyEvent(KeyEvent.KEYCODE_A, meta(ctrl = true))
        } else {
            ic.performContextMenuAction(android.R.id.selectAll)
        }
    }

    fun performTextShare(): Boolean {
        val selectedText = getSurroundingText(0, 0).textSelected

        if (selectedText.isEmpty()) return false

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, selectedText)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val chooser = Intent.createChooser(intent, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return try {
            val appContext = FlorisApplication.getHack()  // TODO this is a hack
            appContext.startActivity(chooser)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun performUndo(): Boolean {
        return sendDownUpKeyEvent(KeyEvent.KEYCODE_Z, meta(ctrl = true))
    }

    fun performRedo(): Boolean {
        return sendDownUpKeyEvent(KeyEvent.KEYCODE_Z, meta(ctrl = true, shift = true))
    }

    fun performEditorAction(action: ImeOptions.Action) {
        val ic = ic.get() ?: return
        ic.performEditorAction(action.toInt())
    }

    private fun meta(
        ctrl: Boolean = false,
        alt: Boolean = false,
        shift: Boolean = false,
    ): Int {
        var metaState = 0
        if (ctrl) {
            metaState = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        }
        if (alt) {
            metaState = metaState or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        }
        if (shift) {
            metaState = metaState or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        }
        return metaState
    }

    private fun InputConnection.sendDownKeyEvent(keyCode: Int, metaState: Int, downTime: Long) {
        sendKeyEvent(
            KeyEvent(
                downTime, downTime,
                KeyEvent.ACTION_DOWN, keyCode, 0, metaState, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
            )
        )
    }

    private fun InputConnection.sendUpKeyEvent(keyCode: Int, metaState: Int, downTime: Long, upTime: Long) {
        sendKeyEvent(
            KeyEvent(
                downTime, upTime,
                KeyEvent.ACTION_UP, keyCode, 0, metaState, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
            )
        )
    }

    fun sendDownUpKeyEvent(keyCode: Int, metaState: Int = 0): Boolean {
        val ic = ic.get() ?: return false
        val downTime = SystemClock.uptimeMillis()
        ic.sendDownKeyEvent(keyCode, metaState, downTime)
        val upTime = SystemClock.uptimeMillis()
        ic.sendUpKeyEvent(keyCode, metaState, downTime, upTime)
        return true
    }

    override fun setComposition(newComposition: K3TextRange?) {
        val ic = ic.get() ?: return
        if (newComposition == null || newComposition.isCollapsed()) {
            ic.finishComposingText()
        } else {
            ic.setComposingRegion(newComposition.start, newComposition.end)
        }
    }

    private fun InputConnection.setCompositionAssumingNoneSet(newComposition: K3TextRange) {
        if (newComposition.isCollapsed()) return
        setComposingRegion(newComposition.start, newComposition.end)
    }

    private inline fun InputConnection.batchEdit(block: () -> Unit) {
        contract {
            callsInPlace(block, InvocationKind.EXACTLY_ONCE)
        }
        beginBatchEdit()
        try {
            block()
        } finally {
            endBatchEdit()
        }
    }

    companion object {
        /**
         * The input connection update cursor flags.
         *
         * MUST NOT contain filter flags, as these behave strangely with some editors!!
         */
        const val CURSOR_UPDATES = InputConnection.CURSOR_UPDATE_MONITOR or InputConnection.CURSOR_UPDATE_IMMEDIATE

        val Disconnected = ImeEditor(
            ic = WeakReference(null),
            info = FlorisEditorInfo.Unspecified,
        )
    }
}

/*
 * Copyright (C) 2021-2026 The FlorisBoard Contributors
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

package io.github.sudiptokumar.functionkeyboard

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.inputmethodservice.ExtractEditText
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.LocaleList
import android.util.Size
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodManager
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import io.github.sudiptokumar.functionkeyboard.app.FlorisAppActivity
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.ime.ImeUiMode
import io.github.sudiptokumar.functionkeyboard.ime.editor.FlorisEditorInfo
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.isFullscreenInputRequired
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeEditor
import io.github.sudiptokumar.functionkeyboard.ime.landscapeinput.ExtractedInputRootView
import io.github.sudiptokumar.functionkeyboard.ime.landscapeinput.LandscapeInputUiMode
import io.github.sudiptokumar.functionkeyboard.ime.lifecycle.LifecycleInputMethodService
import io.github.sudiptokumar.functionkeyboard.ime.nlp.NlpInlineAutofill
import io.github.sudiptokumar.functionkeyboard.ime.smartbar.createInlineSuggestionUiStyleBundle
import io.github.sudiptokumar.functionkeyboard.ime.theme.WallpaperChangeReceiver
import io.github.sudiptokumar.functionkeyboard.ime.voice.OfflineVoiceManager
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceAnchorProofCheck
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceEditorChangeAction
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceEditorIdentity
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceEditorStartTracker
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceEditorToken
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceInputActivity
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoicePasswordGate
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceSystemVoiceCommit
import io.github.sudiptokumar.functionkeyboard.ime.window.ImeRootView
import io.github.sudiptokumar.functionkeyboard.ime.window.ImeWindowController
import io.github.sudiptokumar.functionkeyboard.lib.devtools.LogTopic
import io.github.sudiptokumar.functionkeyboard.lib.devtools.flogDebug
import io.github.sudiptokumar.functionkeyboard.lib.devtools.flogError
import io.github.sudiptokumar.functionkeyboard.lib.devtools.flogInfo
import io.github.sudiptokumar.functionkeyboard.lib.devtools.flogWarning
import io.github.sudiptokumar.functionkeyboard.lib.util.InputMethodUtils
import io.github.sudiptokumar.functionkeyboard.lib.util.debugSummarize
import io.github.sudiptokumar.functionkeyboard.lib.util.launchActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import io.github.sudiptokumar.functionkeyboard.lib.android.AndroidInternalR
import io.github.sudiptokumar.functionkeyboard.lib.android.AndroidVersion
import io.github.sudiptokumar.functionkeyboard.lib.android.systemServiceOrNull
import io.github.sudiptokumar.functionkeyboard.lib.kotlin.collectIn
import io.github.sudiptokumar.functionkeyboard.lib.kotlin.collectLatestIn
import org.k3lp.runtime.K3TextRange
import java.lang.ref.WeakReference

/**
 * Global weak reference for the [FlorisImeService] class. This is needed as certain actions (request hide, switch to
 * another input method, getting the editor instance / input connection, etc.) can only be performed by an IME
 * service class and no context-bound managers. This reference is exclusively used by the companion helper methods
 * of [FlorisImeService], which provide a safe and memory-leak-free way of performing certain actions on the Floris
 * input method service instance.
 */
private var FlorisImeServiceReference = WeakReference<FlorisImeService?>(null)

/**
 * Core class responsible for linking together all managers and UI composables to provide an IME service. Sets
 * up the window and context to be lifecycle-aware, so LiveData and Jetpack Compose can be used without issues.
 */
class FlorisImeService : LifecycleInputMethodService() {
    companion object {
        private val InlineSuggestionUiSmallestSize = Size(0, 0)
        private val InlineSuggestionUiBiggestSize = Size(Int.MAX_VALUE, Int.MAX_VALUE)

        fun currentInputConnection(): InputConnection? {
            return FlorisImeServiceReference.get()?.currentInputConnection
        }

        /**
         * Hides the IME and launches [FlorisAppActivity].
         */
        fun launchSettings() {
            val ims = FlorisImeServiceReference.get() ?: return
            ims.requestHideSelf(0)
            ims.launchActivity(FlorisAppActivity::class) {
                it.flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }

        fun showUi() {
            val ims = FlorisImeServiceReference.get() ?: return
            ims.showUi()
        }

        fun hideUi() {
            val ims = FlorisImeServiceReference.get() ?: return
            ims.hideUi()
        }

        fun switchToPrevInputMethod(): Boolean {
            val ims = FlorisImeServiceReference.get() ?: return false
            return ims.switchToPrevInputMethod()
        }

        fun switchToNextInputMethod(): Boolean {
            val ims = FlorisImeServiceReference.get() ?: return false
            return ims.switchToNextInputMethod()
        }

        fun switchToVoiceInputMethod(): Boolean {
            val ims = FlorisImeServiceReference.get() ?: return false
            return ims.switchToVoiceInputMethod()
        }

        /**
         * Editor token of the field dictation would land in
         * now, with the tracker's session id (gate round 8).
         * The system recognizer captures it at launch and
         * rechecks it before committing, so recognized text
         * can never land in a field switched to meanwhile, or
         * in a password field. While an editor start is still
         * pending (onStartInput seen, final callback not yet,
         * gate round 9) there is no token at all: the current
         * EditorInfo already describes the new field while the
         * session id still names the established one, and a
         * token mixing the two could commit into a
         * same-looking switched-to field. Null refuses.
         */
        fun currentVoiceEditorToken(): VoiceEditorToken? {
            val ims = FlorisImeServiceReference.get() ?: return null
            if (ims.editorStartTracker.hasPendingStart) return null
            if (ims.editorStartTracker.currentSessionId == 0L) {
                return null
            }
            val info = ims.currentInputEditorInfo ?: return null
            return FlorisEditorInfo.wrap(
                info, ims.editorStartTracker.currentSessionId,
            ).voiceEditorToken
        }

        /**
         * Karn v1.2.3 voice fallback: no enabled voice IME ->
         * system speech recognizer UI via VoiceInputActivity.
         * The system app owns the microphone for this path;
         * this app's RECORD_AUDIO/INTERNET permissions are for
         * opt-in offline voice only. Never a silent no-op: the
         * activity shows a guide if no recognizer exists, and
         * refuses plainly if the field changed or is a
         * password field when the result returns (round 8).
         */
        fun launchVoiceRecognizer(): Boolean {
            val ims = FlorisImeServiceReference.get() ?: return false
            val token = currentVoiceEditorToken()
            // No captured editor (none current, or a start
            // still pending, gate round 9), or a password
            // field: refuse plainly here instead of opening a
            // recognizer whose text could never land safely.
            if (token == null || token.isPassword) {
                OfflineVoiceManager.showError(
                    if (token?.isPassword == true) {
                        VoicePasswordGate.REFUSAL_TEXT
                    } else {
                        VoiceSystemVoiceCommit.FIELD_CHANGED_TEXT
                    },
                )
                return false
            }
            return try {
                ims.launchActivity(VoiceInputActivity::class) {
                    it.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    VoiceInputActivity.putEditorToken(it, token)
                }
                true
            } catch (_: Exception) {
                false
            }
        }

        fun showImePicker(): Boolean {
            val ims = FlorisImeServiceReference.get() ?: return false
            return InputMethodUtils.showImePicker(ims)
        }

        fun switchToNextSubtype() {
            val ims = FlorisImeServiceReference.get() ?: return
            ims.subtypeManager.switchToNextSubtype()
        }

        fun switchToPrevSubtype() {
            val ims = FlorisImeServiceReference.get() ?: return
            ims.subtypeManager.switchToPrevSubtype()
        }

        fun windowControllerOrNull(): ImeWindowController? {
            val ims = FlorisImeServiceReference.get() ?: return null
            return ims.windowController
        }
    }

    fun hideUi() {
        requestHideSelf(0)
    }

    /**
     * Show the Ime UI
     *
     * Note: This function can be replaced with a `requestShowSelf(0)`
     * call once we've set the minApiLevel to 28 (Android 9)
     */
    fun showUi() {
        if (AndroidVersion.ATLEAST_API28_P) {
            requestShowSelf(0)
        } else {
            @Suppress("DEPRECATION")
            systemServiceOrNull(InputMethodManager::class)
                ?.showSoftInputFromInputMethod(currentInputBinding.connectionToken, 0)
        }
    }


    /**
     * Switch to previous input method
     *
     * Note: This function can be replaced with a `switchToPreviousInputMethod()`
     * call once we've set the minApiLevel to 28 (Android 9)
     *
     * @return true if the switch was successful
     */
    fun switchToPrevInputMethod(): Boolean {
        val imm = systemServiceOrNull(InputMethodManager::class)
        try {
            if (AndroidVersion.ATLEAST_API28_P) {
                return switchToPreviousInputMethod()
            } else {
                window.window?.let { window ->
                    @Suppress("DEPRECATION")
                    return imm?.switchToLastInputMethod(window.attributes.token) == true
                }
            }
        } catch (e: Exception) {
            flogError { "Unable to switch to the previous IME" }
            imm?.showInputMethodPicker()
        }
        return false
    }

    /**
     * Switch to next input method
     *
     * Note: This function can be replaced with a `switchToNextInputMethod(false)`
     * call once we've set the minApiLevel to 28 (Android 9)
     *
     * @return true if the switch was successful
     */
    fun switchToNextInputMethod(): Boolean {
        val imm = systemServiceOrNull(InputMethodManager::class)
        try {
            if (AndroidVersion.ATLEAST_API28_P) {
                return switchToNextInputMethod(false)
            } else {
                window.window?.let { window ->
                    @Suppress("DEPRECATION")
                    return imm?.switchToNextInputMethod(window.attributes.token, false) == true
                }
            }
        } catch (e: Exception) {
            flogError { "Unable to switch to the next IME" }
            imm?.showInputMethodPicker()
        }
        return false
    }

    /**
     * Switch to next input method
     *
     * Note: The inner part of this function can be replaced with a
     *
     * `switchInputMethod(el.id, el.getSubtypeAt(i))` call once we've set the minApiLevel to 28 (Android 9)
     *
     * @return true if the switch was successful
     */
    fun switchToVoiceInputMethod(): Boolean {
        val imm = systemServiceOrNull(InputMethodManager::class) ?: return false
        val list: List<InputMethodInfo> = imm.enabledInputMethodList
        for (el in list) {
            for (i in 0 until el.subtypeCount) {
                // Check if the subtype is a voice input method.
                // We need to hardcode 'voice' here because the SUBTYPE_MODE_VOICE constant is private.
                // https://cs.android.com/android/platform/superproject/+/android-latest-release:frameworks/base/core/java/android/view/inputmethod/InputMethodManager.java;drc=2b278ab3ac73bb5596327aac1298df85cd94e454;l=309
                if (el.getSubtypeAt(i).mode != "voice") continue
                if (AndroidVersion.ATLEAST_API28_P) {
                    switchInputMethod(el.id, el.getSubtypeAt(i))
                    return true
                } else {
                    window.window?.let { window ->
                        @Suppress("DEPRECATION")
                        imm.setInputMethod(window.attributes.token, el.id)
                        return true
                    }
                }
            }
        }
        // TODO we have no access to interactionController here
        // showShortToastSync("Failed to find voice IME, do you have one installed?")
        return false
    }

    private val prefs by FlorisPreferenceStore
    private val appContext = inferFlorisApplication()
    val storageController = appContext.storageController
    val imeController = appContext.imeController
    val themeController = appContext.themeController

    private val nlpManager by nlpManager()
    private val subtypeManager by subtypeManager()

    val windowController = ImeWindowController(prefs, lifecycleScope)

    private val systemLocalesFlow = MutableStateFlow(LocaleList())
    var resourcesContext by mutableStateOf(this as Context)
        private set

    private val wallpaperChangeReceiver = WallpaperChangeReceiver()

    /**
     * Editor-session tracker for dictation tokens (round 6 M2):
     * the previous identity is overwritten only at the final
     * start callback, a refused restart is recorded from both
     * callbacks under the normalized identity, and a preserved
     * field (true restart, or detached reopen with strong proof)
     * keeps its session id and its dictation.
     */
    private val editorStartTracker = VoiceEditorStartTracker()

    /**
     * Ends dictation for an editor change that is not a proven
     * same field. A restart (rotation) whose identity could
     * not be proven finalizes the visible partial and decodes
     * the tail detached instead of discarding it; a genuine
     * field switch cancels as before. At onStartInput the
     * restart finalize is deferred (round 8 low): the anchor
     * proof may only become readable at the view callback,
     * and finalizing first would end dictation before that
     * proof could preserve it.
     */
    private fun endVoiceForEditorChange(
        sameField: Boolean,
        restarting: Boolean,
        finalCallback: Boolean,
    ) {
        when (
            VoiceEditorChangeAction.decide(
                sameField, restarting, finalCallback,
            )
        ) {
            VoiceEditorChangeAction.Action.NONE,
            VoiceEditorChangeAction.Action.DEFER -> Unit
            VoiceEditorChangeAction.Action.FINALIZE ->
                OfflineVoiceManager.finalizeSessionForEditorChange()
            VoiceEditorChangeAction.Action.CANCEL ->
                OfflineVoiceManager.cancelSession()
        }
    }

    private fun editorIdentity(info: EditorInfo?): VoiceEditorIdentity? =
        info?.let { FlorisEditorInfo.wrap(it).voiceEditorIdentity }

    /**
     * Extracted-text anchor proof for an ambiguous fieldId-0
     * editor (gate round 4 H3, round 5 anchor floor): a strong,
     * unique registered anchor (full or committed alone) must
     * occur in the new editor's extracted text near the
     * original position; an empty or short anchor is not
     * identity. Falls back to the EditorInfo initial text around
     * the cursor when the connection provides no extracted text;
     * no text at all is no proof, never a guess.
     */
    private fun anchorProofFor(
        info: EditorInfo?,
    ): VoiceAnchorProofCheck.Proof {
        val proof = OfflineVoiceManager.editorAnchorProof()
            ?: return VoiceAnchorProofCheck.Proof.NONE
        // Same-process editor: synchronous getter stalls our
        // own main thread; fall through to EditorInfo initial
        // text, which is local data, not IPC.
        val extracted = if (
            io.github.sudiptokumar.functionkeyboard.ime.keyboard3
                .SameProcessEditor.isOwnPackage(info?.packageName)
        ) {
            null
        } else runCatching {
            currentInputConnection?.getExtractedText(
                android.view.inputmethod.ExtractedTextRequest().apply {
                    hintMaxChars = 100_000
                    hintMaxLines = 10_000
                },
                0,
            )
        }.getOrNull()
        if (extracted?.text != null &&
            extracted.selectionStart >= 0 &&
            extracted.selectionEnd >= extracted.selectionStart
        ) {
            return VoiceAnchorProofCheck.proofFor(
                proof = proof,
                extractedText = extracted.text.toString(),
                extractedStartOffset = extracted.startOffset,
                selectionStart = extracted.startOffset +
                    extracted.selectionStart,
                selectionEnd = extracted.startOffset +
                    extracted.selectionEnd,
            )
        }
        if (info == null) return VoiceAnchorProofCheck.Proof.NONE
        val wrapped = FlorisEditorInfo.wrap(info)
        val before = wrapped.getInitialTextBeforeCursor(10_000)
            ?.toString() ?: return VoiceAnchorProofCheck.Proof.NONE
        val selected = wrapped.getInitialSelectedText()
            ?.toString() ?: ""
        val after = wrapped.getInitialTextAfterCursor(10_000)
            ?.toString() ?: ""
        val selection = wrapped.initialSelection
        return VoiceAnchorProofCheck.proofFor(
            proof = proof,
            extractedText = before + selected + after,
            extractedStartOffset = selection.min - before.length,
            selectionStart = selection.min,
            selectionEnd = selection.max,
        )
    }

    /**
     * Same field again: a true restart (rotation) preserves the
     * editor session on field identity, and hide/reopen while a
     * detached voice tail is still decoding preserves it only
     * with a strong, unique anchor proof (round 6 H1, round 7:
     * view identity is neither proof nor veto there) - fieldId,
     * name, hint and view identity are looks every empty
     * composer shares, so a different conversation refuses and
     * the tail drops with a plain notice. The tracker decides
     * both start callbacks against the same previous identity
     * and finalizes only at the last one.
     */
    private fun editorStartDecision(
        info: EditorInfo?,
        restarting: Boolean,
        callback: (
            VoiceEditorIdentity,
            Boolean,
            VoiceAnchorProofCheck.Proof,
        ) -> VoiceEditorStartTracker.Decision,
    ): VoiceEditorStartTracker.Decision? {
        val current = editorIdentity(info) ?: return null
        val detachedPending =
            OfflineVoiceManager.isDetachedFinalizePending
        // Anchor proof is checked for ambiguous fieldId-0
        // editors and for every detached reopen, whatever the
        // field id: there it is the only proof allowed.
        val proof = if (current.fieldId == 0 ||
            (!restarting && detachedPending)
        ) {
            anchorProofFor(info)
        } else {
            VoiceAnchorProofCheck.Proof.NONE
        }
        return callback(current, detachedPending, proof)
    }

    // Last selection report from either cursor callback, so the
    // anchor and onUpdateSelection reports of one move are
    // processed once, not as an echo plus a false user move.
    private var lastSelectionReport: K3TextRange? = null
    private var lastSelectionReportAtMs = 0L

    private fun shouldProcessSelection(selection: K3TextRange): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (selection == lastSelectionReport &&
            now - lastSelectionReportAtMs <= 500L
        ) {
            return false
        }
        lastSelectionReport = selection
        lastSelectionReportAtMs = now
        return true
    }

    init {
        setTheme(R.style.FlorisImeTheme)
    }

    override fun onCreate() {
        super.onCreate()
        FlorisImeServiceReference = WeakReference(this)
        systemLocalesFlow.value = resources.configuration.locales

        WindowCompat.setDecorFitsSystemWindows(window.window!!, false)
        windowController.onConfigurationChanged(resources.configuration)
        windowController.activeWindowConfig.collectLatestIn(lifecycleScope) {
            // TODO update inputMethod state
        }

        combine(
            systemLocalesFlow,
            subtypeManager.activeSubtypeFlow,
            prefs.localization.displayKeyboardLabelsInSubtypeLanguage.asFlow(),
        ) { systemLocales, subtype, shouldUseSubtypeLanguage ->
            systemLocales to (if (shouldUseSubtypeLanguage) subtype.primaryLocale else null)
        }.collectIn(lifecycleScope) { (systemLocales, subtypeLocale) ->
            val config = Configuration().apply {
                setToDefaults()
                if (subtypeLocale != null) {
                    setLocale(subtypeLocale.base)
                } else {
                    setLocales(systemLocales)
                }
            }
            resourcesContext = createConfigurationContext(config)
        }

        prefs.physicalKeyboard.showOnScreenKeyboard.asFlow().collectIn(lifecycleScope) {
            updateInputViewShown()
        }

        @Suppress("DEPRECATION") // We do not retrieve the wallpaper but only listen to changes
        registerReceiver(wallpaperChangeReceiver, IntentFilter(Intent.ACTION_WALLPAPER_CHANGED))
    }

    override fun onCreateInputView(): View? {
        super.installViewTreeOwners()
        val content = window.window!!.findViewById<ViewGroup>(android.R.id.content)
        content.addView(ImeRootView(this))
        // Disable the default input view placement
        return null
    }

    override fun onCreateCandidatesView(): View? {
        // Disable the default candidates view
        return null
    }

    override fun onCreateExtractTextView(): View {
        super.installViewTreeOwners()
        // Consider adding a fallback to the default extract edit layout if user reports come
        // that this causes a crash, especially if the device manufacturer of the user device
        // is a known one to break AOSP standards...
        val defaultExtractView = super.onCreateExtractTextView()
        if (defaultExtractView == null || defaultExtractView !is ViewGroup) {
            return ExtractedInputRootView(this, null)
        }
        val extractEditText = defaultExtractView.findViewById<ExtractEditText>(android.R.id.inputExtractEditText)
        (extractEditText?.parent as? ViewGroup)?.removeView(extractEditText)
        defaultExtractView.let {
            it.removeAllViews()
            it.addView(ExtractedInputRootView(this, extractEditText))
        }
        return defaultExtractView
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        systemLocalesFlow.value = newConfig.locales
        windowController.onConfigurationChanged(newConfig)
    }

    override fun onDestroy() {
        // Never leave the microphone open past the service.
        io.github.sudiptokumar.functionkeyboard.ime.voice.OfflineVoiceManager.cancelSession()
        super.onDestroy()
        unregisterReceiver(wallpaperChangeReceiver)
        FlorisImeServiceReference = WeakReference(null)
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        // Field switch (even within one app, keyboard staying shown):
        // never keep the microphone open into the new field. A
        // restart of the same field (rotation) preserves dictation
        // and its composing partial instead of cancelling it. The
        // previous identity is not overwritten here (round 6 M2):
        // onStartInputView decides against the same previous field
        // and finalizes the session id there.
        val decision = editorStartDecision(info, restarting) {
                current, detachedPending, proof ->
            editorStartTracker.onStartInput(
                current, restarting, detachedPending, proof,
            )
        }
        endVoiceForEditorChange(
            decision?.preserveSession == true, restarting,
            finalCallback = false,
        )
        flogInfo { "info=${info?.debugSummarize()} restarting=$restarting" }
        super.onStartInput(info, restarting)
        if (info == null) return
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        val decision = editorStartDecision(info, restarting) {
                current, detachedPending, proof ->
            editorStartTracker.onStartInputView(
                current, restarting, detachedPending, proof,
            )
        }
        endVoiceForEditorChange(
            decision?.preserveSession == true, restarting,
            finalCallback = true,
        )
        flogInfo { "info=${info?.debugSummarize()} restarting=$restarting" }
        super.onStartInputView(info, restarting)
        if (info == null) return
        currentInputConnection?.requestCursorUpdates(ImeEditor.CURSOR_UPDATES)
        val ic = WeakReference(currentInputConnection)
        val editorInfo = FlorisEditorInfo.wrap(
            info,
            decision?.sessionId
                ?: editorStartTracker.currentSessionId,
        )
        imeController.updateStateBlocking {
            handleStartInputView(ic, editorInfo)
        }
    }

    override fun onEvaluateInputViewShown(): Boolean {
        val config = resources.configuration
        return super.onEvaluateInputViewShown()
            || config.keyboard == Configuration.KEYBOARD_NOKEYS
            || prefs.physicalKeyboard.showOnScreenKeyboard.get()
    }

    override fun onUpdateCursorAnchorInfo(cursorAnchorInfo: CursorAnchorInfo?) {
        if (cursorAnchorInfo == null) {
            return
        }
        val newSelection = K3TextRange(
            start = cursorAnchorInfo.selectionStart,
            end = cursorAnchorInfo.selectionEnd,
        )
        if (!shouldProcessSelection(newSelection)) return
        flogInfo { "new=$newSelection" }
        imeController.updateStateBlocking {
            handleUpdateSelection(newSelection)
        }
    }

    /**
     * Selection fallback (gate round 3): editors that never send
     * cursor-anchor updates still report selection here, and the
     * voice cursor guard must see user cursor moves from them
     * too. Duplicate reports of one move are suppressed above.
     */
    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd,
            candidatesStart, candidatesEnd,
        )
        if (newSelStart < 0 || newSelEnd < newSelStart) return
        val newSelection = K3TextRange(newSelStart, newSelEnd)
        if (!shouldProcessSelection(newSelection)) return
        imeController.updateStateBlocking {
            handleUpdateSelection(newSelection)
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        editorStartTracker.onFinish()
        // Never keep the microphone open after leaving a field.
        io.github.sudiptokumar.functionkeyboard.ime.voice.OfflineVoiceManager.cancelSession()
        flogInfo { "finishing=$finishingInput" }
        super.onFinishInputView(finishingInput)
        currentInputConnection?.requestCursorUpdates(0)
        imeController.updateStateBlocking {
            handleFinishInputView()
        }
    }

    override fun onFinishInput() {
        editorStartTracker.onFinish()
        io.github.sudiptokumar.functionkeyboard.ime.voice.OfflineVoiceManager.cancelSession()
        flogInfo { "(no args)" }
        super.onFinishInput()
        NlpInlineAutofill.clearInlineSuggestions()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        if (windowController.onWindowShown()) {
            flogInfo(LogTopic.IMS_EVENTS)
        } else {
            flogWarning(LogTopic.IMS_EVENTS) { "Ignoring (is already shown)" }
        }
    }

    override fun onWindowHidden() {
        editorStartTracker.onFinish()
        io.github.sudiptokumar.functionkeyboard.ime.voice.OfflineVoiceManager.cancelSession()
        super.onWindowHidden()
        if (windowController.onWindowHidden()) {
            flogInfo(LogTopic.IMS_EVENTS)
            imeController.updateStateBlocking {
                state = state.copy(
                    flags = state.flags
                        .withImeUiMode(ImeUiMode.TEXT)
                        .withActionsEditorVisible(false)
                        .withActionsOverflowVisible(false),
                )
            }
        } else {
            flogWarning(LogTopic.IMS_EVENTS) { "Ignoring (is already hidden)" }
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean {
        val config = resources.configuration
        if (config.orientation != Configuration.ORIENTATION_LANDSCAPE) {
            return false
        }
        return when (prefs.keyboard.landscapeInputUiMode.get()) {
            LandscapeInputUiMode.DYNAMICALLY_SHOW -> super.onEvaluateFullscreenMode()
            LandscapeInputUiMode.NEVER_SHOW -> false
            LandscapeInputUiMode.ALWAYS_SHOW -> true
        }
    }

    override fun onUpdateExtractingVisibility(info: EditorInfo?) {
        if (info != null) {
            // Extracting-view swap to a different field ends
            // dictation like any field switch; the same field
            // keeps its session and partial.
            val decision = editorStartDecision(
                info, restarting = true,
            ) { current, detachedPending, proof ->
                editorStartTracker.onExtractingVisibility(
                    current, detachedPending, proof,
                )
            }
            // Final callback for a deferred restart (round 8):
            // an unproven field finalizes its tail detached
            // instead of discarding the visible partial.
            endVoiceForEditorChange(
                decision?.preserveSession == true,
                restarting = true,
                finalCallback = true,
            )
            val ic = WeakReference(currentInputConnection)
            val editorInfo = FlorisEditorInfo.wrap(
                info,
                decision?.sessionId
                    ?: editorStartTracker.currentSessionId,
            )
            imeController.updateStateBlocking {
                handleStartInputView(ic, editorInfo)
            }
        }
        when (prefs.keyboard.landscapeInputUiMode.get()) {
            LandscapeInputUiMode.DYNAMICALLY_SHOW -> super.onUpdateExtractingVisibility(info)
            LandscapeInputUiMode.NEVER_SHOW -> isExtractViewShown = false
            LandscapeInputUiMode.ALWAYS_SHOW -> isExtractViewShown = true
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (!prefs.smartbar.enabled.get() || !prefs.suggestion.api30InlineSuggestionsEnabled.get()) {
            flogInfo(LogTopic.IMS_EVENTS) {
                "Ignoring inline suggestions request because Smartbar and/or inline suggestions are disabled."
            }
            return null
        }

        flogInfo(LogTopic.IMS_EVENTS) { "Creating inline suggestions request" }
        val stylesBundle = createInlineSuggestionUiStyleBundle(this)
        if (stylesBundle == null) {
            flogWarning(LogTopic.IMS_EVENTS) { "Failed to retrieve inline suggestions style bundle" }
            return null
        }
        val spec = InlinePresentationSpec.Builder(
            InlineSuggestionUiSmallestSize,
            InlineSuggestionUiBiggestSize,
        ).run {
            setStyle(stylesBundle)
            build()
        }

        return InlineSuggestionsRequest.Builder(listOf(spec)).run {
            setMaxSuggestionCount(InlineSuggestionsRequest.SUGGESTION_COUNT_UNLIMITED)
            build()
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val inlineSuggestions = response.inlineSuggestions
        flogInfo(LogTopic.IMS_EVENTS) {
            "Received inline suggestions response with ${inlineSuggestions.size} suggestion(s) provided."
        }
        return NlpInlineAutofill.showInlineSuggestions(this, inlineSuggestions)
    }

    override fun onComputeInsets(outInsets: Insets?) {
        if (outInsets == null) return
        val imeState = imeController.snapshotState()
        windowController.onComputeInsets(outInsets, imeState.isFullscreenInputRequired())
    }

    override fun getTextForImeAction(imeOptions: Int): String? {
        return try {
            when (imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_NONE -> null
                EditorInfo.IME_ACTION_GO -> resourcesContext.getString(AndroidInternalR.string.ime_action_go)
                EditorInfo.IME_ACTION_SEARCH -> resourcesContext.getString(AndroidInternalR.string.ime_action_search)
                EditorInfo.IME_ACTION_SEND -> resourcesContext.getString(AndroidInternalR.string.ime_action_send)
                EditorInfo.IME_ACTION_NEXT -> resourcesContext.getString(AndroidInternalR.string.ime_action_next)
                EditorInfo.IME_ACTION_DONE -> resourcesContext.getString(AndroidInternalR.string.ime_action_done)
                EditorInfo.IME_ACTION_PREVIOUS -> resourcesContext.getString(AndroidInternalR.string.ime_action_previous)
                else -> resourcesContext.getString(AndroidInternalR.string.ime_action_default)
            }
        } catch (_: Throwable) {
            super.getTextForImeAction(imeOptions)?.toString()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        flogDebug { "onKeyDown(keyCode=$keyCode, event=$event)" }
        return imeController.onHardwareKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        flogDebug { "onKeyUp(keyCode=$keyCode, event=$event)" }
        return imeController.onHardwareKeyUp(keyCode, event) || super.onKeyUp(keyCode, event)
    }
}

/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
import io.github.sudiptokumar.functionkeyboard.ime.text.key.KeyCode
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.sudiptokumar.functionkeyboard.ime.keyboard3

import android.icu.text.BreakIterator
import android.os.SystemClock
import android.text.TextUtils
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import android.widget.Toast
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.sudiptokumar.functionkeyboard.FlorisApplication
import io.github.sudiptokumar.functionkeyboard.FlorisImeService
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.ime.ImeUiMode
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.ClipboardManager
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ClipboardItem
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ItemType
import io.github.sudiptokumar.functionkeyboard.ime.core.LanguageCatalog
import io.github.sudiptokumar.functionkeyboard.ime.core.Subtype
import io.github.sudiptokumar.functionkeyboard.ime.core.SubtypeManager
import io.github.sudiptokumar.functionkeyboard.ime.editor.FlorisEditorInfo
import io.github.sudiptokumar.functionkeyboard.ime.editor.ImeOptions
import io.github.sudiptokumar.functionkeyboard.ime.editor.InputAttributes
import io.github.sudiptokumar.functionkeyboard.ime.editor.TerminalEditor
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.CustomMacro
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.FunctionKey
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.FunctionKeyEvents
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.MacroAction
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.MacroTemplate
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.ModifierKey
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.ModifierStates
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.StickyModifierTracker
import io.github.sudiptokumar.functionkeyboard.ime.io.StorageController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard.IncognitoMode
import io.github.sudiptokumar.functionkeyboard.ime.keyboard.IncognitoResolver
import io.github.sudiptokumar.functionkeyboard.ime.keyboard.toggle
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.extension.loadFoundationKeyboard
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.glide.GlideSuggestionCandidate
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.hint.FlickKeyHintPlacement
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.hint.LongPressKeyHintPlacement
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.touch.FnKeyArrangement
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.touch.InputShiftState
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.touch.ShiftKeyBehavior
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.touch.TouchModelCache
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.touch.TouchModelOptions
import io.github.sudiptokumar.functionkeyboard.ime.media.emoji.EmojiSuggestionType
import io.github.sudiptokumar.functionkeyboard.ime.nlp.BreakIterators
import io.github.sudiptokumar.functionkeyboard.ime.nlp.ClipboardSuggestionCandidate
import io.github.sudiptokumar.functionkeyboard.ime.nlp.SuggestionCandidate
import io.github.sudiptokumar.functionkeyboard.ime.nlp.latin.AutocorrectRules
import io.github.sudiptokumar.functionkeyboard.ime.text.key.KeyVariation
import io.github.sudiptokumar.functionkeyboard.ime.voice.OfflineVoiceManager
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceCatalog
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceMode
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceModelStore
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoicePasswordGate
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceSystemVoiceCommit
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceText
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceComposingPolicy
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceDetachedInsert
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceDetachedTail
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceHardwareKeyInterrupt
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceSelectionGuard
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceSessionGuardSlot
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceTypingInterrupt
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceAnchorProof
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceAnchorTracker
import io.github.sudiptokumar.functionkeyboard.lib.FlorisLocale
import io.github.sudiptokumar.functionkeyboard.lib.devtools.flogDebug
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import io.github.sudiptokumar.functionkeyboard.lib.kotlin.collectIn
import org.k3lp.lib.text.K3Descriptor
import org.k3lp.lib.text.K3String
import org.k3lp.lib.text.K3StringOrDescriptor
import org.k3lp.lib.text.asK3String
import org.k3lp.model.K3Model
import org.k3lp.model.layer.K3LayerId
import org.k3lp.runtime.K3Content
import org.k3lp.runtime.K3InputMethod
import org.k3lp.runtime.K3SurroundingText
import org.k3lp.runtime.K3TextRange
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Provides the [ImeController] instance this composition tree is associated with.
 */
val LocalImeController = staticCompositionLocalOf<ImeController> {
    error("No IME controller is associated with this composition tree.")
}

@OptIn(ExperimentalAtomicApi::class)
class ImeController(
    storageController: StorageController,
    val clipboardManager: ClipboardManager, // TODO ClipboardController
    initialState: ImeState = ImeState(),
    val touchModelCache: TouchModelCache = TouchModelCache(),
    private val subtypeManager: SubtypeManager? = null,
) : K3InputMethod<ImeState, ImeEditor, ImeController.UpdateImeStateScope>(
    initialState = initialState,
) {
    private val prefs by FlorisPreferenceStore
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val breakIterators = BreakIterators()
    private val expectedContentQueue = ExpectedContentQueue()
    private var emitInterceptor = AtomicReference<EmitInterceptor?>(null)

    // Resolved lazily through the application because NlpManager itself holds a
    // reference back to this controller.
    private val nlpManager get() = FlorisApplication.getHack().nlpManager.value

    /** Last autocorrect applied, so an immediate backspace can undo it. */
    private var lastAutocorrect: LastAutocorrect? = null

    /**
     * Selection range spanned by an in-flight autocorrect/suggestion commit.
     * The editor reports intermediate selections (finish-composing,
     * set-selection over the old word, commit) before the final one; if
     * handleUpdateSelection treats those as user cursor moves it re-queries
     * the editor mid-commit, resurrects the original word ("teh") in local
     * state, and the next typed letter merges into it, eating the space
     * (Karn bug 2026-12-16). Selections inside this range are echoes of our
     * own commit and are ignored; a selection outside it is a real move.
     */
    private var pendingCommitRange: IntRange? = null

    /**
     * Typing-while-listening guard for the active dictation
     * session, run inside the current update scope before any
     * manual key edits the field: commits the visible composing
     * partial as the finished tail and cancels dictation, so a
     * typed key can never corrupt the partial (or be corrupted
     * by the next partial replacing it). Null when not dictating.
     */
    private val voiceGuardSlot =
        VoiceSessionGuardSlot<UpdateImeStateScope.() -> Unit>()

    /**
     * Expected self-induced selection echoes of the active
     * dictation session. A selection update matching none of them
     * is the user's own cursor move: commit the visible partial
     * and cancel before the move, or the next partial duplicates
     * text at the new cursor. Null when not dictating.
     */
    private var voiceSelectionGuard: VoiceSelectionGuard? = null

    private data class LastAutocorrect(
        val originalWord: String,
        val correctedWord: String,
        val separator: Char,
        val cursorAfter: Int,
    )

    val activeTouchModelOptions = combine<Any, TouchModelOptions>(
        prefs.keyboard.numberRow.asFlow(),
        prefs.keyboard.fnKeyEnabled.asFlow(),
        prefs.keyboard.fnKeyArrangement.asFlow(),
        prefs.keyboard.longPressKeyHintEnabled.asFlow(),
        prefs.keyboard.longPressKeyHintPlacement.asFlow(),
        prefs.keyboard.multiTapHighlightEnabled.asFlow(),
        prefs.keyboard.flickKeyHintEnabled.asFlow(),
        prefs.keyboard.flickKeyHintPlacement.asFlow(),
        prefs.keyboard.longPressNumbers.asFlow(),
    ) { values ->
        TouchModelOptions(
            showNumberRow = values[0] as Boolean,
            fnKeyEnabled = values[1] as Boolean,
            fnKeyArrangement = values[2] as FnKeyArrangement,
            longPressKeyHintEnabled = values[3] as Boolean,
            longPressKeyHintPlacement = values[4] as LongPressKeyHintPlacement,
            multiTapHighlightEnabled = values[5] as Boolean,
            flickKeyHintEnabled = values[6] as Boolean,
            flickKeyHintPlacement = values[7] as FlickKeyHintPlacement,
            longPressNumbersEnabled = values[8] as Boolean,
        )
    }.stateIn(scope, SharingStarted.Eagerly, TouchModelOptions.Default)

    // TODO check if we can implement this differently
    val activeSmartbarVisibleDynamicActionsCount = MutableStateFlow(0)

    private val stickyModifiers = StickyModifierTracker()

    /**
     * The currently active sticky modifiers of the function row.
     * Observed by the function row UI to render modifier states; the
     * interception of normal keyboard keys happens in
     * [UpdateImeStateScope.emit].
     */
    val activeModifierStates = MutableStateFlow(ModifierStates.None)

    private fun syncModifierStates() {
        activeModifierStates.value = stickyModifiers.states
    }

    fun onModifierKeyTap(modifier: ModifierKey, doubleTapTimeoutMs: Long) {
        stickyModifiers.onTap(modifier, SystemClock.uptimeMillis(), doubleTapTimeoutMs)
        syncModifierStates()
    }

    fun onFunctionKeyTap(key: FunctionKey) {
        updateStateBlocking {
            dispatchFunctionKey(key)
        }
    }

    fun onCustomMacroTap(macro: CustomMacro) {
        updateStateBlocking {
            dispatchCustomMacro(macro)
        }
    }

    fun clearStickyModifiers() {
        stickyModifiers.clear()
        syncModifierStates()
    }

    init {
        combine(
            prefs.devtools.enabled.asFlow(),
            prefs.devtools.showDragAndDropHelpers.asFlow(),
        ) { devtoolsEnabled, showDragAndDropHelpers ->
            devtoolsEnabled && showDragAndDropHelpers
        }.collectIn(scope) { showDragAndDropHelpers ->
            updateState {
                state = state.copy(
                    flags = state.flags
                        .withDebugShowDragAndDropHelpers(showDragAndDropHelpers),
                )
            }
        }

        // Load the keyboard of the active language, and reload whenever the
        // active language (or its layout) changes, e.g. via the globe key.
        // Languages sharing one keyboard file (plain QWERTY locales) do not
        // reload; only the spacebar name follows the language. Without a
        // subtype manager (previews) the English/QWERTY default is loaded.
        scope.launch {
            var loadedKeyboardFile: String? = null
            val activeSubtypes = subtypeManager?.activeSubtypeFlow
            if (activeSubtypes == null) {
                loadFoundationKeyboard(
                    this@ImeController,
                    storageController.activeStorage.value,
                    LanguageCatalog.keyboardFileFor(Subtype.DEFAULT),
                )
            } else {
                activeSubtypes.collect { subtype ->
                    val keyboardFile = LanguageCatalog.keyboardFileFor(subtype)
                    if (keyboardFile != loadedKeyboardFile) {
                        loadedKeyboardFile = keyboardFile
                        loadFoundationKeyboard(
                            this@ImeController,
                            storageController.activeStorage.value,
                            keyboardFile,
                        )
                    }
                }
            }
        }
    }

    fun onHardwareKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event == null) {
            return false
        }
        // Physical keyboards bypass the on-screen key pipeline:
        // every editing key must run the typing-while-listening
        // guard before the editor sees it, not only Delete. Only
        // editing keys interrupt (gate round 3 low): volume, back,
        // media and pure modifiers edit nothing. Repeats count
        // too: a key already held when dictation starts must not
        // edit inside the composing partial.
        if (VoiceHardwareKeyInterrupt.shouldInterrupt(
                voiceActive = voiceGuardSlot.current != null,
                isEditingKey = isEditingHardwareKey(keyCode),
            )
        ) {
            updateStateBlocking { interruptVoiceForTyping() }
        }
        return when (keyCode) {
            // TODO KeyEvent.KEYCODE_SPACE (auto-commit candidate)
            KeyEvent.KEYCODE_DEL -> true
            KeyEvent.KEYCODE_FORWARD_DEL -> true
            // TODO KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT
            else -> false
        }
    }

    fun onHardwareKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (event == null) {
            return false
        }
        return when (keyCode) {
            KeyEvent.KEYCODE_DEL -> {
                updateStateBlocking {
                    emitBackspace()
                }
                true
            }
            KeyEvent.KEYCODE_FORWARD_DEL -> {
                updateStateBlocking {
                    emitForwardDelete()
                }
                true
            }
            // TODO KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT
            else -> false
        }
    }

    fun setEmitInterceptor(interceptor: EmitInterceptor?) {
        emitInterceptor.store(interceptor)
    }

    fun snapshotState(): ImeState = activeState.value

    // TODO evaluate if we can move to a clean coroutine-based approach in Function Keyboard
    //  for now this helper can be used to update the state from non-suspending contexts
    inline fun updateStateBlocking(crossinline function: UpdateImeStateScope.() -> Unit) {
        runBlocking {
            updateState(function)
        }
    }

    override fun updateStateScopeOf(state: ImeState): UpdateImeStateScope {
        return UpdateImeStateScope(state)
    }

    inner class UpdateImeStateScope(
        state: ImeState,
    ) : UpdateStateScope<ImeState, ImeEditor>(state) {
        fun handleStartInputView(
            ic: WeakReference<InputConnection>,
            info: FlorisEditorInfo,
        ) {
            // Sticky modifiers must never leak into another editor,
            // especially not into a password field.
            clearStickyModifiers()
            val newTouchLayerId: K3LayerId
            val keyVariation: KeyVariation
            when (info.inputAttributes.type) {
                InputAttributes.Type.NUMBER -> {
                    keyVariation = KeyVariation.NORMAL
                    newTouchLayerId = ImeLayerIds.Numpad
                }
                InputAttributes.Type.PHONE -> {
                    keyVariation = KeyVariation.NORMAL
                    newTouchLayerId = ImeLayerIds.Telpad
                }
                InputAttributes.Type.TEXT -> {
                    keyVariation = when (info.inputAttributes.variation) {
                        InputAttributes.Variation.EMAIL_ADDRESS,
                        InputAttributes.Variation.WEB_EMAIL_ADDRESS,
                            -> {
                            KeyVariation.EMAIL_ADDRESS
                        }
                        InputAttributes.Variation.PASSWORD,
                        InputAttributes.Variation.VISIBLE_PASSWORD,
                        InputAttributes.Variation.WEB_PASSWORD,
                            -> {
                            KeyVariation.PASSWORD
                        }
                        InputAttributes.Variation.URI -> {
                            KeyVariation.URI
                        }
                        else -> {
                            KeyVariation.NORMAL
                        }
                    }
                    newTouchLayerId = ImeLayerIds.Base
                }
                else -> {
                    keyVariation = KeyVariation.NORMAL
                    newTouchLayerId = ImeLayerIds.Base
                }
            }
            val initialSelection = info.initialSelection
            val initialSurrounding = K3SurroundingText(
                textBefore = info.getInitialTextBeforeCursor(20)?.toString() ?: "",
                textSelected = info.getInitialSelectedText()?.toString() ?: "",
                textAfter = info.getInitialTextAfterCursor(20)?.toString() ?: "",
            )

            val rememberCapsLockState = prefs.typing.rememberCapsLockState.get() &&
                state.flags.inputShiftState == InputShiftState.CAPS_LOCK

            state = state.copy(
                editor = ImeEditor(ic, info),
                touchLayerId = when {
                    rememberCapsLockState && newTouchLayerId.isTextLayer() -> ImeLayerIds.Caps
                    else -> newTouchLayerId
                },
                flags = state.flags
                    .withKeyVariation(keyVariation)
                    .withImeUiMode(
                        if (state.flags.imeUiMode != ImeUiMode.CLIPBOARD || prefs.clipboard.historyHideOnNextTextField.get()) {
                            ImeUiMode.TEXT
                        } else {
                            state.flags.imeUiMode
                        }
                    )
                    .withActionsOverflowVisible(false)
                    .withActionsEditorVisible(false)
                    .withInputShiftState(
                        when {
                            rememberCapsLockState -> InputShiftState.CAPS_LOCK
                            else -> InputShiftState.UNSHIFTED
                        }
                    )
                    .withComposingEnabled(
                        when (newTouchLayerId) {
                            ImeLayerIds.Numpad, ImeLayerIds.Telpad -> false
                            else -> keyVariation != KeyVariation.PASSWORD &&
                                !(prefs.typing.terminalAware.get() &&
                                    TerminalEditor.isTerminalEditor(info)) &&
                                // TODO review if this is the correct approach for composing region support detection
                                //  important: for codemirror6 in browsers, it is important that composing is disabled,
                                //  else all sorts of weird behavior starts to occur
                                info.isRichInputEditor &&
                                info.inputAttributes.flagTextAutoCorrect &&
                                !info.inputAttributes.variation.isWeb
                        }
                    )
                    .withIncognitoMode(
                        // Editor no-learning always wins, even
                        // over FORCE_OFF (v1.5.4 safety fix).
                        IncognitoResolver.isIncognito(
                            mode = prefs.suggestion.incognitoMode.get(),
                            editorNoPersonalizedLearning =
                                info.imeOptions
                                    .flagNoPersonalizedLearning,
                            dynamicForced = prefs.suggestion
                                .forceIncognitoModeFromDynamic.get(),
                        )
                    )
            )
            // Clipboard history capture must follow the effective
            // incognito state, including editor-requested no-learning.
            clipboardManager.isIncognitoMode = state.flags.isIncognitoMode
            lastAutocorrect = null
            resetContent(initialSelection, initialSurrounding)
            expectedContentQueue.clear()
            // Warm the offline dictionary so suggestions/autocorrect are ready
            // for the first word typed in this field.
            nlpManager.preload(subtypeManager?.activeSubtype ?: Subtype.DEFAULT)
        }

        /**
         * Surrounding text for a content resync. Same-process
         * editor (Settings preview): synchronous getters stall
         * our own main thread, so trust the local content model
         * the IME itself maintained for every keystroke.
         */
        private fun surroundingForResync(
            targetSelection: K3TextRange,
        ) = if (state.editor.isSameProcessEditor) {
            // Trust local surrounding only at the selection it
            // describes. A genuine cursor tap/selection drag in
            // the preview pairs stale text-before with the new
            // cursor, and autocorrect could then delete wrong
            // text; unknown context (Empty) is safe.
            if (targetSelection == state.content.selection) {
                val local = state.content.surroundingText
                if (targetSelection.isCollapsed()) {
                    local.copy(textSelected = "")
                } else {
                    local
                }
            } else {
                org.k3lp.runtime.K3SurroundingText.Empty
            }
        } else {
            state.editor.getSurroundingText(50, 10)
        }

        fun handleUpdateSelection(newSelection: K3TextRange) {
            // Cursor tap / selection move while listening: our own
            // composing/commit echoes are ignored; a real user move
            // commits the visible partial and cancels dictation
            // BEFORE the move is processed, so text can never
            // duplicate at the new cursor.
            val voiceGuard = voiceSelectionGuard
            if (voiceGuard != null && voiceGuardSlot.current != null) {
                when (
                    voiceGuard.decide(newSelection.min, newSelection.max)
                ) {
                    VoiceSelectionGuard.Decision.SELF_INDUCED -> {
                        // Our newest composing echo, or the model
                        // already agrees: nothing to resync. A stale
                        // or intermediate echo whose position is not
                        // the editor's actual selection is ignored;
                        // one that is actual resyncs the content
                        // model below instead of leaving it stale
                        // (gate round 3).
                        if (newSelection == state.content.selection ||
                            voiceGuard.isLatestExpected(
                                newSelection.min, newSelection.max,
                            )
                        ) {
                            return
                        }
                        val actual = state.editor.getExtractedSelection()
                        if (actual != null && actual != newSelection) {
                            return
                        }
                    }
                    VoiceSelectionGuard.Decision.USER_MOVE ->
                        interruptVoiceForTyping()
                }
            }
            val pending = pendingCommitRange
            if (pending != null) {
                if (newSelection.min in pending && newSelection.max in pending) {
                    return
                }
                pendingCommitRange = null
            }
            val content = expectedContentQueue.popUntilOrNull { it.selection == newSelection }
            if (content != null) {
                if (content.hasSufficientCtx()) {
                    flogDebug { "expected content match -> deduplicate" }
                    return
                } else {
                    flogDebug { "expected content match but insufficient ctx -> re-query content" }
                }
            } else {
                flogDebug { "no expected content matched -> re-query content" }
            }
            expectedContentQueue.clear()
            resetContent(newSelection, surroundingForResync(newSelection))
            expectedContentQueue.push(state.content)
        }

        private fun K3Content.hasSufficientCtx(): Boolean {
            return offset == 0 || surroundingText.textBefore.length > 8
        }

        /**
         * Runs the typing-while-listening guard once, unless the
         * key is the mic (stop) or hide, which keep their meaning.
         */
        fun interruptVoiceForTyping(isMicOrHide: Boolean = false) {
            val handler = voiceGuardSlot.current ?: return
            val action = VoiceTypingInterrupt.decide(
                voiceActive = true, isMicOrHide = isMicOrHide,
            )
            if (action ==
                VoiceTypingInterrupt.Action.COMMIT_PARTIAL_AND_CANCEL
            ) {
                voiceGuardSlot.clearIfSame(handler)
                voiceSelectionGuard = null
                handler()
            }
        }

        override fun emit(value: K3StringOrDescriptor) {
            interruptVoiceForTyping(
                isMicOrHide = value is K3Descriptor &&
                    (value == ImeActions.ExternalVoiceInput ||
                        value == ImeActions.HideImeWindow),
            )
            val interceptor = emitInterceptor.load()
            if (interceptor != null) {
                interceptor.onEmit(value)
                return
            }
            if (tryHandleStickyModifiers(value)) {
                return
            }
            super.emit(value)
        }

        /**
         * Sends a function row key as a real key event with the meta state
         * of the currently active sticky modifiers, consuming one-shot
         * modifiers afterwards. Modifier keys themselves only change the
         * sticky state (see [onModifierKeyTap]) and are ignored here.
         */
        fun dispatchFunctionKey(key: FunctionKey) {
            interruptVoiceForTyping()
            val insertText = key.insertText
            if (insertText != null) {
                // Macro preset key: insert its text verbatim. Sticky
                // modifiers do not apply to inserted text.
                stickyModifiers.consumeOneShots()
                syncModifierStates()
                state.editor.finishComposingText()
                emitText(insertText.asK3String())
                return
            }
            val spec = FunctionKeyEvents.specFor(key, stickyModifiers.states) ?: return
            stickyModifiers.consumeOneShots()
            syncModifierStates()
            state.editor.finishComposingText()
            state.editor.sendDownUpKeyEvent(spec.keyCode, spec.metaState)
            expectedContentQueue.clear()
        }

        /**
         * Dispatches a custom macro: insert-text macros insert verbatim
         * (same path as macro preset keys), step macros send each step as
         * a key event with the step's own meta flags, in sequence. The
         * step modifiers are authoritative, so armed sticky one-shots are
         * consumed without being applied on top, exactly as for preset
         * insert-text keys. Ctrl+X/C/V/A steps use the editor context
         * menu actions in normal editors and are swallowed in password
         * fields, mirroring [tryHandleStickyModifierChar].
         */
        fun dispatchCustomMacro(macro: CustomMacro) {
            interruptVoiceForTyping()
            val plan = macro.dispatchPlan()
            if (plan.isEmpty()) return
            stickyModifiers.consumeOneShots()
            syncModifierStates()
            // Capture the selection before finishing composing: a
            // {selection} template wraps it, and the expanded text then
            // replaces it.
            val selectionText = state.content.surroundingText.textSelected
            state.editor.finishComposingText()
            for (action in plan) {
                when (action) {
                    is MacroAction.InsertText -> emitMacroText(action.text, selectionText)
                    is MacroAction.KeyEvent -> {
                        val clipboardShortcut = action.clipboardShortcut
                        when {
                            clipboardShortcut == null -> state.editor.sendDownUpKeyEvent(
                                action.spec.keyCode,
                                action.spec.metaState,
                            )
                            // No clipboard side effects in password fields.
                            state.editor.info.isPasswordEditor -> Unit
                            state.editor.info.isRawInputEditor -> state.editor.sendDownUpKeyEvent(
                                action.spec.keyCode,
                                action.spec.metaState,
                            )
                            else -> state.editor.performContextMenuAction(
                                clipboardShortcut.contextMenuActionId,
                            )
                        }
                    }
                }
            }
            expectedContentQueue.clear()
            reevaluateInputShiftState()
        }

        /**
         * Inserts an insert-text macro, expanding its template
         * placeholders ({clipboard}, {selection}, {date}, {time},
         * {uuid}) with live values and landing the cursor on the {|}
         * marker when present. Clipboard text is never expanded into a
         * password field, mirroring the Ctrl+V macro-step rule.
         */
        private fun emitMacroText(template: String, selectionText: String) {
            val now = Date()
            val expanded = MacroTemplate.expand(
                template,
                MacroTemplate.Context(
                    clipboard = if (state.editor.info.isPasswordEditor) {
                        ""
                    } else {
                        clipboardManager.primaryClip?.text.orEmpty()
                    },
                    selection = selectionText,
                    date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now),
                    time = SimpleDateFormat("HH:mm", Locale.US).format(now),
                    uuid = UUID.randomUUID().toString(),
                ),
            )
            if (expanded.text.isEmpty()) return
            emitText(expanded.text.asK3String())
            val cursorOffset = expanded.cursorOffset ?: return
            val trailing = expanded.text.length - cursorOffset
            if (trailing <= 0) return
            // Move the cursor back over the text after the marker, in
            // the editor and in the local content model alike.
            val content = state.content
            val newCursor = content.selection.min - trailing
            if (newCursor < 0) return
            val trailingText = expanded.text.substring(cursorOffset)
            state = state.copy(
                content = content.copy(
                    surroundingText = content.surroundingText.copy(
                        textBefore = content.surroundingText.textBefore
                            .removeSuffix(trailingText),
                        textAfter = trailingText + content.surroundingText.textAfter,
                    ),
                    selection = K3TextRange(newCursor, newCursor),
                    composition = null,
                ),
            )
            state.editor.setSelection(newCursor)
        }

        /**
         * Intercepts normal keyboard keys while sticky modifiers of the
         * function row are active, so combinations such as Ctrl+C work
         * with the letter keys. Returns true if the key was handled and
         * must not be emitted through the normal pipeline.
         *
         * Shift alone never turns letters into key events: it uppercases
         * the next letter through the normal text pipeline instead, which
         * keeps composing and autocorrect intact. Ctrl/Alt/Meta turn the
         * key into a real key event with the corresponding meta flags,
         * except Ctrl+X/C/V/A which use the editor context menu actions
         * in normal editors. In password fields those clipboard shortcuts
         * are swallowed without any side effect.
         */
        private fun tryHandleStickyModifiers(value: K3StringOrDescriptor): Boolean {
            if (!stickyModifiers.states.isAnyActive) {
                return false
            }
            if (!prefs.functionRow.enabled.get()) {
                clearStickyModifiers()
                return false
            }
            val modifiers = stickyModifiers.states
            return when (value) {
                is K3String -> {
                    val text = value.toText()
                    if (text.length != 1) {
                        false
                    } else {
                        tryHandleStickyModifierChar(text[0], modifiers)
                    }
                }
                is K3Descriptor -> {
                    val keyCode = when (value) {
                        ImeActions.ArrowDown -> KeyEvent.KEYCODE_DPAD_DOWN
                        ImeActions.ArrowLeft -> KeyEvent.KEYCODE_DPAD_LEFT
                        ImeActions.ArrowRight -> KeyEvent.KEYCODE_DPAD_RIGHT
                        ImeActions.ArrowUp -> KeyEvent.KEYCODE_DPAD_UP
                        ImeActions.Backspace -> KeyEvent.KEYCODE_DEL
                        ImeActions.Delete -> KeyEvent.KEYCODE_FORWARD_DEL
                        ImeActions.Enter -> KeyEvent.KEYCODE_ENTER
                        else -> null
                    }
                    val isArrow = value == ImeActions.ArrowDown || value == ImeActions.ArrowLeft ||
                        value == ImeActions.ArrowRight || value == ImeActions.ArrowUp
                    when {
                        keyCode == null -> false
                        // Shift+arrow selects text; Shift alone must not
                        // change backspace/delete/enter behavior.
                        !modifiers.hasNonShiftActive && !isArrow -> false
                        else -> {
                            stickyModifiers.consumeOneShots()
                            syncModifierStates()
                            state.editor.finishComposingText()
                            state.editor.sendDownUpKeyEvent(keyCode, modifiers.metaState())
                            expectedContentQueue.clear()
                            true
                        }
                    }
                }
            }
        }

        private fun tryHandleStickyModifierChar(char: Char, modifiers: ModifierStates): Boolean {
            if (!modifiers.hasNonShiftActive) {
                // Shift only: uppercase the next letter through the normal
                // text pipeline, everything else behaves as usual.
                if (!char.isLetter()) {
                    return false
                }
                stickyModifiers.consumeOneShots()
                syncModifierStates()
                emitText(char.uppercaseChar().toString().asK3String())
                return true
            }
            val clipboardShortcut = FunctionKeyEvents.clipboardShortcutFor(char, modifiers)
            if (clipboardShortcut != null) {
                stickyModifiers.consumeOneShots()
                syncModifierStates()
                when {
                    // No clipboard side effects in password fields: the
                    // shortcut is swallowed instead of copying, cutting,
                    // pasting or selecting, and no letter is inserted.
                    state.editor.info.isPasswordEditor -> Unit
                    state.editor.info.isRawInputEditor -> {
                        val spec = FunctionKeyEvents.specForChar(char, modifiers)
                        if (spec != null) {
                            state.editor.sendDownUpKeyEvent(spec.keyCode, spec.metaState)
                        }
                    }
                    else -> {
                        state.editor.finishComposingText()
                        state.editor.performContextMenuAction(clipboardShortcut.contextMenuActionId)
                    }
                }
                expectedContentQueue.clear()
                reevaluateInputShiftState()
                return true
            }
            val spec = FunctionKeyEvents.specForChar(char, modifiers) ?: return false
            stickyModifiers.consumeOneShots()
            syncModifierStates()
            state.editor.finishComposingText()
            state.editor.sendDownUpKeyEvent(spec.keyCode, spec.metaState)
            expectedContentQueue.clear()
            reevaluateInputShiftState()
            return true
        }

        override fun emitText(value: K3String) {
            interruptVoiceForTyping()
            val separator = SEPARATORS_BY_K3_STRING[value]
            if (separator != null && tryAutocorrect(separator)) {
                requestSuggestions()
                return
            }
            lastAutocorrect = null
            super.emitText(value)
            expectedContentQueue.push(state.content)
            reevaluateInputShiftState()
            requestSuggestions()
        }

        /**
         * Suggestions and autocorrect only run in plain text fields: never in
         * password, email, URL, person-name or filter fields, and never when
         * the editor asked for no suggestions or provides its own completions.
         */
        /**
         * Terminal-aware mode in a terminal/SSH/code editor: input is
         * raw — no autocorrect, suggestions or learning (see
         * [TerminalEditor]). Glide typing checks the same rule.
         */
        private fun isTerminalEditor(): Boolean =
            prefs.typing.terminalAware.get() &&
                TerminalEditor.isTerminalEditor(state.editor.info)

        private fun isEligibleForSuggestions(): Boolean {
            val info = state.editor.info
            if (isTerminalEditor()) return false
            if (info.isRawInputEditor) return false
            val attributes = info.inputAttributes
            if (attributes.type != InputAttributes.Type.TEXT) return false
            if (attributes.flagTextNoSuggestions || attributes.flagTextAutoComplete) return false
            return when (attributes.variation) {
                InputAttributes.Variation.PASSWORD,
                InputAttributes.Variation.VISIBLE_PASSWORD,
                InputAttributes.Variation.WEB_PASSWORD,
                InputAttributes.Variation.EMAIL_ADDRESS,
                InputAttributes.Variation.WEB_EMAIL_ADDRESS,
                InputAttributes.Variation.URI,
                InputAttributes.Variation.PERSON_NAME,
                InputAttributes.Variation.FILTER,
                InputAttributes.Variation.PHONETIC,
                    -> false
                else -> true
            }
        }

        private fun requestSuggestions() {
            if (!state.content.selection.isCollapsed() || !isEligibleForSuggestions()) {
                nlpManager.clearSuggestions()
                return
            }
            if (prefs.suggestion.enabled.get() || prefs.emoji.suggestionEnabled.get()) {
                nlpManager.suggest(subtypeManager?.activeSubtype ?: Subtype.DEFAULT, state.content)
            }
        }

        /**
         * If the separator finishes a word that should be auto-corrected,
         * commits the corrected word plus the separator instead of the raw
         * separator. Returns true when autocorrect handled the emission.
         */
        private fun tryAutocorrect(separator: Char): Boolean {
            if (!state.content.selection.isCollapsed() || !isEligibleForSuggestions()) return false
            val typedWord = AutocorrectRules.wordBeforeCursor(state.content.surroundingText.textBefore)
                ?: return false
            val correctedWord = nlpManager.autocorrect(typedWord) ?: return false
            if (!replaceWordBeforeCursor(typedWord.length, AutocorrectRules.commitText(correctedWord, separator))) return false
            lastAutocorrect = LastAutocorrect(
                originalWord = typedWord,
                correctedWord = correctedWord,
                separator = separator,
                cursorAfter = state.content.selection.min,
            )
            reevaluateInputShiftState()
            return true
        }

        /**
         * Replaces the [wordLength] characters before the cursor with
         * [replacement] (insertion when [wordLength] is 0), keeping the local
         * content state in sync with the editor.
         */
        private fun replaceWordBeforeCursor(wordLength: Int, replacement: String): Boolean {
            val content = state.content
            val textBefore = content.surroundingText.textBefore
            if (wordLength > textBefore.length) return false
            val cursor = content.selection.min
            val newCursor = cursor - wordLength + replacement.length
            state = state.copy(
                content = content.copy(
                    surroundingText = content.surroundingText.copy(
                        textBefore = textBefore.dropLast(wordLength) + replacement,
                    ),
                    selection = K3TextRange(newCursor, newCursor),
                    composition = null,
                ),
            )
            pendingCommitRange = (cursor - wordLength)..newCursor
            if (wordLength == 0) {
                state.editor.replaceSelection(replacement, null)
            } else {
                // Classic commit sequence, not replaceText: preserves the
                // trailing separator and cannot resurrect the composing
                // word (Karn space-eaten bug, 2026-12-16).
                state.editor.replaceRangeCommit(
                    range = (cursor - wordLength)..(cursor - 1),
                    text = replacement,
                )
            }
            expectedContentQueue.push(state.content)
            // Resync the K3 content model with the editor after our direct
            // commit. Without this K3 still believes the composing word is
            // the original typo, and the next typed letter replaces the
            // composition region in the editor, resurrecting the typo and
            // eating the trailing space (Karn bug 2026-12-16, emulator
            // proof: "teh " -> "the " -> next word merged as "tehsuport").
            resetContent(
                K3TextRange(newCursor, newCursor),
                surroundingForResync(K3TextRange(newCursor, newCursor)),
            )
            return true
        }

        /**
         * Offline voice mic tap: start continuous dictation, or stop
         * it if already listening. Gboard-like (v1.5.1): partial text
         * composes live in the field, each segment auto-commits on a
         * silence endpoint while listening continues for the next
         * sentence, stop commits the pending tail, and cancel
         * (keyboard hidden, field switched) discards only the
         * composing partial. Password fields are refused and every
         * failure is shown plainly, never silent.
         */
        fun toggleOfflineVoice() {
            when (OfflineVoiceManager.state.value) {
                is OfflineVoiceManager.State.Listening,
                is OfflineVoiceManager.State.Loading -> {
                    OfflineVoiceManager.stop()
                    return
                }
                is OfflineVoiceManager.State.Error -> OfflineVoiceManager.clearError()
                OfflineVoiceManager.State.Idle -> Unit
            }
            if (state.editor.info.isPasswordEditor) {
                OfflineVoiceManager.showError(VoicePasswordGate.REFUSAL_TEXT)
                return
            }
            val context = FlorisApplication.getHack()
            if (!OfflineVoiceManager.hasMicPermission(context)) {
                OfflineVoiceManager.showError(
                    "Microphone permission is off. Turn on Offline voice " +
                        "in Settings > Voice input",
                )
                FlorisImeService.launchSettings()
                return
            }
            // Map a pre-1.5.0 selected language to its TinyASR pack.
            // The selected pack (or the featured bundle) is the only
            // voice used: if it is not downloaded, prompt for it
            // instead of silently dictating with some other language.
            val selectedId = VoiceCatalog.migrateSelectedId(prefs.voice.language.get())
                ?: prefs.voice.language.get()
            val isBundle = selectedId == VoiceCatalog.FEATURED_BUNDLE_ID
            val selectedOption = VoiceCatalog
                .individualOptionForSelection(selectedId)
            val selected = VoiceCatalog.modelForSelection(selectedId)
            val installed = if (isBundle) {
                VoiceCatalog.featuredBundleModels().all {
                    VoiceModelStore.isInstalled(context, it)
                }
            } else {
                selected != null && VoiceModelStore.isInstalled(context, selected)
            }
            if (!installed) {
                OfflineVoiceManager.showError(
                    when {
                        isBundle ->
                            "English + Bangla + Hindi voice is not " +
                                "downloaded yet. Download it in " +
                                "Settings > Voice input"
                        selected != null ->
                            "${selectedOption?.englishName ?: selected.englishName} " +
                                "voice is not downloaded yet. " +
                                "Download it in Settings > Voice input"
                        else ->
                            "Download a voice language in Settings > Voice input"
                    },
                )
                FlorisImeService.launchSettings()
                return
            }
            val editorToken = state.editor.info.voiceEditorToken
            // Session identity for identity-guarded error/cancel:
            // assigned when start returns; synchronous start errors
            // are this session by definition.
            var sessionId = -1
            // Composing-segment bookkeeping: where this segment
            // started and what sits before it, for spacing and for
            // resyncing the content model after each auto-commit.
            // Captured in onStarted, when the microphone actually
            // opens after any detached tail delivery (gate round
            // 3), never at tap time: a queued session must not
            // capture a stale cursor or install its guards over
            // the detached delivery.
            var segmentCursor = state.content.selection.min
            var segmentCharBefore: Char? = null
            var composingShown = false
            var lastPartial = ""
            // Visible partial already committed by finalize/error,
            // so the detached decoded final can only revise it.
            var committedVisible: String? = null
            var committedVisiblePrepared: String? = null
            var committedVisibleEnd = -1
            var lastCommittedPrepared: String? = null
            // Detached-tail anchor: text ending at the original
            // commit position, tracked from segment start and
            // extended by every commit (gate round 4 M2), never
            // re-read at finalize time from a moved cursor.
            val anchorTracker = VoiceAnchorTracker()
            var detachedFinalized = false
            var detachedInsertEnd = -1
            var detachedCharBefore: Char? = null
            var detachedAnchor = ""
            var detachedFieldWasEmpty = false

            // Register anchor proof for editor-session
            // preservation (H3): a reopened ambiguous field must
            // prove it is this field before the tail may land.
            fun registerAnchorProof(
                anchor: String,
                originalEnd: Int,
                fieldWasEmpty: Boolean,
                committedAnchor: String = anchor,
                committedEnd: Int = originalEnd,
            ) {
                if (sessionId > 0) {
                    OfflineVoiceManager.setEditorAnchorProof(
                        sessionId,
                        VoiceAnchorProof(
                            anchor, originalEnd, fieldWasEmpty,
                            committedAnchor, committedEnd,
                        ),
                    )
                }
            }
            // Web/terminal/non-rich editors: no composing text in
            // the field, partials in the bar only, finished
            // segments committed with commitText.
            var composingMode = VoiceComposingPolicy.Mode.COMMIT_ONLY
            val selectionGuard = VoiceSelectionGuard()

            // Identity-guarded guard cleanup: a stale session
            // finishing late must never clear the typing guard of
            // the session that replaced it.
            lateinit var guardHandler: UpdateImeStateScope.() -> Unit
            fun clearGuardIdentity() {
                if (voiceGuardSlot.clearIfSame(guardHandler) &&
                    voiceSelectionGuard === selectionGuard
                ) {
                    voiceSelectionGuard = null
                }
            }

            fun discardComposing() {
                clearGuardIdentity()
                if (!composingShown || committedVisible != null) return
                composingShown = false
                lastPartial = ""
                updateStateBlocking {
                    selectionGuard.expectCursor(segmentCursor)
                    state.editor.discardVoiceComposingText()
                }
            }

            // Commit core, run inside a caller-provided update
            // scope so the typing guard can use the scope it is
            // already in instead of nesting updateStateBlocking.
            // Returns true when the segment landed in the field.
            fun UpdateImeStateScope.commitSegmentCore(text: String): Boolean {
                if (text.isBlank()) {
                    if (composingShown && committedVisible == null) {
                        composingShown = false
                        lastPartial = ""
                        selectionGuard.expectCursor(segmentCursor)
                        state.editor.discardVoiceComposingText()
                    }
                    return false
                }
                // Commit only into the exact field dictation
                // started in, never a switched-to/password field.
                if (!editorToken.canCommitInto(state.editor.info.voiceEditorToken)) {
                    return false
                }
                val prepared = VoiceText.prepare(
                    listOf(text), segmentCharBefore,
                ) ?: return false
                // commitText replaces the composing partial, so
                // the segment lands exactly once. A refused commit
                // is a desync: say so plainly and stop this
                // session (identity-guarded, so a detached failure
                // never cancels the session that replaced it).
                selectionGuard.expectCursor(segmentCursor + prepared.length)
                if (!state.editor.commitVoiceText(prepared)) {
                    composingShown = false
                    lastPartial = ""
                    clearGuardIdentity()
                    // notifyEnd=false: already inside the update
                    // scope; the synchronous discard callback
                    // would nest updateStateBlocking and deadlock
                    // the main thread (gate round 10 ANR).
                    OfflineVoiceManager.failCurrentSession(
                        sessionId,
                        "Voice text could not be inserted in this field",
                        notifyEnd = false,
                    )
                    resetContent(
                        state.content.selection,
                        surroundingForResync(state.content.selection),
                    )
                    return false
                }
                composingShown = false
                lastPartial = ""
                committedVisible = null
                lastCommittedPrepared = prepared
                segmentCursor += prepared.length
                segmentCharBefore = prepared.lastOrNull()
                anchorTracker.onCommitted(prepared)
                registerAnchorProof(
                    anchorTracker.anchor, segmentCursor,
                    fieldWasEmpty = false,
                )
                resetContent(
                    K3TextRange(segmentCursor, segmentCursor),
                    surroundingForResync(
                        K3TextRange(segmentCursor, segmentCursor),
                    ),
                )
                return true
            }

            fun commitSegment(text: String): Boolean {
                var landed = false
                updateStateBlocking {
                    landed = commitSegmentCore(text)
                }
                return landed
            }

            // Commit the visible partial exactly once (finalize on
            // stop-then-hide, or mid-session error). In commit-only
            // mode the partial was never in the field, so this is
            // its first and only insertion.
            fun commitVisibleOnce() {
                if (lastPartial.isBlank() || committedVisible != null) {
                    return
                }
                val visible = lastPartial
                var landed = false
                updateStateBlocking {
                    landed = commitSegmentCore(visible)
                }
                if (landed) {
                    // commitSegmentCore cleared lastPartial; keep
                    // the visible text for detached-revision checks.
                    committedVisible = visible
                    committedVisiblePrepared = lastCommittedPrepared
                    committedVisibleEnd = segmentCursor
                    lastPartial = visible
                }
            }

            /**
             * Detached revision insert (gate round 3 H-C): the
             * suffix/revision lands at the original commit
             * position, verified by its anchor text, even when the
             * user typed or moved the cursor meanwhile; the user's
             * selection is restored (shifted past the insert when
             * it was after it) and the content model is resynced
             * from the editor at that selection, never from stale
             * bookkeeping. No anchor match: resync only, insert
             * nothing into a guessed place or a wrong field.
             */
            fun commitDetachedRevision(
                revision: VoiceDetachedTail.Revision,
            ) {
                updateStateBlocking {
                    if (!editorToken.canCommitInto(
                            state.editor.info.voiceEditorToken,
                        )
                    ) {
                        // Tail drops rather than landing in a
                        // possibly wrong field (round 5 H3,
                        // round 6 H1 empty composer in another
                        // conversation): plain notice in the bar,
                        // or a toast when a live session owns it,
                        // never a silent drop.
                        val notice = "Voice text was not inserted " +
                            "because the field changed"
                        if (!OfflineVoiceManager.showError(notice)) {
                            Toast.makeText(
                                context, notice, Toast.LENGTH_SHORT,
                            ).show()
                        }
                        return@updateStateBlocking
                    }
                    val originalEnd = when {
                        committedVisibleEnd >= 0 -> committedVisibleEnd
                        detachedInsertEnd >= 0 -> detachedInsertEnd
                        else -> segmentCursor
                    }
                    // Locate the anchor in the full extracted
                    // text (gate round 4 M2), not only around the
                    // user's cursor: typing before the original
                    // position shifts it, typing after it does
                    // not, and the cursor may be far away. Null
                    // extracted/surrounding text is unknown, never
                    // an empty field: no insert then.
                    val extracted = state.editor.getExtractedText()
                    val surrounding = if (extracted == null) {
                        state.editor.getSurroundingTextOrNull(
                            10_000, 10_000,
                        )
                    } else {
                        null
                    }
                    val userSelection = extracted?.absoluteSelection
                        ?: state.editor.getExtractedSelection()
                        ?: state.content.selection
                    val textAround: String?
                    val aroundStart: Int
                    val fieldIsEmpty: Boolean
                    if (extracted != null) {
                        textAround = extracted.text
                        aroundStart = extracted.startOffset
                        fieldIsEmpty = extracted.text.isEmpty()
                    } else if (surrounding != null) {
                        textAround = surrounding.textBefore +
                            surrounding.textSelected +
                            surrounding.textAfter
                        aroundStart = userSelection.min -
                            surrounding.textBefore.length
                        fieldIsEmpty = textAround.isEmpty()
                    } else {
                        textAround = null
                        aroundStart = 0
                        fieldIsEmpty = false
                    }
                    val anchorEnd = textAround?.let {
                        VoiceDetachedInsert.locateAnchorEnd(
                            it, aroundStart, detachedAnchor,
                            originalEnd,
                            fieldIsEmpty = fieldIsEmpty &&
                                detachedFieldWasEmpty,
                        )
                    }
                    if (anchorEnd == null) {
                        // Original context is gone (edited/deleted):
                        // resync the model from the editor at the
                        // user's selection and insert nothing.
                        resetContent(
                            userSelection,
                            surroundingForResync(userSelection),
                        )
                        val notice =
                            "Voice text could not be inserted in this field"
                        if (!OfflineVoiceManager.showError(notice)) {
                            Toast.makeText(
                                context, notice, Toast.LENGTH_SHORT,
                            ).show()
                        }
                        return@updateStateBlocking
                    }
                    val insertText = if (committedVisible == null &&
                        revision.replaceVisibleChars == 0
                    ) {
                        VoiceText.prepare(
                            listOf(revision.insertText),
                            detachedCharBefore,
                        ) ?: return@updateStateBlocking
                    } else {
                        revision.insertText
                    }
                    val replaceStart = anchorEnd -
                        revision.replaceVisibleChars
                    if (replaceStart < 0) {
                        resetContent(
                            userSelection,
                            surroundingForResync(userSelection),
                        )
                        return@updateStateBlocking
                    }
                    if (revision.replaceVisibleChars > 0) {
                        state.editor.setSelectionRangeRaw(
                            replaceStart, anchorEnd,
                        )
                    } else {
                        state.editor.setSelection(anchorEnd)
                    }
                    if (!state.editor.commitVoiceText(insertText)) {
                        state.editor.setSelectionRangeRaw(
                            userSelection.min, userSelection.max,
                        )
                        resetContent(
                            userSelection,
                            surroundingForResync(userSelection),
                        )
                        OfflineVoiceManager.failCurrentSession(
                            sessionId,
                            "Voice text could not be inserted in this field",
                            notifyEnd = false,
                        )
                        // Detached failure notice (round 7 low):
                        // a superseded session owns no bar, so
                        // say it plainly instead of silently.
                        if (!OfflineVoiceManager.isCurrentSession(
                                sessionId,
                            )
                        ) {
                            val notice = "Voice text could not " +
                                "be inserted in this field"
                            if (!OfflineVoiceManager.showError(
                                    notice,
                                )
                            ) {
                                Toast.makeText(
                                    context, notice,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                        return@updateStateBlocking
                    }
                    val delta = insertText.length -
                        revision.replaceVisibleChars
                    val restoreMin = VoiceDetachedInsert.restoredCursor(
                        userCursor = userSelection.min,
                        insertEnd = anchorEnd,
                        delta = delta,
                        cursorWasAtInsertEnd =
                            userSelection.isCollapsed(),
                    )
                    val restoreMax = if (userSelection.isCollapsed()) {
                        restoreMin
                    } else {
                        VoiceDetachedInsert.restoredCursor(
                            userCursor = userSelection.max,
                            insertEnd = anchorEnd,
                            delta = delta,
                            cursorWasAtInsertEnd = false,
                        )
                    }
                    val restoreSelection =
                        K3TextRange(restoreMin, restoreMax)
                    state.editor.setSelectionRangeRaw(
                        restoreSelection.min, restoreSelection.max,
                    )
                    resetContent(
                        restoreSelection,
                        surroundingForResync(restoreSelection),
                    )
                    segmentCursor = anchorEnd + delta
                    segmentCharBefore = insertText.lastOrNull()
                        ?: detachedCharBefore
                    committedVisible = null
                    committedVisiblePrepared = null
                    committedVisibleEnd = -1
                }
            }

            fun commitFinal(text: String) {
                clearGuardIdentity()
                if (!detachedFinalized && committedVisible == null) {
                    // Normal stop/cap tail: commit it as the final
                    // segment, replacing any composing partial.
                    if (text.isNotBlank() && !commitSegment(text) &&
                        !editorToken.canCommitInto(
                            state.editor.info.voiceEditorToken,
                        )
                    ) {
                        // Field changed under the tail: drop it
                        // with a plain notice, never wrong-field.
                        val notice = "Voice text was not inserted " +
                            "because the field changed"
                        if (!OfflineVoiceManager.showError(notice)) {
                            Toast.makeText(
                                context, notice, Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                    return
                }
                // Detached tail: word-level revision of the visible
                // partial committed at finalize time, inserted at
                // the original position in the same editor only.
                // The visible text is already in the field, so a
                // following error must never commit it again.
                lastPartial = ""
                val revision = VoiceDetachedTail.revision(
                    text, committedVisible,
                ) ?: return
                commitDetachedRevision(revision)
            }

            // Detached-tail bookkeeping shared by every finalize
            // path (hide/switch/supersede and typing, round 11):
            // where the decoded tail must land, captured before
            // the cursor can move on.
            fun recordDetachedTail() {
                detachedFinalized = true
                detachedInsertEnd = segmentCursor
                detachedCharBefore = segmentCharBefore
                // Anchor tracked from segment start (M2): the
                // cursor may already have moved after stop, and
                // text before that new cursor is a different
                // place. Unknown context at start left the anchor
                // to be built from committed segments only.
                detachedAnchor = anchorTracker.anchor
                detachedFieldWasEmpty = anchorTracker.fieldWasEmpty
                registerAnchorProof(
                    detachedAnchor, detachedInsertEnd,
                    detachedFieldWasEmpty,
                )
            }

            // Stop-then-hide/switch/supersede: commit the visible
            // partial synchronously while this editor is still
            // current and capture the detached anchor. Decoding of
            // the buffered tail continues detached in the manager;
            // commitFinal applies only its revision.
            fun finalizeStoppedTail() {
                clearGuardIdentity()
                if (lastPartial.isNotBlank()) {
                    commitVisibleOnce()
                } else if (composingShown) {
                    discardComposing()
                }
                recordDetachedTail()
            }

            // finalizeStoppedTail inside the caller's update
            // scope (typing guard, round 11): same commit /
            // discard and the same detached bookkeeping, without
            // nesting updateStateBlocking. Typing after stop
            // therefore keeps the detached tail: the visible
            // partial is committed once, the anchor is captured
            // before the typed key moves the cursor, and
            // commitFinal revises at the original position
            // instead of committing at the new cursor or losing
            // the tail. Typing while still listening records the
            // same bookkeeping harmlessly: that session is
            // cancelled below and delivers no final.
            fun UpdateImeStateScope.finalizeStoppedTailInScope() {
                clearGuardIdentity()
                if (lastPartial.isNotBlank()) {
                    if (committedVisible == null) {
                        val visible = lastPartial
                        if (commitSegmentCore(visible)) {
                            committedVisible = visible
                            committedVisiblePrepared =
                                lastCommittedPrepared
                            committedVisibleEnd = segmentCursor
                            lastPartial = visible
                        }
                    }
                } else if (composingShown &&
                    committedVisible == null
                ) {
                    composingShown = false
                    selectionGuard.expectCursor(segmentCursor)
                    state.editor.discardVoiceComposingText()
                }
                recordDetachedTail()
            }

            // Typing while listening or after stop (round 11):
            // run the full finalize bookkeeping in this scope,
            // then the typed key proceeds in the same scope.
            // After stop the manager detaches the tail and its
            // revision lands at the recorded anchor; while
            // listening the session is cancelled and no final
            // is delivered.
            guardHandler = {
                finalizeStoppedTailInScope()
                // Suppress only the synchronous end callback
                // (round 10 ANR): the finalize bookkeeping above
                // already ran in this scope, and the callback
                // would nest updateStateBlocking and deadlock
                // typing. The session itself is not suppressed:
                // a stopped tail still decodes detached.
                OfflineVoiceManager.cancelSessionIfCurrent(
                    sessionId, notifyEnd = false,
                )
            }

            // Installed by the manager only when the microphone is
            // about to open, after detached delivery: capture the
            // cursor and guards then, not at tap time.
            val onStarted: () -> Unit = {
                updateStateBlocking {
                    if (!editorToken.canCommitInto(
                            state.editor.info.voiceEditorToken,
                        )
                    ) {
                        OfflineVoiceManager.cancelSessionIfCurrent(
                            sessionId, notifyEnd = false,
                        )
                        return@updateStateBlocking
                    }
                    segmentCursor = state.content.selection.min
                    segmentCharBefore = state.editor
                        .getSurroundingText(1, 0).textBefore.lastOrNull()
                    // Anchor capture at segment start (M2). Null
                    // surrounding text is unknown context: anchor
                    // stays empty and fieldWasEmpty false, so an
                    // empty-anchor tail can never insert on a guess.
                    val startSurrounding = state.editor
                        .getSurroundingTextOrNull(
                            VoiceAnchorTracker.MAX_ANCHOR_CHARS, 1,
                        )
                    if (startSurrounding != null) {
                        anchorTracker.captureAtStart(
                            textBefore = startSurrounding.textBefore,
                            fieldEmpty = segmentCursor == 0 &&
                                startSurrounding.textBefore.isEmpty() &&
                                startSurrounding.textSelected.isEmpty() &&
                                startSurrounding.textAfter.isEmpty(),
                        )
                    }
                    registerAnchorProof(
                        anchorTracker.anchor, segmentCursor,
                        anchorTracker.fieldWasEmpty,
                    )
                    composingMode = VoiceComposingPolicy.initialMode(
                        composingEnabled = state.flags.isComposingEnabled,
                        richInputEditor =
                            state.editor.info.isRichInputEditor,
                        terminalEditor = isTerminalEditor(),
                        passwordEditor =
                            state.editor.info.isPasswordEditor,
                    )
                    voiceSelectionGuard = selectionGuard
                    voiceGuardSlot.set(guardHandler)
                }
            }

            val onPartial: (String) -> Unit = { text ->
                updateStateBlocking {
                    if (!editorToken.canCommitInto(state.editor.info.voiceEditorToken)) {
                        return@updateStateBlocking
                    }
                    lastPartial = text
                    if (composingMode ==
                        VoiceComposingPolicy.Mode.COMMIT_ONLY
                    ) {
                        // Partial stays in the listening bar; the
                        // field only receives finished segments.
                        return@updateStateBlocking
                    }
                    val prepared = VoiceText.prepare(
                        listOf(text), segmentCharBefore,
                    )
                    // Anchor proof includes the visible partial,
                    // so rotation/reopen of this field proves
                    // itself by the text already showing (H3).
                    registerAnchorProof(
                        anchor = if (prepared == null) {
                            anchorTracker.anchor
                        } else {
                            anchorTracker.anchorWithPartial(prepared)
                        },
                        originalEnd = segmentCursor +
                            (prepared?.length ?: 0),
                        fieldWasEmpty = anchorTracker.fieldWasEmpty &&
                            prepared.isNullOrEmpty(),
                        // Rotation may drop the composing
                        // partial: committed anchor alone must
                        // also prove the field (round 5).
                        committedAnchor = anchorTracker.anchor,
                        committedEnd = segmentCursor,
                    )
                    if (prepared == null) {
                        if (composingShown) {
                            composingShown = false
                            selectionGuard.expectCursor(segmentCursor)
                            state.editor.discardVoiceComposingText()
                        }
                    } else {
                        selectionGuard.expectCursor(
                            segmentCursor + prepared.length,
                        )
                        val accepted =
                            state.editor.setVoiceComposingText(prepared)
                        val newMode =
                            VoiceComposingPolicy.afterComposingWrite(
                                composingMode, accepted,
                            )
                        if (newMode != composingMode) {
                            // Downgrade to commit-only: clear any
                            // stale composing text the editor still
                            // holds, or the finished segment would
                            // duplicate it (gate round 3 low).
                            composingMode = newMode
                            selectionGuard.expectCursor(segmentCursor)
                            state.editor.discardVoiceComposingText()
                        }
                        composingShown = accepted &&
                            composingMode ==
                            VoiceComposingPolicy.Mode.COMPOSING
                    }
                }
            }
            val onError: (String) -> Unit = { message ->
                // Mid-session error: the visible partial is the
                // user's words, commit it instead of discarding.
                // The plain error is identity-guarded so a detached
                // error never overwrites a newer session's bar.
                clearGuardIdentity()
                commitVisibleOnce()
                if (sessionId < 0 ||
                    OfflineVoiceManager.isCurrentSession(sessionId)
                ) {
                    OfflineVoiceManager.showError(message)
                } else if (!OfflineVoiceManager.showErrorIfCurrent(
                        sessionId, message,
                    )
                ) {
                    // Detached/superseded error (round 7 low):
                    // the bar belongs to the newer session, so
                    // the plain notice goes out as a toast
                    // instead of vanishing into the log.
                    Toast.makeText(
                        context, message, Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            sessionId = if (isBundle) {
                OfflineVoiceManager.startBundle(
                    context = context,
                    preferredLanguage = subtypeManager?.activeSubtype
                        ?.primaryLocale?.base?.language,
                    onPartial = onPartial,
                    onSegment = ::commitSegment,
                    onFinal = ::commitFinal,
                    onCancelled = ::discardComposing,
                    onError = onError,
                    onFinalize = ::finalizeStoppedTail,
                    onStarted = onStarted,
                )
            } else {
                OfflineVoiceManager.start(
                    context = context,
                    model = selected!!,
                    preferredLanguage = selectedOption?.code,
                    onPartial = onPartial,
                    onSegment = ::commitSegment,
                    onFinal = ::commitFinal,
                    onCancelled = ::discardComposing,
                    onError = onError,
                    onFinalize = ::finalizeStoppedTail,
                    onStarted = onStarted,
                )
            }
            if (sessionId < 0) {
                // Start refused without disturbing the live or
                // detached session (round 5 low): plain toast,
                // because the listening bar belongs to that
                // session and must not be overwritten.
                Toast.makeText(
                    context,
                    "Voice is busy. Try again in a moment.",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }

        override fun emitDescriptor(descriptor: K3Descriptor) {
            // Backspace must not clear the autocorrect undo record: it is the
            // gesture that triggers the undo in emitBackspace().
            if (descriptor != ImeActions.Backspace && descriptor != ImeActions.BackspaceWord) {
                lastAutocorrect = null
            }
            val windowController = FlorisImeService.windowControllerOrNull()
            when (descriptor) {
                // TODO once k3lp supports this remove
                ImeActions.Delete -> emitForwardDelete()
                // TODO evaluate use of modern cursor anchor API instead of sending raw key events
                ImeActions.ArrowDown -> state.editor.sendDownUpKeyEvent(KeyEvent.KEYCODE_DPAD_DOWN)
                ImeActions.ArrowLeft -> state.editor.sendDownUpKeyEvent(KeyEvent.KEYCODE_DPAD_LEFT)
                ImeActions.ArrowRight -> state.editor.sendDownUpKeyEvent(KeyEvent.KEYCODE_DPAD_RIGHT)
                ImeActions.ArrowUp -> state.editor.sendDownUpKeyEvent(KeyEvent.KEYCODE_DPAD_UP)
                // TODO clipboard manager needs a rewrite to match the new state paradigm
                ImeActions.ClipboardCopy -> {
                    if (state.editor.info.isRichInputEditor) {
                        val text = state.content.surroundingText.textSelected
                        if (text.isNotEmpty()) {
                            clipboardManager.addNewPlaintext(text)
                        }
                    } else {
                        state.editor.performClipboardCopy()
                    }
                }
                ImeActions.ClipboardCut -> {
                    if (state.editor.info.isRichInputEditor) {
                        val text = state.content.surroundingText.textSelected
                        if (text.isNotEmpty()) {
                            clipboardManager.addNewPlaintext(text)
                            emitBackspace()
                        }
                    } else {
                        state.editor.performClipboardCut()
                    }
                }
                ImeActions.ClipboardPaste -> {
                    if (state.editor.info.isRichInputEditor) {
                        emitClipboardItem(clipboardManager.primaryClip)
                    } else {
                        state.editor.performClipboardPaste()
                    }
                }
                ImeActions.ClipboardClearHistory -> clipboardManager.clearHistory()
                ImeActions.ClipboardClearFullHistory -> clipboardManager.clearFullHistory()
                ImeActions.ClipboardClearPrimaryClip -> {
                    if (prefs.clipboard.clearPrimaryClipAffectsHistoryIfUnpinned.get()) {
                        clipboardManager.primaryClip?.let { clipboardManager.deleteClip(it, onlyIfUnpinned = true) }
                    }
                    clipboardManager.updatePrimaryClip(null)
                    // TODO we have no ref here:
                    //  appContext.showShortToastSync(R.string.clipboard__cleared_primary_clip)
                }
                ImeActions.SelectAll -> state.editor.performSelectAll()
                ImeActions.Share -> {
                    val text = state.content.surroundingText.textSelected
                    if (text.isNotEmpty()) {
                        state.editor.performTextShare()
                    }
                }
                ImeActions.ShowImeWindow -> FlorisImeService.showUi()
                ImeActions.HideImeWindow -> FlorisImeService.hideUi()
                ImeActions.ShowTextPanel -> {
                    state = state.copy(
                        flags = state.flags.withImeUiMode(ImeUiMode.TEXT),
                    )
                }
                ImeActions.ShowMediaPanel -> {
                    state = state.copy(
                        flags = state.flags.withImeUiMode(ImeUiMode.MEDIA),
                    )
                }
                ImeActions.ShowClipboardPanel -> {
                    state = state.copy(
                        flags = state.flags.withImeUiMode(ImeUiMode.CLIPBOARD),
                    )
                }
                ImeActions.Undo -> state.editor.performUndo()
                ImeActions.Redo -> state.editor.performRedo()
                ImeActions.Settings -> FlorisImeService.launchSettings()
                ImeActions.ShowInputMethodPicker -> FlorisImeService.showImePicker()
                ImeActions.SwitchToPrevInputMethod -> FlorisImeService.switchToPrevInputMethod()
                ImeActions.SwitchToNextInputMethod -> FlorisImeService.switchToNextInputMethod()
                // Globe key: tap switches to the next added language; its
                // long-press action (ShowInputMethodPicker, handled above)
                // opens the system keyboard picker. See FnKeyArrangement.Default.
                ImeActions.ShowSubtypePicker -> subtypeManager?.switchToNextSubtype()
                ImeActions.SwitchToPrevSubtype -> subtypeManager?.switchToPrevSubtype()
                ImeActions.SwitchToNextSubtype -> subtypeManager?.switchToNextSubtype()
                ImeActions.ToggleActionsEditor -> {
                    state = state.copy(
                        flags = state.flags
                            .withActionsEditorVisible(!state.flags.isActionsEditorVisible),
                    )
                }
                ImeActions.ToggleActionsOverflow -> {
                    state = state.copy(
                        flags = state.flags
                            .withActionsOverflowVisible(!state.flags.isActionsOverflowVisible),
                    )
                }
                ImeActions.ToggleCompactLayout -> windowController?.actions?.toggleCompactLayout()
                ImeActions.ToggleFloatingWindow -> windowController?.actions?.toggleFloatingWindow()
                ImeActions.ToggleResizeMode -> windowController?.editor?.toggleEnabled()
                ImeActions.CompactLayoutToLeft -> windowController?.actions?.compactLayoutToLeft()
                ImeActions.CompactLayoutToRight -> windowController?.actions?.compactLayoutToRight()
                ImeActions.ExternalVoiceInput -> {
                    // Password refusal before the mode branch
                    // (gate round 8): System voice is the
                    // default and previously had no password
                    // check at all, so both modes are refused
                    // here, plainly. The live-session exception
                    // is offline-only (gate round 9): a live
                    // offline session in System mode is stopped
                    // before the system branch, never left
                    // listening under a system recognizer, and
                    // never licenses system voice in a
                    // password field. In Offline mode the tap
                    // stops it through toggleOfflineVoice.
                    val offlineMode =
                        prefs.voice.mode.get() == VoiceMode.OFFLINE
                    val voiceActive =
                        OfflineVoiceManager.state.value.let {
                            it is OfflineVoiceManager.State.Listening ||
                                it is OfflineVoiceManager.State.Loading
                        }
                    if (voiceActive && !offlineMode) {
                        OfflineVoiceManager.stop()
                    } else if (VoicePasswordGate.shouldRefuse(
                            state.editor.info.isPasswordEditor,
                            voiceActive,
                            offlineMode,
                        )
                    ) {
                        OfflineVoiceManager.showError(
                            VoicePasswordGate.REFUSAL_TEXT,
                        )
                    } else if (offlineMode) {
                        toggleOfflineVoice()
                    } else {
                        // No system voice at all while an editor
                        // start is pending or the captured field
                        // is a password field (gate round 9):
                        // the token is null then, and switching
                        // to a system voice IME would bypass the
                        // recognizer token recheck entirely.
                        val token =
                            FlorisImeService.currentVoiceEditorToken()
                        if (token == null || token.isPassword) {
                            OfflineVoiceManager.showError(
                                if (token?.isPassword == true) {
                                    VoicePasswordGate.REFUSAL_TEXT
                                } else {
                                    VoiceSystemVoiceCommit
                                        .FIELD_CHANGED_TEXT
                                },
                            )
                        } else if (
                            !FlorisImeService.switchToVoiceInputMethod()
                        ) {
                            // Preferred: enabled system voice
                            // IME. Fallback: system recognizer
                            // UI. Never silent (Karn v1.2.3).
                            FlorisImeService.launchVoiceRecognizer()
                        }
                    }
                }
                ImeActions.ToggleAutocorrect -> scope.launch {
                    prefs.correction.autoCorrection.set(!prefs.correction.autoCorrection.get())
                }
                ImeActions.TogglePersonalizedLearning -> {
                    // Flip the effective incognito state immediately (the
                    // smartbar/key icon read the state flag) and persist
                    // the choice so it survives the next input field.
                    // FORCE_ON/FORCE_OFF from Typing settings are switched
                    // to the opposite forced state; DYNAMIC keeps following
                    // the editor's no-learning flag plus the forced flag.
                    // Editor no-learning wins over the toggle too
                    // (v1.5.4): in such a field learning can be
                    // turned on (incognito) but never off.
                    val editorNoLearning = state.editor.info
                        .imeOptions.flagNoPersonalizedLearning
                    val toggle = IncognitoResolver.toggle(
                        editorNoPersonalizedLearning =
                            editorNoLearning,
                        currentlyIncognito =
                            state.flags.isIncognitoMode,
                    )
                    val nowIncognito = toggle.nowIncognito
                    state = state.copy(
                        flags = state.flags.withIncognitoMode(nowIncognito),
                    )
                    clipboardManager.isIncognitoMode = nowIncognito
                    // No persist in a no-learning field (gate
                    // fix): the toggle there must not change the
                    // saved preference for later fields.
                    if (toggle.persist) scope.launch {
                        when (prefs.suggestion.incognitoMode.get()) {
                            IncognitoMode.DYNAMIC_ON_OFF ->
                                prefs.suggestion.forceIncognitoModeFromDynamic.set(nowIncognito)
                            IncognitoMode.FORCE_ON, IncognitoMode.FORCE_OFF ->
                                prefs.suggestion.incognitoMode.set(
                                    if (nowIncognito) {
                                        IncognitoMode.FORCE_ON
                                    } else {
                                        IncognitoMode.FORCE_OFF
                                    }
                                )
                        }
                    }
                }
                else -> super.emitDescriptor(descriptor)
            }
            reevaluateInputShiftState()
        }


        /**
         * Selection-delete (v1.3.0): anchor is the collapsed cursor when
         * the slide starts; [updateSelectionDelete] highlights [steps]
         * characters from it (negative = before), release deletes via
         * [commitSelectionDelete]. Clamped to the known surrounding text.
         */
        fun selectionDeleteAnchor(): Int? {
            // Selection-delete bypassed the typing guard: sliding
            // to delete while listening would highlight and delete
            // across the composing partial. Commit the visible
            // partial and cancel first; the anchor (composing end)
            // is still the cursor after that commit.
            interruptVoiceForTyping()
            return state.content.selection.takeIf { it.isCollapsed() }?.min
        }

        fun updateSelectionDelete(anchor: Int, steps: Int) {
            interruptVoiceForTyping()
            val surrounding = state.content.surroundingText
            val knownStart = anchor - surrounding.textBefore.length
            val knownEnd = anchor + surrounding.textAfter.length
            val target = (anchor + steps).coerceIn(knownStart, knownEnd)
            val start = minOf(anchor, target)
            val end = maxOf(anchor, target)
            val known = surrounding.textBefore + surrounding.textSelected + surrounding.textAfter
            val anchorOffset = surrounding.textBefore.length
            val targetOffset = (anchorOffset + (target - anchor)).coerceIn(0, known.length)
            val selStart = minOf(anchorOffset, targetOffset)
            val selEnd = maxOf(anchorOffset, targetOffset)
            state = state.copy(
                content = state.content.copy(
                    surroundingText = surrounding.copy(
                        textBefore = known.substring(0, selStart),
                        textSelected = known.substring(selStart, selEnd),
                        textAfter = known.substring(selEnd),
                    ),
                    selection = K3TextRange(start, end),
                    composition = null,
                ),
            )
            state.editor.setSelectionRange(start, end)
        }

        fun commitSelectionDelete() {
            interruptVoiceForTyping()
            if (state.content.selection.isCollapsed()) return
            lastAutocorrect = null
            state.editor.replaceSelection("", null)
            val cursor = state.content.selection.min
            resetContent(
                K3TextRange(cursor, cursor),
                surroundingForResync(K3TextRange(cursor, cursor)),
            )
            expectedContentQueue.push(state.content)
            requestSuggestions()
        }

        override fun emitBackspace() {
            interruptVoiceForTyping()
            val info = state.editor.info
            if (info.isRawInputEditor) {
                lastAutocorrect = null
                state.editor.sendDownUpKeyEvent(KeyEvent.KEYCODE_DEL)
                return
            }
            // Immediate backspace after an autocorrect undoes it, restoring the
            // word exactly as typed (without the separator).
            val undo = lastAutocorrect
            lastAutocorrect = null
            if (undo != null &&
                state.content.selection.isCollapsed() &&
                state.content.selection.min == undo.cursorAfter &&
                state.content.surroundingText.textBefore.endsWith(undo.correctedWord + undo.separator) &&
                replaceWordBeforeCursor(undo.correctedWord.length + 1, undo.originalWord)
            ) {
                // Undoing an autocorrect teaches the personal dictionary:
                // this word is never auto-corrected again.
                nlpManager.notifyAutocorrectUndone(undo.originalWord)
                reevaluateInputShiftState()
                requestSuggestions()
                return
            }
            val textBefore = state.content.surroundingText.textBefore
            if (textBefore.isNotEmpty() && textBefore[textBefore.length - 1] == '\n') {
                // TODO check if there is a better solution, for now to properly support web multiline fields we
                //  emulate KEYCODE_DEL
                state.editor.sendDownUpKeyEvent(KeyEvent.KEYCODE_DEL)
                expectedContentQueue.clear()
                return
            }
            super.emitBackspace()
            expectedContentQueue.push(state.content)
            requestSuggestions()
        }

        fun emitForwardDelete() {
            interruptVoiceForTyping()
            val info = state.editor.info
            if (info.isRawInputEditor) {
                state.editor.sendDownUpKeyEvent(KeyEvent.KEYCODE_FORWARD_DEL)
                return
            }
            val textAfter = state.content.surroundingText.textAfter
            if (textAfter.isNotEmpty() && textAfter[0] == '\n') {
                // TODO check if there is a better solution, for now to properly support web multiline fields we
                //  emulate KEYCODE_FORWARD_DEL
                state.editor.sendDownUpKeyEvent(KeyEvent.KEYCODE_FORWARD_DEL)
                expectedContentQueue.clear()
                return
            }
            // TODO below should be properly implemented by k3lp:
            if (state.content.selection.isNotCollapsed()) {
                emitBackspace()
            } else {
                val newSurroundingText = state.content.surroundingText.copy(
                    textAfter = state.content.surroundingText.textAfter.let { text ->
                        // TODO unicode
                        if (text.isEmpty()) text else text.substring(1)
                    },
                )
                state = state.copy(
                    content = state.content.copy(
                        surroundingText = newSurroundingText,
                    ),
                )
                // TODO range selects exactly the first char after without further checks!!
                state.editor.replaceText(
                    range = state.content.selection.min.let { it..it },
                    text = "",
                    newSelection = state.content.selection,
                    newComposition = state.content.composition,
                )
            }
        }

        override fun emitEnter() {
            interruptVoiceForTyping()
            val info = state.editor.info
            val isShiftPressed = false // TODO inputEventDispatcher.isPressed(KeyCode.SHIFT)
            if (info.imeOptions.flagNoEnterAction || info.inputAttributes.flagTextMultiLine && isShiftPressed) {
                emitEnterKey()
            } else {
                when (val action = info.imeOptions.action) {
                    ImeOptions.Action.UNSPECIFIED,
                    ImeOptions.Action.DONE,
                    ImeOptions.Action.GO,
                    ImeOptions.Action.NEXT,
                    ImeOptions.Action.PREVIOUS,
                    ImeOptions.Action.SEARCH,
                    ImeOptions.Action.SEND -> emitEnterAction(action)
                    else -> emitEnterKey()
                }
            }
        }

        fun emitEnterKey() {
            val info = state.editor.info
            if (info.isRawInputEditor) {
                state.editor.sendDownUpKeyEvent(KeyEvent.KEYCODE_ENTER)
            } else {
                //emitText(NEWLINE_SEQ)
                // TODO evaluate if it is a good idea to always send KEYCODE_ENTER
                state.editor.sendDownUpKeyEvent(KeyEvent.KEYCODE_ENTER)
            }
        }

        fun emitEnterAction(action: ImeOptions.Action) {
            state.editor.performEditorAction(action)
        }

        fun emitCandidate(candidate: SuggestionCandidate) {
            interruptVoiceForTyping()
//            scope.launch {
//                candidate.sourceProvider?.notifySuggestionAccepted(subtypeManager.activeSubtype, candidate)
//            }
            when (candidate) {
                is ClipboardSuggestionCandidate -> emitClipboardItem(candidate.clipboardItem)
                else -> emitCompletion(candidate)
            }
        }

        fun emitClipboardItem(item: ClipboardItem?): Boolean {
            interruptVoiceForTyping()
            return item != null && when (item.type) {
                ItemType.TEXT -> {
                    val text = item.text?.asK3String()
                    if (text != null) {
                        emitText(text)
                        true
                    } else {
                        false
                    }
                }
                ItemType.IMAGE, ItemType.VIDEO -> {
                    state.editor.performClipboardPasteMedia(item)
                }
            }.also {
                if (prefs.clipboard.historyHideOnPaste.get()) {
                    state = state.copy(
                        flags = state.flags.withImeUiMode(ImeUiMode.TEXT)
                    )
                }
            }
        }

        fun emitCompletion(candidate: SuggestionCandidate): Boolean {
            interruptVoiceForTyping()
            val text = candidate.text.toString()
            if (text.isEmpty() || state.editor.info.isRawInputEditor) return false
            if (!state.content.selection.isCollapsed()) return false
            lastAutocorrect = null
            // Replace the word being typed (the composition if there is one,
            // which also covers emoji-shortcode queries like ":smi"), otherwise
            // insert at the cursor. A trailing space is added unless the next
            // character already separates words.
            val content = state.content
            val composition = content.composition
            val wordLength = when {
                // Glide alternative: replace the word the glide committed
                // plus its trailing space, but only while that exact text
                // is still immediately before the cursor.
                candidate is GlideSuggestionCandidate &&
                    content.surroundingText.textBefore.endsWith("${candidate.committedWord} ") ->
                    candidate.committedWord.length + 1
                composition != null && composition.end == content.selection.min ->
                    content.compositionText?.length ?: 0
                else -> AutocorrectRules.wordBeforeCursor(content.surroundingText.textBefore)?.length ?: 0
            }
            val nextChar = content.surroundingText.textAfter.firstOrNull()
            val needsSpace = nextChar == null ||
                (!nextChar.isWhitespace() && nextChar !in ".,!?;:%)]}")
            val replacement = if (needsSpace) "$text " else text
            if (!replaceWordBeforeCursor(wordLength, replacement)) return false
            reevaluateInputShiftState()
            requestSuggestions()
            return true
        }

        override fun switchTouchLayer(newTouchLayerId: K3LayerId) {
            if (newTouchLayerId.isTextLayer()) {
                super.switchTouchLayer(state.flags.inputShiftState.correspondingLayerId)
            } else {
                super.switchTouchLayer(newTouchLayerId)
            }
        }

        fun cycleInputShiftState(isDoubleTap: Boolean) {
            val shiftKeyBehavior = prefs.typing.shiftKeyBehavior.get()
            val oldInputShiftState = state.flags.inputShiftState
            val newInputShiftState = when (shiftKeyBehavior) {
                ShiftKeyBehavior.CAPSLOCK_BY_DOUBLE_TAP -> when {
                    isDoubleTap -> InputShiftState.CAPS_LOCK
                    oldInputShiftState == InputShiftState.UNSHIFTED -> InputShiftState.SHIFTED_MANUAL
                    else -> InputShiftState.UNSHIFTED
                }
                ShiftKeyBehavior.CAPSLOCK_BY_CYCLE -> when (oldInputShiftState) {
                    InputShiftState.UNSHIFTED -> InputShiftState.SHIFTED_MANUAL
                    InputShiftState.SHIFTED_MANUAL -> InputShiftState.CAPS_LOCK
                    InputShiftState.SHIFTED_AUTOMATIC -> InputShiftState.UNSHIFTED
                    InputShiftState.CAPS_LOCK -> InputShiftState.UNSHIFTED
                }
            }
            state = state.copy(
                touchLayerId = newInputShiftState.correspondingLayerId,
                flags = state.flags.withInputShiftState(newInputShiftState),
            )
        }

        fun revertCycleInputShiftState(
            newTouchLayerId: K3LayerId,
            newInputShiftState: InputShiftState,
        ) {
            state = state.copy(
                touchLayerId = newTouchLayerId,
                flags = state.flags.withInputShiftState(newInputShiftState),
            )
        }

        fun reevaluateInputShiftState() {
            val isPeekOngoing = false // TODO
            if (state.flags.inputShiftState == InputShiftState.CAPS_LOCK || isPeekOngoing) return
            val inputAttributes = state.editor.info.inputAttributes
            val capsMode = state.content.cursorCapsMode(inputAttributes)
            // Karn v1.2.0: sentence capitalization must not depend on the
            // app field requesting CAP_SENTENCES (many fields, including
            // our try-out field, do not). When the setting is on, also
            // capitalize at sentence starts we detect ourselves, except
            // in password/email/URL/no-suggestions fields.
            val sentenceStart = !isTerminalEditor() &&
                inputAttributes.type == InputAttributes.Type.TEXT &&
                inputAttributes.variation !in setOf(
                    InputAttributes.Variation.PASSWORD,
                    InputAttributes.Variation.VISIBLE_PASSWORD,
                    InputAttributes.Variation.WEB_PASSWORD,
                    InputAttributes.Variation.EMAIL_ADDRESS,
                    InputAttributes.Variation.WEB_EMAIL_ADDRESS,
                    InputAttributes.Variation.URI,
                    InputAttributes.Variation.FILTER,
                ) &&
                !inputAttributes.flagTextNoSuggestions &&
                AutocorrectRules.shouldAutoCapitalize(
                    state.content.surroundingText.textBefore,
                )
            val shift = prefs.typing.autoCapitalization.get()
                && (capsMode != InputAttributes.CapsMode.NONE || sentenceStart)
            val inputShiftState = when {
                shift -> InputShiftState.SHIFTED_AUTOMATIC
                else -> InputShiftState.UNSHIFTED
            }
            val touchLayerId = when {
                state.touchLayerId.isTextLayer() -> inputShiftState.correspondingLayerId
                else -> state.touchLayerId
            }
            state = state.copy(
                touchLayerId = touchLayerId,
                flags = state.flags.withInputShiftState(inputShiftState),
            )
        }

        override fun resetContent(newSelection: K3TextRange, newSurrounding: K3SurroundingText) {
            super.resetContent(newSelection, newSurrounding)
            reevaluateInputShiftState()
            requestSuggestions()
        }

        override fun resetContent() {
            super.resetContent()
            reevaluateInputShiftState()
        }

        fun handleFinishInputView() {
            clearStickyModifiers()
            lastAutocorrect = null
            nlpManager.clearSuggestions()
            resetContent()
            state = state.copy(editor = ImeEditor.Disconnected)
            expectedContentQueue.clear()
        }

        override fun evaluateCompositionOf(
            model: K3Model,
            selection: K3TextRange,
            surroundingText: K3SurroundingText
        ): K3TextRange? {
            if (selection.isNotCollapsed() || !state.flags.isComposingEnabled) {
                return null
            }
            // TODO rework how we get the primary locale
            val locale = FlorisLocale.fromTag(model.locales.getOrElse(0) { "" })
            return breakIterators.word(locale) {
                it.setText(surroundingText.textBefore)
                val end = it.last()
                val isWord = it.ruleStatus != BreakIterator.WORD_NONE
                if (isWord) {
                    val start = it.previous().let { pos ->
                        // Include Emoji indicator in local composing. This is required so that emoji suggestion indicator
                        // can be detected in the composing text.
                        (pos - 1).takeIf { updatedPos ->
                            surroundingText.textBefore.getOrNull(updatedPos) == EmojiSuggestionType.LEADING_COLON.prefix.first()
                        } ?: pos
                    }
                    val offset = (selection.min - surroundingText.textBefore.length).coerceAtLeast(0)
                    K3TextRange(start + offset, end + offset)
                } else {
                    null
                }
            }
        }
    }

    companion object {
        /** Hardware keys that edit text or move the cursor. */
        private fun isEditingHardwareKey(keyCode: Int): Boolean =
            keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 ||
                keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z ||
                keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 ||
                keyCode in EDITING_HARDWARE_KEYCODES

        private val EDITING_HARDWARE_KEYCODES = setOf(
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DEL,
            KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.KEYCODE_TAB,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MOVE_HOME,
            KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_INSERT,
            KeyEvent.KEYCODE_CUT, KeyEvent.KEYCODE_COPY,
            KeyEvent.KEYCODE_PASTE, KeyEvent.KEYCODE_COMMA,
            KeyEvent.KEYCODE_PERIOD, KeyEvent.KEYCODE_MINUS,
            KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_LEFT_BRACKET,
            KeyEvent.KEYCODE_RIGHT_BRACKET, KeyEvent.KEYCODE_BACKSLASH,
            KeyEvent.KEYCODE_SEMICOLON, KeyEvent.KEYCODE_APOSTROPHE,
            KeyEvent.KEYCODE_SLASH, KeyEvent.KEYCODE_GRAVE,
            KeyEvent.KEYCODE_AT, KeyEvent.KEYCODE_POUND,
            KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_PLUS,
            KeyEvent.KEYCODE_NUMPAD_DIVIDE,
            KeyEvent.KEYCODE_NUMPAD_MULTIPLY,
            KeyEvent.KEYCODE_NUMPAD_SUBTRACT,
            KeyEvent.KEYCODE_NUMPAD_ADD, KeyEvent.KEYCODE_NUMPAD_DOT,
            KeyEvent.KEYCODE_NUMPAD_COMMA,
            KeyEvent.KEYCODE_NUMPAD_EQUALS,
            KeyEvent.KEYCODE_NUMPAD_LEFT_PAREN,
            KeyEvent.KEYCODE_NUMPAD_RIGHT_PAREN,
        )

        private val NEWLINE_SEQ = "\n".asK3String()

        /** Separator emissions that finish a word and trigger autocorrect. */
        private val SEPARATORS_BY_K3_STRING: Map<K3String, Char> =
            AutocorrectRules.SEPARATORS.associateBy { it.toString().asK3String() }
    }
}

enum class OperationUnit {
    CHARACTERS,
    WORDS;
}

enum class OperationScope {
    BEFORE_CURSOR,
    AFTER_CURSOR;
}

fun interface EmitInterceptor {
    fun onEmit(value: K3StringOrDescriptor)
}

private class ExpectedContentQueue {
    private val list = mutableListOf<K3Content>()

    fun popUntilOrNull(predicate: (K3Content) -> Boolean): K3Content? {
        while (list.isNotEmpty()) {
            val item = list[0]
            if (predicate(item)) return item
            list.removeAt(0)
        }
        return null
    }

    fun push(item: K3Content) {
        list.add(item)
    }

    fun clear() {
        list.clear()
    }
}

fun K3Content.cursorCapsMode(inputAttributes: InputAttributes): InputAttributes.CapsMode {
    return InputAttributes.CapsMode.fromFlags(
        TextUtils.getCapsMode(surroundingText.textBefore, surroundingText.textBefore.length, inputAttributes.raw)
    )
}

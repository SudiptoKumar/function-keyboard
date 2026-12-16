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

import android.view.KeyEvent

/**
 * The sticky modifiers offered by the function row.
 */
enum class ModifierKey {
    CTRL,
    ALT,
    SHIFT,
    META,
}

/**
 * State of a single sticky modifier.
 *
 * [OFF] -> tap -> [ONE_SHOT] -> double-tap -> [LOCKED] -> tap -> [OFF].
 * A slow second tap while [ONE_SHOT] also turns the modifier [OFF].
 * [ONE_SHOT] is consumed by the next key it modifies, [LOCKED] is not.
 */
enum class ModifierState {
    OFF,
    ONE_SHOT,
    LOCKED;

    val isActive: Boolean
        get() = this != OFF
}

/**
 * Immutable snapshot of all sticky modifier states.
 */
data class ModifierStates(
    val ctrl: ModifierState = ModifierState.OFF,
    val alt: ModifierState = ModifierState.OFF,
    val shift: ModifierState = ModifierState.OFF,
    val meta: ModifierState = ModifierState.OFF,
) {
    fun stateOf(modifier: ModifierKey): ModifierState {
        return when (modifier) {
            ModifierKey.CTRL -> ctrl
            ModifierKey.ALT -> alt
            ModifierKey.SHIFT -> shift
            ModifierKey.META -> meta
        }
    }

    fun with(modifier: ModifierKey, state: ModifierState): ModifierStates {
        return when (modifier) {
            ModifierKey.CTRL -> copy(ctrl = state)
            ModifierKey.ALT -> copy(alt = state)
            ModifierKey.SHIFT -> copy(shift = state)
            ModifierKey.META -> copy(meta = state)
        }
    }

    val isAnyActive: Boolean
        get() = ctrl.isActive || alt.isActive || shift.isActive || meta.isActive

    /**
     * Whether a modifier other than Shift is active. Shift alone must not
     * turn normal typing into raw key events, as the keyboard shift layer
     * already produces shifted characters through the composing pipeline.
     */
    val hasNonShiftActive: Boolean
        get() = ctrl.isActive || alt.isActive || meta.isActive

    /**
     * Applies a tap on [modifier]. [isDoubleTap] must only be true when this
     * tap directly follows a tap on the same modifier which resulted in
     * [ModifierState.ONE_SHOT] and which has not been consumed since.
     */
    fun onTap(modifier: ModifierKey, isDoubleTap: Boolean): ModifierStates {
        val newState = when {
            isDoubleTap && stateOf(modifier) == ModifierState.ONE_SHOT -> ModifierState.LOCKED
            stateOf(modifier) == ModifierState.OFF -> ModifierState.ONE_SHOT
            else -> ModifierState.OFF
        }
        return with(modifier, newState)
    }

    /**
     * Consumes all one-shot modifiers after they modified a key.
     * Locked modifiers stay active.
     */
    fun consumeOneShots(): ModifierStates {
        fun ModifierState.consumed(): ModifierState {
            return if (this == ModifierState.ONE_SHOT) ModifierState.OFF else this
        }
        return ModifierStates(
            ctrl = ctrl.consumed(),
            alt = alt.consumed(),
            shift = shift.consumed(),
            meta = meta.consumed(),
        )
    }

    /**
     * The [KeyEvent] meta state flags for all currently active modifiers.
     * Left-side flags are set alongside the generic flags, matching the
     * existing meta flag construction in the IME editor.
     */
    fun metaState(): Int {
        var metaState = 0
        if (ctrl.isActive) {
            metaState = metaState or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        }
        if (alt.isActive) {
            metaState = metaState or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        }
        if (shift.isActive) {
            metaState = metaState or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        }
        if (meta.isActive) {
            metaState = metaState or KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON
        }
        return metaState
    }

    companion object {
        val None = ModifierStates()
    }
}

/**
 * Tracks sticky modifier states including double-tap detection.
 *
 * Pure logic with an injected clock value so it can be unit tested
 * without Android runtime dependencies.
 */
class StickyModifierTracker {
    var states: ModifierStates = ModifierStates.None
        private set

    private var lastTapModifier: ModifierKey? = null
    private var lastTapTimeMs: Long = 0L
    private var lastTapResultedInOneShot: Boolean = false

    fun onTap(modifier: ModifierKey, nowMs: Long, doubleTapTimeoutMs: Long): ModifierStates {
        val isDoubleTap = lastTapModifier == modifier &&
            lastTapResultedInOneShot &&
            states.stateOf(modifier) == ModifierState.ONE_SHOT &&
            nowMs - lastTapTimeMs in 0..doubleTapTimeoutMs
        states = states.onTap(modifier, isDoubleTap)
        if (states.stateOf(modifier) == ModifierState.ONE_SHOT) {
            lastTapModifier = modifier
            lastTapTimeMs = nowMs
            lastTapResultedInOneShot = true
        } else {
            clearLastTap()
        }
        return states
    }

    /**
     * Consumes one-shot modifiers after a modified key was dispatched.
     * Also clears double-tap tracking, so quickly re-tapping a modifier
     * after use arms a fresh one-shot instead of locking it.
     */
    fun consumeOneShots(): ModifierStates {
        states = states.consumeOneShots()
        clearLastTap()
        return states
    }

    fun clear(): ModifierStates {
        states = ModifierStates.None
        clearLastTap()
        return states
    }

    private fun clearLastTap() {
        lastTapModifier = null
        lastTapTimeMs = 0L
        lastTapResultedInOneShot = false
    }
}

/**
 * One-tap macro preset packs. Keys belonging to a pack are hidden by
 * default and only appear in the function row once the user adds the
 * pack (or enables a single key) in the function row settings.
 */
enum class MacroPresetPack(
    val title: String,
    val summary: String,
) {
    GIT("Git", "Keys that type Git commands for you: git status, git add ., git commit, git push"),
    TERMINAL("Terminal", "Keys that type terminal commands for you: clear, ls -la, cd .., plus a Ctrl+C key"),
    MARKDOWN("Markdown", "Writing markers: ** for bold, ## for a heading, - [ ] for a task list"),
    CODING("Coding glyphs", "Symbols that are slow to find when coding: |  { }  [ ]  =>  !="),
}

/**
 * A key shown in the function row.
 *
 * Modifier keys have a non-null [modifier] and a null [keyCode], as tapping
 * them only changes the sticky modifier state instead of sending a key
 * event. Macro preset keys have a non-null [insertText] and insert that
 * text verbatim, except combo keys such as Ctrl+C which send a real
 * [KeyEvent] with [keyCode] plus [forcedMetaState]. All other keys send a
 * real [KeyEvent] with [keyCode] and the meta state of the currently
 * active sticky modifiers.
 *
 * The declaration order is the default function row order.
 */
enum class FunctionKey(
    val id: String,
    val label: String,
    val description: String,
    val keyCode: Int? = null,
    val modifier: ModifierKey? = null,
    val isRepeatable: Boolean = false,
    val insertText: String? = null,
    val forcedMetaState: Int = 0,
    val pack: MacroPresetPack? = null,
) {
    ESC("esc", "Esc", "Escape", KeyEvent.KEYCODE_ESCAPE),
    TAB("tab", "Tab", "Tab", KeyEvent.KEYCODE_TAB),
    CTRL("ctrl", "Ctrl", "Control modifier", modifier = ModifierKey.CTRL),
    ALT("alt", "Alt", "Alt modifier", modifier = ModifierKey.ALT),
    SHIFT("shift", "Shift", "Shift modifier", modifier = ModifierKey.SHIFT),
    META("meta", "Meta", "Meta modifier", modifier = ModifierKey.META),
    ARROW_LEFT("arrow_left", "←", "Arrow left", KeyEvent.KEYCODE_DPAD_LEFT, isRepeatable = true),
    ARROW_UP("arrow_up", "↑", "Arrow up", KeyEvent.KEYCODE_DPAD_UP, isRepeatable = true),
    ARROW_DOWN("arrow_down", "↓", "Arrow down", KeyEvent.KEYCODE_DPAD_DOWN, isRepeatable = true),
    ARROW_RIGHT("arrow_right", "→", "Arrow right", KeyEvent.KEYCODE_DPAD_RIGHT, isRepeatable = true),
    HOME("home", "Home", "Home", KeyEvent.KEYCODE_MOVE_HOME, isRepeatable = true),
    END("end", "End", "End", KeyEvent.KEYCODE_MOVE_END, isRepeatable = true),
    PAGE_UP("page_up", "PgUp", "Page up", KeyEvent.KEYCODE_PAGE_UP, isRepeatable = true),
    PAGE_DOWN("page_down", "PgDn", "Page down", KeyEvent.KEYCODE_PAGE_DOWN, isRepeatable = true),
    INSERT("insert", "Ins", "Insert", KeyEvent.KEYCODE_INSERT),
    DELETE("delete", "Del", "Forward delete", KeyEvent.KEYCODE_FORWARD_DEL, isRepeatable = true),
    F1("f1", "F1", "F1", KeyEvent.KEYCODE_F1),
    F2("f2", "F2", "F2", KeyEvent.KEYCODE_F2),
    F3("f3", "F3", "F3", KeyEvent.KEYCODE_F3),
    F4("f4", "F4", "F4", KeyEvent.KEYCODE_F4),
    F5("f5", "F5", "F5", KeyEvent.KEYCODE_F5),
    F6("f6", "F6", "F6", KeyEvent.KEYCODE_F6),
    F7("f7", "F7", "F7", KeyEvent.KEYCODE_F7),
    F8("f8", "F8", "F8", KeyEvent.KEYCODE_F8),
    F9("f9", "F9", "F9", KeyEvent.KEYCODE_F9),
    F10("f10", "F10", "F10", KeyEvent.KEYCODE_F10),
    F11("f11", "F11", "F11", KeyEvent.KEYCODE_F11),
    F12("f12", "F12", "F12", KeyEvent.KEYCODE_F12),

    // Macro preset packs: hidden by default, added one-tap in settings.
    MACRO_GIT_STATUS(
        "macro_git_status", "git status", "Insert: git status",
        insertText = "git status", pack = MacroPresetPack.GIT,
    ),
    MACRO_GIT_ADD(
        "macro_git_add", "git add .", "Insert: git add .",
        insertText = "git add .", pack = MacroPresetPack.GIT,
    ),
    MACRO_GIT_COMMIT(
        "macro_git_commit", "git commit", "Insert: git commit -m \"\"",
        insertText = "git commit -m \"\"", pack = MacroPresetPack.GIT,
    ),
    MACRO_GIT_PUSH(
        "macro_git_push", "git push", "Insert: git push",
        insertText = "git push", pack = MacroPresetPack.GIT,
    ),
    MACRO_TERM_CLEAR(
        "macro_term_clear", "clear", "Insert: clear",
        insertText = "clear", pack = MacroPresetPack.TERMINAL,
    ),
    MACRO_TERM_LS(
        "macro_term_ls", "ls -la", "Insert: ls -la",
        insertText = "ls -la", pack = MacroPresetPack.TERMINAL,
    ),
    MACRO_TERM_CD_UP(
        "macro_term_cd_up", "cd ..", "Insert: cd ..",
        insertText = "cd ..", pack = MacroPresetPack.TERMINAL,
    ),
    MACRO_TERM_CTRL_C(
        "macro_term_ctrl_c", "Ctrl+C", "Send Ctrl+C",
        keyCode = KeyEvent.KEYCODE_C,
        forcedMetaState = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON,
        pack = MacroPresetPack.TERMINAL,
    ),
    MACRO_MD_BOLD(
        "macro_md_bold", "**", "Insert: **",
        insertText = "**", pack = MacroPresetPack.MARKDOWN,
    ),
    MACRO_MD_HEADING(
        "macro_md_heading", "##", "Insert: ## ",
        insertText = "## ", pack = MacroPresetPack.MARKDOWN,
    ),
    MACRO_MD_TASK(
        "macro_md_task", "- [ ]", "Insert: - [ ] ",
        insertText = "- [ ] ", pack = MacroPresetPack.MARKDOWN,
    ),
    MACRO_CODE_PIPE(
        "macro_code_pipe", "|", "Insert: |",
        insertText = "|", pack = MacroPresetPack.CODING,
    ),
    MACRO_CODE_BRACES(
        "macro_code_braces", "{}", "Insert: {}",
        insertText = "{}", pack = MacroPresetPack.CODING,
    ),
    MACRO_CODE_BRACKETS(
        "macro_code_brackets", "[]", "Insert: []",
        insertText = "[]", pack = MacroPresetPack.CODING,
    ),
    MACRO_CODE_ARROW(
        "macro_code_arrow", "=>", "Insert: =>",
        insertText = "=>", pack = MacroPresetPack.CODING,
    ),
    MACRO_CODE_NOT_EQUAL(
        "macro_code_not_equal", "!=", "Insert: !=",
        insertText = "!=", pack = MacroPresetPack.CODING,
    );

    /** Macro preset keys are opt-in and hidden until added. */
    val isVisibleByDefault: Boolean
        get() = pack == null

    companion object {
        fun fromId(id: String): FunctionKey? {
            return entries.firstOrNull { it.id == id }
        }

        fun keysOf(pack: MacroPresetPack): List<FunctionKey> {
            return entries.filter { it.pack == pack }
        }
    }
}

/**
 * A fully resolved key event to send to the editor: a [keyCode] plus the
 * [metaState] flags of the sticky modifiers active at dispatch time.
 * Kept as plain data so event construction can be unit tested on the JVM,
 * where constructing a real [KeyEvent] is not possible.
 */
data class FunctionKeyEventSpec(
    val keyCode: Int,
    val metaState: Int,
)

/**
 * Clipboard shortcuts triggered by Ctrl+X/C/V/A.
 */
enum class ClipboardShortcut {
    CUT,
    COPY,
    PASTE,
    SELECT_ALL;

    /**
     * The `android.R.id` action for
     * [android.view.inputmethod.InputConnection.performContextMenuAction].
     */
    val contextMenuActionId: Int
        get() = when (this) {
            CUT -> android.R.id.cut
            COPY -> android.R.id.copy
            PASTE -> android.R.id.paste
            SELECT_ALL -> android.R.id.selectAll
        }
}

object FunctionKeyEvents {
    /**
     * Resolves the key event for a function row [key] under the given
     * sticky [modifiers], or null for modifier keys themselves.
     */
    fun specFor(key: FunctionKey, modifiers: ModifierStates): FunctionKeyEventSpec? {
        val keyCode = key.keyCode ?: return null
        return FunctionKeyEventSpec(
            keyCode = keyCode,
            metaState = modifiers.metaState() or key.forcedMetaState,
        )
    }

    /**
     * Resolves the key event for a normal keyboard character typed while
     * sticky modifiers are active, or null if the character has no
     * corresponding hardware key code.
     */
    fun specForChar(char: Char, modifiers: ModifierStates): FunctionKeyEventSpec? {
        val keyCode = keyCodeForChar(char) ?: return null
        return FunctionKeyEventSpec(
            keyCode = keyCode,
            metaState = modifiers.metaState(),
        )
    }

    /**
     * Maps a character to its hardware key code. Shifted punctuation maps
     * to the unshifted key, as the shift state is carried by the meta
     * flags of the sticky modifiers.
     */
    fun keyCodeForChar(char: Char): Int? {
        return when (char) {
            in 'a'..'z' -> KeyEvent.KEYCODE_A + (char - 'a')
            in 'A'..'Z' -> KeyEvent.KEYCODE_A + (char - 'A')
            in '0'..'9' -> KeyEvent.KEYCODE_0 + (char - '0')
            ' ' -> KeyEvent.KEYCODE_SPACE
            '-', '_' -> KeyEvent.KEYCODE_MINUS
            '=', '+' -> KeyEvent.KEYCODE_EQUALS
            '[', '{' -> KeyEvent.KEYCODE_LEFT_BRACKET
            ']', '}' -> KeyEvent.KEYCODE_RIGHT_BRACKET
            '\\', '|' -> KeyEvent.KEYCODE_BACKSLASH
            ';', ':' -> KeyEvent.KEYCODE_SEMICOLON
            '\'', '"' -> KeyEvent.KEYCODE_APOSTROPHE
            ',', '<' -> KeyEvent.KEYCODE_COMMA
            '.', '>' -> KeyEvent.KEYCODE_PERIOD
            '/', '?' -> KeyEvent.KEYCODE_SLASH
            '`', '~' -> KeyEvent.KEYCODE_GRAVE
            else -> null
        }
    }

    /**
     * Returns the clipboard shortcut for [char] under the given sticky
     * [modifiers], or null if this is not a Ctrl+X/C/V/A combination.
     * Shift may additionally be active (e.g. Ctrl+Shift+V), Alt and Meta
     * must not be, so those combinations keep their key event meaning.
     */
    fun clipboardShortcutFor(char: Char, modifiers: ModifierStates): ClipboardShortcut? {
        if (!modifiers.ctrl.isActive || modifiers.alt.isActive || modifiers.meta.isActive) {
            return null
        }
        return when (char.lowercaseChar()) {
            'x' -> ClipboardShortcut.CUT
            'c' -> ClipboardShortcut.COPY
            'v' -> ClipboardShortcut.PASTE
            'a' -> ClipboardShortcut.SELECT_ALL
            else -> null
        }
    }
}

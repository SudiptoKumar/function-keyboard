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
import dev.patrickgold.jetpref.datastore.model.PreferenceSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A key which can be picked for one step of a custom macro.
 *
 * [name] is the stable value persisted in preferences, [label] is what the
 * editor dropdown and the step summary show, [keyCode] is the hardware key
 * code sent to the editor. Unknown names from a newer version are dropped
 * by [CustomMacros.sanitized] instead of failing deserialization.
 */
data class MacroStepKey(
    val name: String,
    val label: String,
    val keyCode: Int,
)

/**
 * The keys offered by the custom macro editor, in dropdown order:
 * letters, digits, F1-F12, then the editing/navigation keys.
 */
object MacroStepKeys {
    val all: List<MacroStepKey> = buildList {
        for (letter in 'A'..'Z') {
            add(MacroStepKey(letter.toString(), letter.toString(), KeyEvent.KEYCODE_A + (letter - 'A')))
        }
        for (digit in '0'..'9') {
            add(MacroStepKey(digit.toString(), digit.toString(), KeyEvent.KEYCODE_0 + (digit - '0')))
        }
        for (f in 1..12) {
            add(MacroStepKey("F$f", "F$f", KeyEvent.KEYCODE_F1 + (f - 1)))
        }
        add(MacroStepKey("Enter", "Enter", KeyEvent.KEYCODE_ENTER))
        add(MacroStepKey("Tab", "Tab", KeyEvent.KEYCODE_TAB))
        add(MacroStepKey("Esc", "Esc", KeyEvent.KEYCODE_ESCAPE))
        add(MacroStepKey("Space", "Space", KeyEvent.KEYCODE_SPACE))
        add(MacroStepKey("Backspace", "Backspace", KeyEvent.KEYCODE_DEL))
        add(MacroStepKey("Delete", "Delete", KeyEvent.KEYCODE_FORWARD_DEL))
        add(MacroStepKey("Home", "Home", KeyEvent.KEYCODE_MOVE_HOME))
        add(MacroStepKey("End", "End", KeyEvent.KEYCODE_MOVE_END))
        add(MacroStepKey("PgUp", "PgUp", KeyEvent.KEYCODE_PAGE_UP))
        add(MacroStepKey("PgDn", "PgDn", KeyEvent.KEYCODE_PAGE_DOWN))
        add(MacroStepKey("Insert", "Insert", KeyEvent.KEYCODE_INSERT))
        add(MacroStepKey("ArrowUp", "Arrow Up", KeyEvent.KEYCODE_DPAD_UP))
        add(MacroStepKey("ArrowDown", "Arrow Down", KeyEvent.KEYCODE_DPAD_DOWN))
        add(MacroStepKey("ArrowLeft", "Arrow Left", KeyEvent.KEYCODE_DPAD_LEFT))
        add(MacroStepKey("ArrowRight", "Arrow Right", KeyEvent.KEYCODE_DPAD_RIGHT))
    }

    private val byName: Map<String, MacroStepKey> = all.associateBy { it.name }

    fun fromName(name: String): MacroStepKey? = byName[name]
}

/**
 * One step of a custom macro: a [key] (see [MacroStepKeys]) sent with the
 * given [modifiers]. Modifier names are the [ModifierKey] enum names,
 * stored as plain strings so an unknown modifier from a newer version is
 * dropped by sanitizing instead of failing the whole preference.
 */
@Serializable
data class CustomMacroStep(
    val modifiers: List<String> = emptyList(),
    val key: String,
) {
    /** The known modifiers of this step, in Ctrl/Alt/Shift/Meta order. */
    fun modifierSet(): Set<ModifierKey> {
        return ModifierKey.entries.filter { it.name in modifiers }.toSet()
    }

    val stepKey: MacroStepKey?
        get() = MacroStepKeys.fromName(key)

    /** Human-readable step, e.g. "Ctrl+Shift+C" or "Enter". */
    fun displayText(): String {
        val modifierNames = modifierSet().map { modifier ->
            when (modifier) {
                ModifierKey.CTRL -> "Ctrl"
                ModifierKey.ALT -> "Alt"
                ModifierKey.SHIFT -> "Shift"
                ModifierKey.META -> "Meta"
            }
        }
        return (modifierNames + (stepKey?.label ?: key)).joinToString("+")
    }

    fun sanitized(): CustomMacroStep? {
        if (stepKey == null) return null
        return copy(modifiers = modifierSet().map { it.name })
    }

    companion object {
        fun of(modifiers: Set<ModifierKey>, key: MacroStepKey): CustomMacroStep {
            return CustomMacroStep(
                modifiers = ModifierKey.entries.filter { it in modifiers }.map { it.name },
                key = key.name,
            )
        }
    }
}

/**
 * A user-created macro shown as a key in the function row.
 *
 * A macro either inserts [insertText] verbatim or sends [steps] as key
 * events in sequence; if [insertText] is set, [steps] is ignored (the
 * editor offers one or the other). [enabled] macros appear in the
 * function row after the arranged keys, in creation order.
 */
@Serializable
data class CustomMacro(
    val id: String,
    val label: String,
    val insertText: String? = null,
    val steps: List<CustomMacroStep> = emptyList(),
    val enabled: Boolean = true,
) {
    val isInsertText: Boolean
        get() = !insertText.isNullOrEmpty()

    /** One-line summary for the editor list, e.g. "Insert: git status". */
    fun summaryText(): String {
        return if (isInsertText) {
            "Insert: ${insertText!!.replace("\n", "\\n")}"
        } else {
            steps.joinToString(" → ") { it.displayText() }
        }
    }

    /**
     * The ordered actions dispatching this macro performs. Pure data so
     * the dispatch logic can be unit tested without an editor; the IME
     * controller executes the plan.
     */
    fun dispatchPlan(): List<MacroAction> {
        if (isInsertText) {
            return listOf(MacroAction.InsertText(insertText!!))
        }
        return steps.mapNotNull { step ->
            val stepKey = step.stepKey ?: return@mapNotNull null
            val modifiers = step.modifierSet()
            val states = ModifierStates(
                ctrl = if (ModifierKey.CTRL in modifiers) ModifierState.ONE_SHOT else ModifierState.OFF,
                alt = if (ModifierKey.ALT in modifiers) ModifierState.ONE_SHOT else ModifierState.OFF,
                shift = if (ModifierKey.SHIFT in modifiers) ModifierState.ONE_SHOT else ModifierState.OFF,
                meta = if (ModifierKey.META in modifiers) ModifierState.ONE_SHOT else ModifierState.OFF,
            )
            MacroAction.KeyEvent(
                spec = FunctionKeyEventSpec(
                    keyCode = stepKey.keyCode,
                    metaState = states.metaState(),
                ),
                // Ctrl+X/C/V/A steps go through the editor context menu
                // actions in normal editors, exactly like the same
                // combination typed with the sticky Ctrl modifier, as a
                // raw key event alone does not copy/paste there.
                clipboardShortcut = stepKey.name.singleOrNull()?.let { char ->
                    FunctionKeyEvents.clipboardShortcutFor(char, states)
                },
            )
        }
    }

    fun sanitized(): CustomMacro? {
        val cleanLabel = label.trim().take(CustomMacros.MAX_LABEL_LENGTH)
        if (id.isBlank() || cleanLabel.isEmpty()) return null
        val cleanInsertText = insertText
            ?.take(CustomMacros.MAX_INSERT_TEXT_LENGTH)
            ?.takeIf { it.isNotEmpty() }
        val cleanSteps = if (cleanInsertText != null) {
            emptyList()
        } else {
            steps.mapNotNull { it.sanitized() }.take(CustomMacros.MAX_STEPS)
        }
        if (cleanInsertText == null && cleanSteps.isEmpty()) return null
        return copy(label = cleanLabel, insertText = cleanInsertText, steps = cleanSteps)
    }
}

/** One action of a [CustomMacro.dispatchPlan]. */
sealed interface MacroAction {
    data class InsertText(val text: String) : MacroAction

    data class KeyEvent(
        val spec: FunctionKeyEventSpec,
        val clipboardShortcut: ClipboardShortcut? = null,
    ) : MacroAction
}

/** Why a macro cannot be saved; the editor maps these to messages. */
enum class CustomMacroError {
    LABEL_EMPTY,
    LABEL_TOO_LONG,
    INSERT_TEXT_TOO_LONG,
    NO_ACTION,
    TOO_MANY_STEPS,
    UNKNOWN_KEY,
    TOO_MANY_MACROS,
}

/**
 * All custom macros, persisted as one JSON string preference.
 */
@Serializable
data class CustomMacros(
    val macros: List<CustomMacro> = emptyList(),
) {
    /**
     * Drops macros/steps which cannot be shown or dispatched (blank or
     * duplicate ids, empty labels, unknown keys, no action) and enforces
     * the caps, so a corrupt or future-version value never crashes the
     * keyboard or the editor.
     */
    fun sanitized(): CustomMacros {
        val seenIds = mutableSetOf<String>()
        return CustomMacros(
            macros = macros
                .mapNotNull { it.sanitized() }
                .filter { seenIds.add(it.id) }
                .take(MAX_MACROS),
        )
    }

    /** Enabled macros in creation order, as appended to the function row. */
    fun enabledMacros(): List<CustomMacro> {
        return sanitized().macros.filter { it.enabled }
    }

    fun withEnabled(id: String, enabled: Boolean): CustomMacros {
        return CustomMacros(
            macros = sanitized().macros.map { macro ->
                if (macro.id == id) macro.copy(enabled = enabled) else macro
            },
        )
    }

    fun without(id: String): CustomMacros {
        return CustomMacros(macros = sanitized().macros.filter { it.id != id })
    }

    /**
     * Adds [macro], or replaces the existing macro with the same id in
     * place (editing keeps its position in the row).
     */
    fun withSaved(macro: CustomMacro): CustomMacros {
        val current = sanitized().macros
        return CustomMacros(
            macros = if (current.any { it.id == macro.id }) {
                current.map { if (it.id == macro.id) macro else it }
            } else {
                current + macro
            },
        ).sanitized()
    }

    /**
     * Validates [macro] as it would be saved into this collection, or
     * returns null if it can be saved. Editing an existing macro (same
     * id) never counts against the macro cap.
     */
    fun validate(macro: CustomMacro): CustomMacroError? {
        val label = macro.label.trim()
        return when {
            label.isEmpty() -> CustomMacroError.LABEL_EMPTY
            label.length > MAX_LABEL_LENGTH -> CustomMacroError.LABEL_TOO_LONG
            (macro.insertText?.length ?: 0) > MAX_INSERT_TEXT_LENGTH ->
                CustomMacroError.INSERT_TEXT_TOO_LONG
            macro.insertText.isNullOrEmpty() && macro.steps.isEmpty() ->
                CustomMacroError.NO_ACTION
            macro.steps.size > MAX_STEPS -> CustomMacroError.TOO_MANY_STEPS
            macro.steps.any { it.stepKey == null } -> CustomMacroError.UNKNOWN_KEY
            sanitized().macros.none { it.id == macro.id } &&
                sanitized().macros.size >= MAX_MACROS ->
                CustomMacroError.TOO_MANY_MACROS
            else -> null
        }
    }

    companion object {
        const val MAX_LABEL_LENGTH = 24
        const val MAX_INSERT_TEXT_LENGTH = 500
        const val MAX_STEPS = 8
        const val MAX_MACROS = 50

        val Empty = CustomMacros()
    }

    object Serializer : PreferenceSerializer<CustomMacros> {
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        override fun serialize(value: CustomMacros): String {
            return json.encodeToString(value.sanitized())
        }

        override fun deserialize(value: String): CustomMacros {
            // A corrupt value must never take the keyboard down with it.
            return runCatching {
                json.decodeFromString<CustomMacros>(value).sanitized()
            }.getOrDefault(Empty)
        }
    }
}

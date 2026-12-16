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

package io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction

import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeActions
import io.github.sudiptokumar.functionkeyboard.ime.text.gestures.SwipeAction
import org.k3lp.lib.text.K3Descriptor
import org.k3lp.lib.text.K3StringOrDescriptor
import org.k3lp.lib.text.asK3String

/**
 * Pure mapping logic for the two configurable key long-press gestures:
 *
 * 1. Long-pressing the `v`/`V` key pastes from the clipboard
 *    (pref `gestures__v_key_long_press_paste`, default on). While enabled this
 *    takes precedence over any extended long-press popup characters a layout
 *    defines for the `v` key; while disabled the old popup behaviour applies.
 *    A normal tap still types `v`/`V`.
 * 2. Long-pressing the space bar runs a configurable action
 *    (pref `gestures__space_bar_long_press`, default: keyboard picker).
 *    A normal tap still types a space.
 *
 * The actual touch handling lives in [PointerTracker]; this file only decides
 * what a long press means so it can be unit tested without Android/Compose.
 */

/** Default for pref `gestures__v_key_long_press_paste`. */
const val DEFAULT_V_KEY_LONG_PRESS_PASTE = true

/** Default for pref `gestures__space_bar_long_press`: the keyboard (IME) picker. */
val DEFAULT_SPACE_BAR_LONG_PRESS_ACTION = SwipeAction.SHOW_INPUT_METHOD_PICKER

/**
 * The actions offered for the space bar long press in Gestures settings, in
 * display order. This is intentionally a curated subset of [SwipeAction].
 */
val SpaceBarLongPressChoices: List<SwipeAction> = listOf(
    SwipeAction.SWITCH_TO_NEXT_SUBTYPE, // switch language
    SwipeAction.SHOW_INPUT_METHOD_PICKER, // keyboard picker
    SwipeAction.SWITCH_TO_CLIPBOARD_CONTEXT, // clipboard panel
    SwipeAction.SWITCH_TO_MEDIA_CONTEXT, // emoji panel
    SwipeAction.VOICE_INPUT, // voice input
    SwipeAction.OPEN_SETTINGS, // open settings
    SwipeAction.TOGGLE_FUNCTION_ROW, // toggle function row
    SwipeAction.NO_ACTION, // no action
)

enum class LongPressGesture {
    /** No special long-press gesture; normal key behaviour (incl. popups). */
    NONE,

    /** Paste from the clipboard (long-press `v`/`V`). */
    PASTE,

    /** Run the configured space bar long-press action. */
    SPACE_BAR_ACTION,
}

private val PasteKeyOutputs = setOf("v".asK3String(), "V".asK3String())
private val SpaceBarOutput = " ".asK3String()

/** True if [output] is the `v` or `V` key (shift/caps layer included). */
fun isPasteLongPressKey(output: K3StringOrDescriptor?): Boolean {
    return output != null && output in PasteKeyOutputs
}

/** True if [output] is the (ASCII) space bar key. */
fun isSpaceBarKey(output: K3StringOrDescriptor?): Boolean {
    return output == SpaceBarOutput
}

/**
 * Decides which long-press gesture, if any, applies to a key with [output].
 *
 * Paste wins over the space bar action (the outputs are disjoint in practice,
 * but the precedence is fixed here). A space bar action of
 * [SwipeAction.NO_ACTION] resolves to [LongPressGesture.NONE] so no long-press
 * timer is started at all.
 */
fun resolveLongPressGesture(
    output: K3StringOrDescriptor?,
    vKeyLongPressPasteEnabled: Boolean,
    spaceBarLongPressAction: SwipeAction,
): LongPressGesture {
    return when {
        vKeyLongPressPasteEnabled && isPasteLongPressKey(output) -> LongPressGesture.PASTE
        isSpaceBarKey(output) && spaceBarLongPressAction != SwipeAction.NO_ACTION ->
            LongPressGesture.SPACE_BAR_ACTION
        else -> LongPressGesture.NONE
    }
}

/**
 * Maps a space bar long-press [SwipeAction] to the existing [ImeActions]
 * descriptor that performs it, reusing the same dispatch as the fn key and
 * smartbar actions.
 *
 * Returns null for actions that are not dispatched as a descriptor:
 * [SwipeAction.TOGGLE_FUNCTION_ROW] flips the `gestures__function_row_visible`
 * pref flag instead (see PointerTracker), [SwipeAction.NO_ACTION] does
 * nothing, and any legacy value outside [SpaceBarLongPressChoices] (selectable
 * before this choice list was curated) is treated as no action until the user
 * picks a new one in Gestures settings.
 */
fun SwipeAction.toSpaceBarLongPressDescriptor(): K3Descriptor? {
    return when (this) {
        SwipeAction.SWITCH_TO_NEXT_SUBTYPE -> ImeActions.SwitchToNextSubtype
        SwipeAction.SHOW_INPUT_METHOD_PICKER -> ImeActions.ShowInputMethodPicker
        SwipeAction.SWITCH_TO_CLIPBOARD_CONTEXT -> ImeActions.ShowClipboardPanel
        SwipeAction.SWITCH_TO_MEDIA_CONTEXT -> ImeActions.ShowMediaPanel
        SwipeAction.VOICE_INPUT -> ImeActions.ExternalVoiceInput
        SwipeAction.OPEN_SETTINGS -> ImeActions.Settings
        else -> null
    }
}

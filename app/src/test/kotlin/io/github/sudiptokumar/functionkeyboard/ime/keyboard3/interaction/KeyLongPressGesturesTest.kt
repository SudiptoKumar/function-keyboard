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
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.k3lp.lib.text.asK3String

class KeyLongPressGesturesTest : FunSpec({

    context("pref defaults") {
        test("v key long-press paste is on by default") {
            DEFAULT_V_KEY_LONG_PRESS_PASTE shouldBe true
        }

        test("space bar long press defaults to the keyboard picker") {
            DEFAULT_SPACE_BAR_LONG_PRESS_ACTION shouldBe SwipeAction.SHOW_INPUT_METHOD_PICKER
        }

        test("default space bar action is one of the offered choices") {
            (DEFAULT_SPACE_BAR_LONG_PRESS_ACTION in SpaceBarLongPressChoices) shouldBe true
        }
    }

    context("space bar long-press choices") {
        test("offers exactly the eight configured choices in order") {
            SpaceBarLongPressChoices shouldBe listOf(
                SwipeAction.SWITCH_TO_NEXT_SUBTYPE,
                SwipeAction.SHOW_INPUT_METHOD_PICKER,
                SwipeAction.SWITCH_TO_CLIPBOARD_CONTEXT,
                SwipeAction.SWITCH_TO_MEDIA_CONTEXT,
                SwipeAction.VOICE_INPUT,
                SwipeAction.OPEN_SETTINGS,
                SwipeAction.TOGGLE_FUNCTION_ROW,
                SwipeAction.NO_ACTION,
            )
        }

        test("every choice except toggle-function-row and no-action maps to a descriptor") {
            for (choice in SpaceBarLongPressChoices) {
                val descriptor = choice.toSpaceBarLongPressDescriptor()
                when (choice) {
                    SwipeAction.TOGGLE_FUNCTION_ROW,
                    SwipeAction.NO_ACTION -> descriptor shouldBe null
                    else -> (descriptor != null) shouldBe true
                }
            }
        }

        test("choices map to the existing IME actions") {
            SwipeAction.SWITCH_TO_NEXT_SUBTYPE.toSpaceBarLongPressDescriptor() shouldBe
                ImeActions.SwitchToNextSubtype
            SwipeAction.SHOW_INPUT_METHOD_PICKER.toSpaceBarLongPressDescriptor() shouldBe
                ImeActions.ShowInputMethodPicker
            SwipeAction.SWITCH_TO_CLIPBOARD_CONTEXT.toSpaceBarLongPressDescriptor() shouldBe
                ImeActions.ShowClipboardPanel
            SwipeAction.SWITCH_TO_MEDIA_CONTEXT.toSpaceBarLongPressDescriptor() shouldBe
                ImeActions.ShowMediaPanel
            SwipeAction.VOICE_INPUT.toSpaceBarLongPressDescriptor() shouldBe
                ImeActions.ExternalVoiceInput
            SwipeAction.OPEN_SETTINGS.toSpaceBarLongPressDescriptor() shouldBe
                ImeActions.Settings
        }

        test("legacy values outside the choice list map to no descriptor") {
            SwipeAction.DELETE_WORD.toSpaceBarLongPressDescriptor() shouldBe null
            SwipeAction.HIDE_KEYBOARD.toSpaceBarLongPressDescriptor() shouldBe null
            SwipeAction.SHIFT.toSpaceBarLongPressDescriptor() shouldBe null
        }
    }

    context("resolveLongPressGesture") {
        test("v and V paste when the toggle is on") {
            resolveLongPressGesture(
                output = "v".asK3String(),
                vKeyLongPressPasteEnabled = true,
                spaceBarLongPressAction = SwipeAction.SHOW_INPUT_METHOD_PICKER,
            ) shouldBe LongPressGesture.PASTE
            resolveLongPressGesture(
                output = "V".asK3String(),
                vKeyLongPressPasteEnabled = true,
                spaceBarLongPressAction = SwipeAction.SHOW_INPUT_METHOD_PICKER,
            ) shouldBe LongPressGesture.PASTE
        }

        test("v falls back to normal behaviour when the toggle is off") {
            resolveLongPressGesture(
                output = "v".asK3String(),
                vKeyLongPressPasteEnabled = false,
                spaceBarLongPressAction = SwipeAction.SHOW_INPUT_METHOD_PICKER,
            ) shouldBe LongPressGesture.NONE
        }

        test("space bar runs the configured action") {
            resolveLongPressGesture(
                output = " ".asK3String(),
                vKeyLongPressPasteEnabled = true,
                spaceBarLongPressAction = SwipeAction.SHOW_INPUT_METHOD_PICKER,
            ) shouldBe LongPressGesture.SPACE_BAR_ACTION
            resolveLongPressGesture(
                output = " ".asK3String(),
                vKeyLongPressPasteEnabled = false,
                spaceBarLongPressAction = SwipeAction.TOGGLE_FUNCTION_ROW,
            ) shouldBe LongPressGesture.SPACE_BAR_ACTION
        }

        test("space bar with no action starts no gesture") {
            resolveLongPressGesture(
                output = " ".asK3String(),
                vKeyLongPressPasteEnabled = true,
                spaceBarLongPressAction = SwipeAction.NO_ACTION,
            ) shouldBe LongPressGesture.NONE
        }

        test("other keys and descriptor outputs have no gesture") {
            resolveLongPressGesture(
                output = "b".asK3String(),
                vKeyLongPressPasteEnabled = true,
                spaceBarLongPressAction = SwipeAction.SHOW_INPUT_METHOD_PICKER,
            ) shouldBe LongPressGesture.NONE
            resolveLongPressGesture(
                output = ImeActions.ClipboardPaste,
                vKeyLongPressPasteEnabled = true,
                spaceBarLongPressAction = SwipeAction.SHOW_INPUT_METHOD_PICKER,
            ) shouldBe LongPressGesture.NONE
            resolveLongPressGesture(
                output = null,
                vKeyLongPressPasteEnabled = true,
                spaceBarLongPressAction = SwipeAction.SHOW_INPUT_METHOD_PICKER,
            ) shouldBe LongPressGesture.NONE
        }
    }

    context("key identification") {
        test("only v and V are paste keys") {
            isPasteLongPressKey("v".asK3String()) shouldBe true
            isPasteLongPressKey("V".asK3String()) shouldBe true
            isPasteLongPressKey("b".asK3String()) shouldBe false
            isPasteLongPressKey(" ".asK3String()) shouldBe false
            isPasteLongPressKey(null) shouldBe false
        }

        test("only the ASCII space is the space bar") {
            isSpaceBarKey(" ".asK3String()) shouldBe true
            isSpaceBarKey("v".asK3String()) shouldBe false
            isSpaceBarKey(null) shouldBe false
        }
    }
})

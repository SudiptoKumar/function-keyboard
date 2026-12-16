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
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class StickyModifiersTest : FunSpec({
    context("modifier state machine") {
        test("tap arms one-shot, slow second tap turns off") {
            val tracker = StickyModifierTracker()
            tracker.onTap(ModifierKey.CTRL, nowMs = 0, doubleTapTimeoutMs = 300)
            tracker.states.ctrl shouldBe ModifierState.ONE_SHOT
            tracker.onTap(ModifierKey.CTRL, nowMs = 1_000, doubleTapTimeoutMs = 300)
            tracker.states.ctrl shouldBe ModifierState.OFF
        }

        test("double-tap locks, next tap turns off") {
            val tracker = StickyModifierTracker()
            tracker.onTap(ModifierKey.ALT, nowMs = 0, doubleTapTimeoutMs = 300)
            tracker.onTap(ModifierKey.ALT, nowMs = 200, doubleTapTimeoutMs = 300)
            tracker.states.alt shouldBe ModifierState.LOCKED
            tracker.onTap(ModifierKey.ALT, nowMs = 400, doubleTapTimeoutMs = 300)
            tracker.states.alt shouldBe ModifierState.OFF
        }

        test("double-tap at the timeout boundary locks, after it does not") {
            val atBoundary = StickyModifierTracker()
            atBoundary.onTap(ModifierKey.META, nowMs = 0, doubleTapTimeoutMs = 300)
            atBoundary.onTap(ModifierKey.META, nowMs = 300, doubleTapTimeoutMs = 300)
            atBoundary.states.meta shouldBe ModifierState.LOCKED

            val afterBoundary = StickyModifierTracker()
            afterBoundary.onTap(ModifierKey.META, nowMs = 0, doubleTapTimeoutMs = 300)
            afterBoundary.onTap(ModifierKey.META, nowMs = 301, doubleTapTimeoutMs = 300)
            afterBoundary.states.meta shouldBe ModifierState.OFF
        }

        test("one-shot is consumed by use, locked is not") {
            val tracker = StickyModifierTracker()
            tracker.onTap(ModifierKey.CTRL, nowMs = 0, doubleTapTimeoutMs = 300)
            tracker.onTap(ModifierKey.SHIFT, nowMs = 0, doubleTapTimeoutMs = 300)
            tracker.onTap(ModifierKey.SHIFT, nowMs = 100, doubleTapTimeoutMs = 300)
            tracker.consumeOneShots()
            tracker.states.ctrl shouldBe ModifierState.OFF
            tracker.states.shift shouldBe ModifierState.LOCKED
            tracker.consumeOneShots()
            tracker.states.shift shouldBe ModifierState.LOCKED
        }

        test("quick re-tap after consumption arms one-shot instead of locking") {
            val tracker = StickyModifierTracker()
            tracker.onTap(ModifierKey.CTRL, nowMs = 0, doubleTapTimeoutMs = 300)
            tracker.consumeOneShots()
            tracker.onTap(ModifierKey.CTRL, nowMs = 100, doubleTapTimeoutMs = 300)
            tracker.states.ctrl shouldBe ModifierState.ONE_SHOT
        }

        test("tapping one modifier does not affect the others") {
            val tracker = StickyModifierTracker()
            tracker.onTap(ModifierKey.CTRL, nowMs = 0, doubleTapTimeoutMs = 300)
            tracker.onTap(ModifierKey.ALT, nowMs = 100, doubleTapTimeoutMs = 300)
            tracker.states.ctrl shouldBe ModifierState.ONE_SHOT
            tracker.states.alt shouldBe ModifierState.ONE_SHOT
            tracker.states.shift shouldBe ModifierState.OFF
            tracker.states.meta shouldBe ModifierState.OFF
        }

        test("clear turns everything off") {
            val tracker = StickyModifierTracker()
            tracker.onTap(ModifierKey.CTRL, nowMs = 0, doubleTapTimeoutMs = 300)
            tracker.onTap(ModifierKey.CTRL, nowMs = 100, doubleTapTimeoutMs = 300)
            tracker.onTap(ModifierKey.ALT, nowMs = 100, doubleTapTimeoutMs = 300)
            tracker.clear()
            tracker.states shouldBe ModifierStates.None
            tracker.states.isAnyActive shouldBe false
        }

        test("shift alone is not a non-shift modifier") {
            ModifierStates(shift = ModifierState.ONE_SHOT).hasNonShiftActive shouldBe false
            ModifierStates(ctrl = ModifierState.ONE_SHOT).hasNonShiftActive shouldBe true
            ModifierStates(alt = ModifierState.LOCKED).hasNonShiftActive shouldBe true
            ModifierStates(meta = ModifierState.ONE_SHOT).hasNonShiftActive shouldBe true
        }
    }

    context("meta state flags") {
        test("no modifiers means no flags") {
            ModifierStates.None.metaState() shouldBe 0
        }

        test("each modifier sets its generic and left flags") {
            ModifierStates(ctrl = ModifierState.ONE_SHOT).metaState() shouldBe
                (KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
            ModifierStates(alt = ModifierState.LOCKED).metaState() shouldBe
                (KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON)
            ModifierStates(shift = ModifierState.ONE_SHOT).metaState() shouldBe
                (KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
            ModifierStates(meta = ModifierState.ONE_SHOT).metaState() shouldBe
                (KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON)
        }

        test("combinations combine flags") {
            val states = ModifierStates(
                ctrl = ModifierState.LOCKED,
                alt = ModifierState.ONE_SHOT,
                shift = ModifierState.ONE_SHOT,
                meta = ModifierState.OFF,
            )
            states.metaState() shouldBe (
                KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or
                    KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON or
                    KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
                )
        }
    }

    context("function key event construction") {
        test("default order matches the specification") {
            FunctionRowArrangement.Default.visibleKeys().map { it.label } shouldBe listOf(
                "Esc", "Tab", "Ctrl", "Alt", "Shift", "Meta",
                "←", "↑", "↓", "→", "Home", "End", "PgUp", "PgDn", "Ins", "Del",
                "F1", "F2", "F3", "F4", "F5", "F6",
                "F7", "F8", "F9", "F10", "F11", "F12",
            )
        }

        test("function keys map to their hardware key codes") {
            FunctionKey.ESC.keyCode shouldBe KeyEvent.KEYCODE_ESCAPE
            FunctionKey.TAB.keyCode shouldBe KeyEvent.KEYCODE_TAB
            FunctionKey.ARROW_LEFT.keyCode shouldBe KeyEvent.KEYCODE_DPAD_LEFT
            FunctionKey.ARROW_UP.keyCode shouldBe KeyEvent.KEYCODE_DPAD_UP
            FunctionKey.ARROW_DOWN.keyCode shouldBe KeyEvent.KEYCODE_DPAD_DOWN
            FunctionKey.ARROW_RIGHT.keyCode shouldBe KeyEvent.KEYCODE_DPAD_RIGHT
            FunctionKey.HOME.keyCode shouldBe KeyEvent.KEYCODE_MOVE_HOME
            FunctionKey.END.keyCode shouldBe KeyEvent.KEYCODE_MOVE_END
            FunctionKey.PAGE_UP.keyCode shouldBe KeyEvent.KEYCODE_PAGE_UP
            FunctionKey.PAGE_DOWN.keyCode shouldBe KeyEvent.KEYCODE_PAGE_DOWN
            FunctionKey.INSERT.keyCode shouldBe KeyEvent.KEYCODE_INSERT
            FunctionKey.DELETE.keyCode shouldBe KeyEvent.KEYCODE_FORWARD_DEL
            FunctionKey.F1.keyCode shouldBe KeyEvent.KEYCODE_F1
            FunctionKey.F12.keyCode shouldBe KeyEvent.KEYCODE_F12
        }

        test("modifier keys produce no key event spec") {
            FunctionKeyEvents.specFor(FunctionKey.CTRL, ModifierStates.None) shouldBe null
            FunctionKeyEvents.specFor(FunctionKey.ALT, ModifierStates.None) shouldBe null
            FunctionKeyEvents.specFor(FunctionKey.SHIFT, ModifierStates.None) shouldBe null
            FunctionKeyEvents.specFor(FunctionKey.META, ModifierStates.None) shouldBe null
        }

        test("spec carries the active modifier meta flags") {
            val spec = FunctionKeyEvents.specFor(
                FunctionKey.TAB,
                ModifierStates(shift = ModifierState.ONE_SHOT),
            )
            spec shouldBe FunctionKeyEventSpec(
                keyCode = KeyEvent.KEYCODE_TAB,
                metaState = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON,
            )
        }

        test("letters and digits map to hardware key codes") {
            FunctionKeyEvents.keyCodeForChar('a') shouldBe KeyEvent.KEYCODE_A
            FunctionKeyEvents.keyCodeForChar('C') shouldBe KeyEvent.KEYCODE_C
            FunctionKeyEvents.keyCodeForChar('z') shouldBe KeyEvent.KEYCODE_Z
            FunctionKeyEvents.keyCodeForChar('0') shouldBe KeyEvent.KEYCODE_0
            FunctionKeyEvents.keyCodeForChar('9') shouldBe KeyEvent.KEYCODE_9
            FunctionKeyEvents.keyCodeForChar(' ') shouldBe KeyEvent.KEYCODE_SPACE
            FunctionKeyEvents.keyCodeForChar('/') shouldBe KeyEvent.KEYCODE_SLASH
            FunctionKeyEvents.keyCodeForChar('?') shouldBe KeyEvent.KEYCODE_SLASH
            FunctionKeyEvents.keyCodeForChar('é') shouldBe null
        }

        test("ctrl letter spec combines key code and meta flags") {
            val spec = FunctionKeyEvents.specForChar(
                'c',
                ModifierStates(ctrl = ModifierState.ONE_SHOT),
            )
            spec shouldBe FunctionKeyEventSpec(
                keyCode = KeyEvent.KEYCODE_C,
                metaState = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON,
            )
        }
    }

    context("clipboard shortcuts") {
        val ctrl = ModifierStates(ctrl = ModifierState.ONE_SHOT)

        test("ctrl x/c/v/a map to clipboard shortcuts") {
            FunctionKeyEvents.clipboardShortcutFor('x', ctrl) shouldBe ClipboardShortcut.CUT
            FunctionKeyEvents.clipboardShortcutFor('c', ctrl) shouldBe ClipboardShortcut.COPY
            FunctionKeyEvents.clipboardShortcutFor('v', ctrl) shouldBe ClipboardShortcut.PASTE
            FunctionKeyEvents.clipboardShortcutFor('a', ctrl) shouldBe ClipboardShortcut.SELECT_ALL
            FunctionKeyEvents.clipboardShortcutFor('C', ctrl) shouldBe ClipboardShortcut.COPY
        }

        test("ctrl shift v is still paste") {
            val ctrlShift = ModifierStates(
                ctrl = ModifierState.ONE_SHOT,
                shift = ModifierState.ONE_SHOT,
            )
            FunctionKeyEvents.clipboardShortcutFor('v', ctrlShift) shouldBe ClipboardShortcut.PASTE
        }

        test("alt or meta combinations are not clipboard shortcuts") {
            val ctrlAlt = ModifierStates(
                ctrl = ModifierState.ONE_SHOT,
                alt = ModifierState.ONE_SHOT,
            )
            val ctrlMeta = ModifierStates(
                ctrl = ModifierState.ONE_SHOT,
                meta = ModifierState.ONE_SHOT,
            )
            FunctionKeyEvents.clipboardShortcutFor('c', ctrlAlt) shouldBe null
            FunctionKeyEvents.clipboardShortcutFor('c', ctrlMeta) shouldBe null
        }

        test("without ctrl there is no clipboard shortcut") {
            FunctionKeyEvents.clipboardShortcutFor('c', ModifierStates.None) shouldBe null
            FunctionKeyEvents.clipboardShortcutFor(
                'c',
                ModifierStates(shift = ModifierState.ONE_SHOT),
            ) shouldBe null
            FunctionKeyEvents.clipboardShortcutFor('z', ctrl) shouldBe null
        }

        test("shortcuts map to context menu action ids") {
            ClipboardShortcut.CUT.contextMenuActionId shouldBe android.R.id.cut
            ClipboardShortcut.COPY.contextMenuActionId shouldBe android.R.id.copy
            ClipboardShortcut.PASTE.contextMenuActionId shouldBe android.R.id.paste
            ClipboardShortcut.SELECT_ALL.contextMenuActionId shouldBe android.R.id.selectAll
        }
    }
})

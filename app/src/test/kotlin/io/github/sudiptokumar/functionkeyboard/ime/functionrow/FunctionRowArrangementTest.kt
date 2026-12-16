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

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class FunctionRowArrangementTest : FunSpec({
    context("default arrangement") {
        test("contains every key exactly once in default order") {
            val arrangement = FunctionRowArrangement.Default
            arrangement.entries.map { it.id } shouldBe FunctionKey.entries.map { it.id }
            // Regular keys are visible, macro preset keys are opt-in.
            arrangement.visibleKeys() shouldBe
                FunctionKey.entries.filter { it.isVisibleByDefault }
            arrangement.entries
                .filter { it.key?.pack != null }
                .all { !it.visible } shouldBe true
        }
    }

    context("macro preset packs") {
        test("adding a pack shows exactly its keys, removing hides them") {
            val added = FunctionRowArrangement.Default
                .withPackVisibility(MacroPresetPack.GIT, visible = true)
            added.isPackVisible(MacroPresetPack.GIT) shouldBe true
            added.isPackVisible(MacroPresetPack.TERMINAL) shouldBe false
            added.visibleKeys().containsAll(FunctionKey.keysOf(MacroPresetPack.GIT)) shouldBe true
            val removed = added.withPackVisibility(MacroPresetPack.GIT, visible = false)
            removed shouldBe FunctionRowArrangement.Default
        }

        test("macro keys insert text, Ctrl+C is a combo key event") {
            FunctionKey.MACRO_GIT_STATUS.insertText shouldBe "git status"
            FunctionKey.MACRO_GIT_COMMIT.insertText shouldBe "git commit -m \"\""
            FunctionKey.MACRO_TERM_CTRL_C.insertText shouldBe null
            val spec = FunctionKeyEvents.specFor(
                FunctionKey.MACRO_TERM_CTRL_C,
                ModifierStates.None,
            )
            spec?.keyCode shouldBe android.view.KeyEvent.KEYCODE_C
            (spec!!.metaState and android.view.KeyEvent.META_CTRL_ON) shouldBe
                android.view.KeyEvent.META_CTRL_ON
        }
    }

    context("sanitized") {
        test("drops unknown ids and duplicates, appends missing keys with default visibility") {
            val arrangement = FunctionRowArrangement(
                entries = listOf(
                    FunctionRowArrangement.Entry(id = "f5", visible = false),
                    FunctionRowArrangement.Entry(id = "unknown_key", visible = true),
                    FunctionRowArrangement.Entry(id = "f5", visible = true),
                    FunctionRowArrangement.Entry(id = "esc", visible = true),
                ),
            ).sanitized()
            arrangement.entries.first() shouldBe
                FunctionRowArrangement.Entry(id = "f5", visible = false)
            arrangement.entries[1] shouldBe
                FunctionRowArrangement.Entry(id = "esc", visible = true)
            arrangement.entries.map { it.id }.toSet() shouldBe
                FunctionKey.entries.map { it.id }.toSet()
            arrangement.entries.size shouldBe FunctionKey.entries.size
            arrangement.visibleKeys().contains(FunctionKey.F5) shouldBe false
        }

        test("empty arrangement sanitizes to the default") {
            FunctionRowArrangement(emptyList()).sanitized() shouldBe
                FunctionRowArrangement.Default
        }
    }

    context("visibility") {
        test("hiding and showing a key keeps its position") {
            val hidden = FunctionRowArrangement.Default
                .withVisibility(FunctionKey.F12, visible = false)
            hidden.visibleKeys().contains(FunctionKey.F12) shouldBe false
            hidden.entries.indexOfFirst { it.id == "f12" } shouldBe
                FunctionRowArrangement.Default.entries.indexOfFirst { it.id == "f12" }
            val shown = hidden.withVisibility(FunctionKey.F12, visible = true)
            shown shouldBe FunctionRowArrangement.Default
        }
    }

    context("moved") {
        test("moves an entry up and down") {
            val movedDown = FunctionRowArrangement.Default.moved(0, 1)
            movedDown.entries[0].id shouldBe "tab"
            movedDown.entries[1].id shouldBe "esc"
            movedDown.moved(1, -1) shouldBe FunctionRowArrangement.Default
        }

        test("out-of-range moves are no-ops") {
            FunctionRowArrangement.Default.moved(0, -1) shouldBe
                FunctionRowArrangement.Default
            FunctionRowArrangement.Default.moved(
                FunctionKey.entries.lastIndex,
                1,
            ) shouldBe FunctionRowArrangement.Default
        }
    }

    context("serializer") {
        test("round-trips a customized arrangement") {
            val arrangement = FunctionRowArrangement.Default
                .moved(0, 2)
                .withVisibility(FunctionKey.META, visible = false)
            val serialized = FunctionRowArrangement.Serializer.serialize(arrangement)
            FunctionRowArrangement.Serializer.deserialize(serialized) shouldBe arrangement
        }

        test("deserializing unknown ids sanitizes instead of failing") {
            val serialized = """{"entries":[{"id":"esc","visible":true},""" +
                """{"id":"future_key","visible":true}]}"""
            val arrangement = FunctionRowArrangement.Serializer.deserialize(serialized)
            arrangement.entries.first().id shouldBe "esc"
            arrangement.entries.size shouldBe FunctionKey.entries.size
        }
    }
})

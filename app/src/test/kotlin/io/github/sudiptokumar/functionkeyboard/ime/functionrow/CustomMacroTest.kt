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

class CustomMacroTest : FunSpec({
    val insertMacro = CustomMacro(
        id = "m1",
        label = "status",
        insertText = "git status",
    )
    val stepsMacro = CustomMacro(
        id = "m2",
        label = "copy all",
        steps = listOf(
            CustomMacroStep.of(setOf(ModifierKey.CTRL), MacroStepKeys.fromName("A")!!),
            CustomMacroStep.of(setOf(ModifierKey.CTRL), MacroStepKeys.fromName("C")!!),
            CustomMacroStep.of(emptySet(), MacroStepKeys.fromName("Enter")!!),
        ),
    )

    context("step key catalog") {
        test("covers letters, digits, F keys and editing keys exactly once") {
            val names = MacroStepKeys.all.map { it.name }
            names.toSet().size shouldBe names.size
            names.containsAll(('A'..'Z').map { it.toString() }) shouldBe true
            names.containsAll(('0'..'9').map { it.toString() }) shouldBe true
            names.containsAll((1..12).map { "F$it" }) shouldBe true
            names.containsAll(
                listOf(
                    "Enter", "Tab", "Esc", "Space", "Backspace", "Delete",
                    "Home", "End", "PgUp", "PgDn", "Insert",
                    "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight",
                ),
            ) shouldBe true
            MacroStepKeys.fromName("Backspace")?.keyCode shouldBe KeyEvent.KEYCODE_DEL
            MacroStepKeys.fromName("Delete")?.keyCode shouldBe KeyEvent.KEYCODE_FORWARD_DEL
            MacroStepKeys.fromName("Nope") shouldBe null
        }

        test("step display text lists modifiers in Ctrl/Alt/Shift/Meta order") {
            val step = CustomMacroStep(
                modifiers = listOf("SHIFT", "CTRL", "BOGUS"),
                key = "C",
            )
            step.displayText() shouldBe "Ctrl+Shift+C"
            step.modifierSet() shouldBe setOf(ModifierKey.CTRL, ModifierKey.SHIFT)
        }
    }

    context("dispatch plan") {
        test("insert-text macro inserts verbatim as a single action") {
            insertMacro.dispatchPlan() shouldBe
                listOf(MacroAction.InsertText("git status"))
        }

        test("step macro sends key events in sequence with step meta flags") {
            val plan = stepsMacro.dispatchPlan()
            plan.size shouldBe 3
            val first = plan[0] as MacroAction.KeyEvent
            first.spec.keyCode shouldBe KeyEvent.KEYCODE_A
            (first.spec.metaState and KeyEvent.META_CTRL_ON) shouldBe KeyEvent.META_CTRL_ON
            first.clipboardShortcut shouldBe ClipboardShortcut.SELECT_ALL
            val second = plan[1] as MacroAction.KeyEvent
            second.spec.keyCode shouldBe KeyEvent.KEYCODE_C
            second.clipboardShortcut shouldBe ClipboardShortcut.COPY
            val third = plan[2] as MacroAction.KeyEvent
            third.spec.keyCode shouldBe KeyEvent.KEYCODE_ENTER
            third.spec.metaState shouldBe 0
            third.clipboardShortcut shouldBe null
        }

        test("all four modifiers combine into the meta state") {
            val macro = CustomMacro(
                id = "m3",
                label = "all mods",
                steps = listOf(
                    CustomMacroStep.of(
                        ModifierKey.entries.toSet(),
                        MacroStepKeys.fromName("F5")!!,
                    ),
                ),
            )
            val action = macro.dispatchPlan().single() as MacroAction.KeyEvent
            action.spec.keyCode shouldBe KeyEvent.KEYCODE_F5
            val expected = KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON or
                KeyEvent.META_SHIFT_ON or KeyEvent.META_META_ON
            (action.spec.metaState and expected) shouldBe expected
            // Alt/Meta present: not a clipboard shortcut.
            action.clipboardShortcut shouldBe null
        }

        test("unknown step keys are skipped, not crashed on") {
            val macro = CustomMacro(
                id = "m4",
                label = "future",
                steps = listOf(CustomMacroStep(key = "FutureKey")),
            )
            macro.dispatchPlan() shouldBe emptyList()
        }
    }

    context("validation") {
        test("accepts insert-text and step macros") {
            CustomMacros.Empty.validate(insertMacro) shouldBe null
            CustomMacros.Empty.validate(stepsMacro) shouldBe null
        }

        test("rejects empty and over-long labels") {
            CustomMacros.Empty.validate(insertMacro.copy(label = "  ")) shouldBe
                CustomMacroError.LABEL_EMPTY
            CustomMacros.Empty.validate(
                insertMacro.copy(label = "x".repeat(CustomMacros.MAX_LABEL_LENGTH + 1)),
            ) shouldBe CustomMacroError.LABEL_TOO_LONG
        }

        test("rejects a macro with neither insert text nor steps") {
            CustomMacros.Empty.validate(CustomMacro(id = "m5", label = "empty")) shouldBe
                CustomMacroError.NO_ACTION
            CustomMacros.Empty.validate(
                CustomMacro(id = "m5", label = "empty", insertText = ""),
            ) shouldBe CustomMacroError.NO_ACTION
        }

        test("rejects too many steps and unknown keys") {
            val step = CustomMacroStep.of(emptySet(), MacroStepKeys.fromName("Tab")!!)
            CustomMacros.Empty.validate(
                stepsMacro.copy(steps = List(CustomMacros.MAX_STEPS + 1) { step }),
            ) shouldBe CustomMacroError.TOO_MANY_STEPS
            CustomMacros.Empty.validate(
                stepsMacro.copy(steps = listOf(CustomMacroStep(key = "FutureKey"))),
            ) shouldBe CustomMacroError.UNKNOWN_KEY
        }

        test("macro cap applies to new macros, not to editing existing ones") {
            val full = CustomMacros(
                macros = (1..CustomMacros.MAX_MACROS).map { i ->
                    CustomMacro(id = "id$i", label = "macro $i", insertText = "x")
                },
            )
            full.validate(insertMacro) shouldBe CustomMacroError.TOO_MANY_MACROS
            full.validate(full.macros.first().copy(label = "renamed")) shouldBe null
        }
    }

    context("collection") {
        test("enabled macros keep creation order, disabled are hidden") {
            val macros = CustomMacros(
                macros = listOf(
                    insertMacro,
                    stepsMacro.copy(enabled = false),
                    insertMacro.copy(id = "m6", label = "third"),
                ),
            )
            macros.enabledMacros().map { it.id } shouldBe listOf("m1", "m6")
            macros.withEnabled("m2", true).enabledMacros().map { it.id } shouldBe
                listOf("m1", "m2", "m6")
            macros.without("m1").macros.map { it.id } shouldBe listOf("m2", "m6")
        }

        test("saving an edited macro replaces it in place") {
            val macros = CustomMacros(macros = listOf(insertMacro, stepsMacro))
            val edited = macros.withSaved(insertMacro.copy(label = "renamed"))
            edited.macros.map { it.label } shouldBe listOf("renamed", "copy all")
            val added = macros.withSaved(insertMacro.copy(id = "m7", label = "new"))
            added.macros.map { it.id } shouldBe listOf("m1", "m2", "m7")
        }

        test("sanitized drops duplicates, invalid macros and unknown steps") {
            val macros = CustomMacros(
                macros = listOf(
                    insertMacro,
                    insertMacro.copy(label = "duplicate id"),
                    CustomMacro(id = "", label = "no id", insertText = "x"),
                    CustomMacro(id = "m8", label = " ", insertText = "x"),
                    CustomMacro(id = "m9", label = "no action"),
                    stepsMacro.copy(
                        steps = stepsMacro.steps + CustomMacroStep(key = "FutureKey"),
                    ),
                ),
            ).sanitized()
            macros.macros.map { it.id } shouldBe listOf("m1", "m2")
            macros.macros[1].steps.size shouldBe stepsMacro.steps.size
        }

        test("insert text wins over steps when both are stored") {
            val macro = insertMacro.copy(steps = stepsMacro.steps).sanitized()
            macro?.steps shouldBe emptyList()
            macro?.dispatchPlan() shouldBe listOf(MacroAction.InsertText("git status"))
        }
    }

    context("macro templates") {
        val context = MacroTemplate.Context(
            clipboard = "copied text",
            selection = "selected",
            date = "2026-12-20",
            time = "19:52",
            uuid = "123e4567-e89b-12d3-a456-426614174000",
        )

        test("expands every placeholder") {
            MacroTemplate.expand(
                "clip={clipboard} sel={selection} on {date} at {time} id={uuid}",
                context,
            ) shouldBe MacroTemplate.Expanded(
                "clip=copied text sel=selected on 2026-12-20 at 19:52 " +
                    "id=123e4567-e89b-12d3-a456-426614174000",
                cursorOffset = null,
            )
        }

        test("repeated placeholders expand each time, empty values vanish") {
            MacroTemplate.expand("{date}/{date}", context).text shouldBe
                "2026-12-20/2026-12-20"
            MacroTemplate.expand("a{clipboard}b", MacroTemplate.Context()).text shouldBe "ab"
            MacroTemplate.expand("plain text", context) shouldBe
                MacroTemplate.Expanded("plain text", cursorOffset = null)
        }

        test("cursor marker reports its offset in the expanded text") {
            MacroTemplate.expand("git commit -m \"{|}\"", context) shouldBe
                MacroTemplate.Expanded("git commit -m \"\"", cursorOffset = 15)
            // Offset counts expanded placeholder text before the marker.
            MacroTemplate.expand("{date} {|}", context) shouldBe
                MacroTemplate.Expanded("2026-12-20 ", cursorOffset = 11)
            MacroTemplate.expand("{|}start", context).cursorOffset shouldBe 0
            MacroTemplate.expand("end{|}", context) shouldBe
                MacroTemplate.Expanded("end", cursorOffset = 3)
        }

        test("only the first cursor marker counts, later ones are dropped") {
            MacroTemplate.expand("a{|}b{|}c", context) shouldBe
                MacroTemplate.Expanded("abc", cursorOffset = 1)
        }

        test("unknown and unclosed placeholders stay verbatim") {
            MacroTemplate.expand("hi {foo} and {clipboard", context).text shouldBe
                "hi {foo} and {clipboard"
            MacroTemplate.expand("{}", context).text shouldBe "{}"
            MacroTemplate.expand("{Clipboard}", context).text shouldBe "{Clipboard}"
        }
    }

    context("serializer") {
        test("round-trips insert-text and step macros") {
            val macros = CustomMacros(macros = listOf(insertMacro, stepsMacro))
            val serialized = CustomMacros.Serializer.serialize(macros)
            CustomMacros.Serializer.deserialize(serialized) shouldBe macros
        }

        test("corrupt or future-version values deserialize safely") {
            CustomMacros.Serializer.deserialize("not json") shouldBe CustomMacros.Empty
            CustomMacros.Serializer.deserialize("") shouldBe CustomMacros.Empty
            val future = """{"macros":[{"id":"m1","label":"x","insertText":"y",""" +
                """"steps":[],"enabled":true,"futureField":1}],"futureTop":true}"""
            CustomMacros.Serializer.deserialize(future).macros.single().label shouldBe "x"
        }
    }
})

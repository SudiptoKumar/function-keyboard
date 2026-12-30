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

package io.github.sudiptokumar.functionkeyboard.ime.nlp

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class SmartbarAutoExpandWritesTest : FunSpec({

    context("v1.5.5 settings test field hang regression") {
        test("steady-state typing writes no prefs per suggestion") {
            // Already collapsed, animation flag already false:
            // every keystroke suggestion publish must be a no-op.
            val plan = SmartbarAutoExpandWrites.plan(
                currentExpanded = false,
                currentAnimate = false,
                targetExpanded = false,
            )
            plan.writeExpanded shouldBe false
            plan.writeAnimate shouldBe false
        }

        test("animation flag alone never triggers a write") {
            // The old code wrote animation=false per keystroke and
            // Smartbar reset it to true, ping-ponging DataStore.
            val plan = SmartbarAutoExpandWrites.plan(
                currentExpanded = false,
                currentAnimate = true,
                targetExpanded = false,
            )
            plan.writeExpanded shouldBe false
            plan.writeAnimate shouldBe false
        }

        test("selection flip writes expanded and clears animation") {
            val plan = SmartbarAutoExpandWrites.plan(
                currentExpanded = false,
                currentAnimate = true,
                targetExpanded = true,
            )
            plan.writeExpanded shouldBe true
            plan.writeAnimate shouldBe true
        }

        test("collapse flip with animation already off writes one pref") {
            val plan = SmartbarAutoExpandWrites.plan(
                currentExpanded = true,
                currentAnimate = false,
                targetExpanded = false,
            )
            plan.writeExpanded shouldBe true
            plan.writeAnimate shouldBe false
        }
    }
})

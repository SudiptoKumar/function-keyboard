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

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** Karn v1.2.3: spacebar slide moves cursor by default. */
class SpaceBarSlideTest : FunSpec({
    val activation = 54f // 18dp at density 3
    val step = 42f // 14dp at density 3

    test("tap / hold-still travel moves nothing") {
        SpaceBarSlide.totalSteps(0f, activation, step) shouldBe 0
        SpaceBarSlide.totalSteps(40f, activation, step) shouldBe 0
        SpaceBarSlide.totalSteps(-53f, activation, step) shouldBe 0
        SpaceBarSlide.isActive(40f, 0f, activation) shouldBe false
    }

    test("slide left moves cursor left character by character") {
        SpaceBarSlide.totalSteps(-55f, activation, step) shouldBe -1
        SpaceBarSlide.totalSteps(-100f, activation, step) shouldBe -2
        SpaceBarSlide.totalSteps(-300f, activation, step) shouldBe -6
    }

    test("slide right moves cursor right, proportional") {
        SpaceBarSlide.totalSteps(55f, activation, step) shouldBe 1
        SpaceBarSlide.totalSteps(180f, activation, step) shouldBe 4
    }

    test("mostly vertical travel does not activate horizontal slide") {
        SpaceBarSlide.isActive(60f, 120f, activation) shouldBe false
        SpaceBarSlide.isActive(120f, 60f, activation) shouldBe true
    }

    test("default hold mode is move cursor") {
        SpaceBarHoldMode.entries.first() shouldBe SpaceBarHoldMode.MOVE_CURSOR
    }
})

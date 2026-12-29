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

package io.github.sudiptokumar.functionkeyboard.ime.voice

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** Karn v1.2.3: voice fallback result insertion. */
class VoiceTextTest : FunSpec({
    test("first non-blank result, trimmed") {
        VoiceText.prepare(listOf("", "  hello world ", "hello"), null) shouldBe "hello world"
        VoiceText.prepare(listOf(null, "  "), 'a') shouldBe null
        VoiceText.prepare(null, null) shouldBe null
        VoiceText.prepare(emptyList(), null) shouldBe null
    }

    test("leading space after word char or closing punctuation") {
        VoiceText.prepare(listOf("world"), 'o') shouldBe " world"
        VoiceText.prepare(listOf("world"), '5') shouldBe " world"
        VoiceText.prepare(listOf("world"), ' ') shouldBe "world"
        VoiceText.prepare(listOf("Start"), '.') shouldBe " Start"
        VoiceText.prepare(listOf("Hello"), ')') shouldBe " Hello"
        VoiceText.prepare(listOf("world"), '(') shouldBe "world"
        VoiceText.prepare(listOf("world"), null) shouldBe "world"
    }

    test("Bangla segment spacing between sentences") {
        // After the Bangla danda the next sentence gets one space.
        VoiceText.prepare(listOf("এখন ঠিক আছে।"), '।') shouldBe
            " এখন ঠিক আছে।"
        // After a Bangla word character too.
        VoiceText.prepare(listOf("হচ্ছে।"), 'জ') shouldBe " হচ্ছে।"
        // A segment starting with the danda attaches, no space.
        VoiceText.prepare(listOf("।"), 'ে') shouldBe "।"
        VoiceText.prepare(listOf("."), 'd') shouldBe "."
        // English after Bangla and Bangla after English.
        VoiceText.prepare(listOf("It works."), '।') shouldBe " It works."
        VoiceText.prepare(listOf("কাজ হচ্ছে।"), '.') shouldBe " কাজ হচ্ছে।"
    }

    test("gate4: Bangla vowel sign ending still gets next segment space") {
        // "কাজে" ends with the vowel sign ে, "কাজ্" with virama:
        // neither is a letter, both end a word.
        VoiceText.prepare(listOf("এখন ঠিক আছে।"), 'ে') shouldBe
            " এখন ঠিক আছে।"
        VoiceText.prepare(listOf("এখন"), '্') shouldBe " এখন"
        VoiceText.prepare(listOf("अब ठीक है।"), 'े') shouldBe
            " अब ठीक है।"
        // A segment starting with a vowel sign attaches, no space.
        VoiceText.prepare(listOf("ে"), 'জ') shouldBe "ে"
        VoiceText.prepare(listOf("ামি"), 'আ') shouldBe "ামি"
    }
})

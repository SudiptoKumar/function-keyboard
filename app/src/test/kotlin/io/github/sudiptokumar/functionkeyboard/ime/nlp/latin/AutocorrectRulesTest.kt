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

package io.github.sudiptokumar.functionkeyboard.ime.nlp.latin

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private val dictionary = EnglishDictionary(
    mapOf(
        "the" to 255, "teh" to 155,
        "don't" to 253, "dont" to 228,
        "receive" to 232, "recieve" to 131,
        "morning" to 242, "dhaka" to 164, "data" to 243,
        "hello" to 226, "hell" to 238,
    ),
)

class AutocorrectRulesTest : FunSpec({

    context("autocorrect commit preserves separator (Karn bug 2026-12-16)") {
        test("space trigger: suport + space commits support + space") {
            AutocorrectRules.commitText("support", ' ') shouldBe "support "
            // next word typed after it stays separate, never "supportall"
            (AutocorrectRules.commitText("support", ' ') + "all") shouldBe "support all"
        }
        test("punctuation trigger kept, no invented space") {
            AutocorrectRules.commitText("the", '.') shouldBe "the."
            AutocorrectRules.commitText("the", ',') shouldBe "the,"
        }
    }

    context("word extraction") {
        test("plain word before cursor") {
            AutocorrectRules.wordBeforeCursor("hello teh") shouldBe "teh"
            AutocorrectRules.wordBeforeCursor("teh") shouldBe "teh"
            AutocorrectRules.wordBeforeCursor("say don't") shouldBe "don't"
            AutocorrectRules.wordBeforeCursor("(teh") shouldBe "teh"
        }

        test("no word before cursor") {
            AutocorrectRules.wordBeforeCursor("") shouldBe null
            AutocorrectRules.wordBeforeCursor("hello ") shouldBe null
            AutocorrectRules.wordBeforeCursor("hello.") shouldBe null
            AutocorrectRules.wordBeforeCursor("123") shouldBe null
        }

        test("glued tokens are never treated as words") {
            AutocorrectRules.wordBeforeCursor("mail me at karn.teh") shouldBe null
            AutocorrectRules.wordBeforeCursor("user@teh") shouldBe null
            AutocorrectRules.wordBeforeCursor("example.com/teh") shouldBe null
            AutocorrectRules.wordBeforeCursor("my_teh") shouldBe null
            AutocorrectRules.wordBeforeCursor("abc123teh") shouldBe null
        }

        test("possessives and quoted fragments are left alone") {
            AutocorrectRules.wordBeforeCursor("the dogs'") shouldBe null
            AutocorrectRules.wordBeforeCursor("'cause") shouldBe null
        }
    }

    context("correction eligibility and casing") {
        test("lowercase misspellings") {
            AutocorrectRules.correctionFor("teh", dictionary) shouldBe "the"
            AutocorrectRules.correctionFor("dont", dictionary) shouldBe "don't"
            AutocorrectRules.correctionFor("i", dictionary) shouldBe "I"
        }

        test("capitalized known misspellings keep their capital") {
            AutocorrectRules.correctionFor("Teh", dictionary) shouldBe "The"
            AutocorrectRules.correctionFor("Dont", dictionary) shouldBe "Don't"
            AutocorrectRules.correctionFor("Recieve", dictionary) shouldBe "Receive"
        }

        test("capitalized unknown words are treated as names") {
            AutocorrectRules.correctionFor("Karn", dictionary) shouldBe null
            AutocorrectRules.correctionFor("Dhaka", dictionary) shouldBe null
        }

        test("capitalized high-confidence typos keep their capital") {
            // Transposition towards a common word, even though "mornign"
            // itself is not in the dictionary.
            AutocorrectRules.correctionFor("Mornign", dictionary) shouldBe "Morning"
        }

        test("all-caps and internal capitals are never touched") {
            AutocorrectRules.correctionFor("TEH", dictionary) shouldBe null
            AutocorrectRules.correctionFor("McTeh", dictionary) shouldBe null
            AutocorrectRules.correctionFor("iPhone", dictionary) shouldBe null
        }

        test("correct words are left alone") {
            AutocorrectRules.correctionFor("hello", dictionary) shouldBe null
            AutocorrectRules.correctionFor("Hello", dictionary) shouldBe null
        }
    }

    context("separators") {
        test("space and punctuation finish a word") {
            AutocorrectRules.isSeparator(' ') shouldBe true
            AutocorrectRules.isSeparator('.') shouldBe true
            AutocorrectRules.isSeparator(',') shouldBe true
            AutocorrectRules.isSeparator('!') shouldBe true
            AutocorrectRules.isSeparator('?') shouldBe true
            AutocorrectRules.isSeparator('a') shouldBe false
            AutocorrectRules.isSeparator('\'') shouldBe false
        }
    }

    context("auto-capitalization (Karn v1.2.0: sentence stayed lowercase)") {
        test("field start and after sentence punctuation") {
            AutocorrectRules.shouldAutoCapitalize("") shouldBe true
            AutocorrectRules.shouldAutoCapitalize("   ") shouldBe true
            AutocorrectRules.shouldAutoCapitalize("my name is sudipto kumar. ") shouldBe true
            AutocorrectRules.shouldAutoCapitalize("Hello! ") shouldBe true
            AutocorrectRules.shouldAutoCapitalize("Really? ") shouldBe true
            AutocorrectRules.shouldAutoCapitalize("line one\n") shouldBe true
            AutocorrectRules.shouldAutoCapitalize("\"Quote.\" ") shouldBe true
        }

        test("mid-sentence stays lowercase") {
            AutocorrectRules.shouldAutoCapitalize("my name is ") shouldBe false
            AutocorrectRules.shouldAutoCapitalize("hello, ") shouldBe false
            AutocorrectRules.shouldAutoCapitalize("M") shouldBe false
        }

        test("glued punctuation and abbreviations do not capitalize") {
            AutocorrectRules.shouldAutoCapitalize("file.") shouldBe false
            AutocorrectRules.shouldAutoCapitalize("3.14 ") shouldBe false
            AutocorrectRules.shouldAutoCapitalize("e.g. ") shouldBe false
            AutocorrectRules.shouldAutoCapitalize("Mr. ") shouldBe false
            AutocorrectRules.shouldAutoCapitalize("etc. ") shouldBe false
        }
    }

    context("suggestion casing") {
        test("candidate follows typed casing") {
            AutocorrectRules.applyCasing("teh", "the") shouldBe "the"
            AutocorrectRules.applyCasing("Teh", "the") shouldBe "The"
            AutocorrectRules.applyCasing("TEH", "the") shouldBe "THE"
            AutocorrectRules.applyCasing("", "the") shouldBe "the"
        }
    }
})

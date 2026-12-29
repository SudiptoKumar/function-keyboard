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
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe

/**
 * Frequencies mirror the bundled `ime/dict/data.json` values for these words,
 * including low-frequency misspellings present in that list ("teh", "recieve").
 */
private val dictionary = EnglishDictionary(
    mapOf(
        "the" to 255, "that" to 254, "this" to 254, "they" to 254, "their" to 253,
        "there" to 253, "teh" to 155, "ten" to 237, "tea" to 228,
        "help" to 248, "held" to 242, "hell" to 238, "hello" to 226,
        "receive" to 232, "recieve" to 131, "relieve" to 192,
        "don't" to 253, "dont" to 228, "done" to 247,
        "can't" to 250, "cant" to 215, "can" to 254,
        "i'm" to 253, "im" to 226, "i" to 254,
        "form" to 243, "from" to 254, "for" to 254,
        "thanks" to 244, "thank" to 245,
        "keyboard" to 208, "keyword" to 172,
        "exam" to 209, "emma" to 212,
        "which" to 253, "with" to 254, "wich" to 147,
        "vai" to 130, "via" to 236, "ami" to 172, "am" to 245,
        "karen" to 206, "earn" to 219, "karl" to 205,
        "ill" to 229, "i'll" to 244,
        "world" to 251, "wild" to 230,
        "suggestion" to 211, "finance" to 227, "finale" to 204,
    ),
)

class EnglishDictionaryTest : FunSpec({

    context("lookup") {
        test("known and unknown words") {
            dictionary.contains("the") shouldBe true
            dictionary.contains("karn") shouldBe false
            dictionary.frequency("the") shouldBe 255
            dictionary.frequency("karn") shouldBe 0
        }
    }

    context("prefix completions") {
        test("ranked by frequency, typed word excluded") {
            dictionary.prefixCompletions("th", 3) shouldBe listOf("the", "that", "they")
            dictionary.prefixCompletions("hel", 3) shouldBe listOf("help", "held", "hell")
            dictionary.prefixCompletions("the", 5) shouldNotContain "the"
        }

        test("no matches for unknown prefix") {
            dictionary.prefixCompletions("zzz", 5) shouldBe emptyList()
            dictionary.prefixCompletions("", 5) shouldBe emptyList()
        }
    }

    context("correction ranking") {
        test("transposition towards a common word ranks first") {
            dictionary.corrections("teh", 3).first().word shouldBe "the"
            dictionary.corrections("exma", 3).first().word shouldBe "exam"
        }

        test("missing letter beats replacement") {
            dictionary.corrections("wich", 3).first().word shouldBe "which"
            dictionary.corrections("keybord", 3).first().word shouldBe "keyboard"
        }
    }

    context("suggestions") {
        test("partial word offers completions with the literal word kept") {
            val suggestions = dictionary.suggestWords("hel", 5)
            suggestions.map { it.word } shouldContain "help"
            // The literal typed word is always tappable in the strip.
            suggestions.map { it.word }.take(3) shouldContain "hel"
        }

        test("autocorrect candidate leads and is auto-commit eligible") {
            val suggestions = dictionary.suggestWords("teh", 5)
            suggestions.first().word shouldBe "the"
            suggestions.first().isAutoCommitEligible shouldBe true
            suggestions.map { it.word } shouldContain "teh"
        }

        test("misspelling offers its correction") {
            dictionary.suggestWords("recieve", 5).first().word shouldBe "receive"
            dictionary.suggestWords("sugestion", 5).first().word shouldBe "suggestion"
        }
    }

    context("autocorrect") {
        test("common misspellings are corrected") {
            dictionary.autocorrectWord("teh") shouldBe "the"
            dictionary.autocorrectWord("recieve") shouldBe "receive"
            dictionary.autocorrectWord("wich") shouldBe "which"
            dictionary.autocorrectWord("wrld") shouldBe "world"
            dictionary.autocorrectWord("finace") shouldBe "finance"
            dictionary.autocorrectWord("i") shouldBe "I"
        }

        test("missing-apostrophe contractions are corrected") {
            dictionary.autocorrectWord("dont") shouldBe "don't"
            dictionary.autocorrectWord("cant") shouldBe "can't"
            dictionary.autocorrectWord("im") shouldBe "i'm"
        }

        test("real words are left alone") {
            dictionary.autocorrectWord("form") shouldBe null
            dictionary.autocorrectWord("hello") shouldBe null
            dictionary.autocorrectWord("thanks") shouldBe null
            dictionary.autocorrectWord("ill") shouldBe null
            dictionary.autocorrectWord("the") shouldBe null
        }

        test("names and short non-English words are left alone") {
            dictionary.autocorrectWord("karn") shouldBe null
            dictionary.autocorrectWord("vai") shouldBe null
            dictionary.autocorrectWord("ami") shouldBe null
        }
    }

    context("spell check") {
        test("valid words") {
            dictionary.spellCheck("hello") shouldBe EnglishDictionary.SpellVerdict.Valid
            dictionary.spellCheck("Hello") shouldBe EnglishDictionary.SpellVerdict.Valid
        }

        test("capitalized unknowns are treated as names, all-caps as acronyms") {
            dictionary.spellCheck("Karn") shouldBe EnglishDictionary.SpellVerdict.Valid
            dictionary.spellCheck("PSTU") shouldBe EnglishDictionary.SpellVerdict.Valid
        }

        test("misspellings are typos with suggestions") {
            val verdict = dictionary.spellCheck("recieve")
            (verdict is EnglishDictionary.SpellVerdict.Typo) shouldBe true
            (verdict as EnglishDictionary.SpellVerdict.Typo).suggestions shouldContain "receive"
            val unknown = dictionary.spellCheck("keybord")
            (unknown is EnglishDictionary.SpellVerdict.Typo) shouldBe true
            (unknown as EnglishDictionary.SpellVerdict.Typo).suggestions shouldContain "keyboard"
        }
    }

    context("typing smoothness v1.5.3") {
        test("prefix top-K keeps exact ranking with many matches") {
            val many = EnglishDictionary(
                (0 until 5000).associate { i ->
                    "th" + i.toString().padStart(4, '0') to (128 + i % 100)
                } + mapOf("the" to 255, "that" to 254, "they" to 253),
            )
            many.prefixCompletions("th", 3) shouldBe
                listOf("the", "that", "they")
            many.prefixCompletions("th", 24).size shouldBe 24
        }

        test("strip suggestions stay fast on long unknown words") {
            // Distance-2 runs once in the async strip search and
            // is cached; repeats are cache hits (round 10 M6).
            val start = System.nanoTime()
            repeat(50) { dictionary.suggestWords("basiclyy", 8) }
            val elapsedMs = (System.nanoTime() - start) / 1_000_000
            (elapsedMs < 2000) shouldBe true
        }

        test("strip search warms separator distance-2 cache") {
            val fresh = EnglishDictionary(
                mapOf(
                    "basically" to 230, "basic" to 220,
                    "remember" to 240, "member" to 225,
                ),
            )
            fresh.suggestWords("basicly", 5)
            fresh.autocorrectWord("basicly") shouldBe "basically"
            // Separator path (distance-2 disallowed) still gets
            // the warmed full decision from cache, while a cold
            // dictionary makes no distance-2 correction there.
            fresh.autocorrectDetail(
                "basicly", allowDistance2 = false,
            )?.word shouldBe "basically"
            val cold = EnglishDictionary(
                mapOf(
                    "basically" to 230, "basic" to 220,
                    "remember" to 240, "member" to 225,
                ),
            )
            cold.autocorrectDetail(
                "basicly", allowDistance2 = false,
            ) shouldBe null
        }

        test("cancelled distance-2 search aborts and does not cache") {
            val fresh = EnglishDictionary(
                mapOf(
                    "basically" to 230, "basic" to 220,
                    "remember" to 240, "member" to 225,
                ),
            )
            var cancelled = false
            try {
                fresh.autocorrectDetail(
                    "basicly", isCancelled = { true },
                )
            } catch (e: kotlin.coroutines.cancellation
                .CancellationException
            ) {
                cancelled = true
            }
            cancelled shouldBe true
            // Nothing poisoned the cache: a live search still
            // finds the correction.
            fresh.autocorrectWord("basicly") shouldBe "basically"
        }

        test("distance-2 capped past longest dictionary word") {
            // Round 11: a word more than one character longer
            // than every dictionary word can never match a
            // distance-2 candidate (candidates are at least
            // word.length - 1), so the quadratic pass is skipped
            // entirely. Proof: even a cancelled search returns
            // instead of aborting inside distance-2 generation,
            // and a pasted long token stays fast.
            val fresh = EnglishDictionary(
                mapOf(
                    "basically" to 230, "basic" to 220,
                    "remember" to 240, "member" to 225,
                ),
            )
            val overlong = "basicallyyyyyyyyyyyyyyyyyyyyyyyyy"
            fresh.autocorrectDetail(
                overlong, isCancelled = { true },
            ) shouldBe null
            val start = System.nanoTime()
            repeat(20) {
                fresh.suggestWords(
                    "httpswwwexamplecomaverylongpastedtoken", 8,
                )
            }
            val elapsedMs =
                (System.nanoTime() - start) / 1_000_000
            (elapsedMs < 2000) shouldBe true
            // In-range distance-2 still works.
            fresh.autocorrectWord("basicly") shouldBe "basically"
        }

        test("distance-1 capped past longest dictionary word") {
            // Gate 4 final: corrections() applies the same
            // length cap as distance-2. The shortest edit is
            // word.length - 1, so past maxWordLength + 1 no
            // candidate can match and edits1 (O(length^2)
            // strings on a pasted token) is skipped entirely.
            val fresh = EnglishDictionary(
                mapOf(
                    "basically" to 230, "basic" to 220,
                    "remember" to 240, "member" to 225,
                ),
            )
            // Boundary: maxWordLength + 1 still corrects by
            // deleting the extra letter.
            fresh.corrections("basicallyy", 5)
                .map { it.word } shouldContain "basically"
            // One past the boundary can never match.
            fresh.corrections("basicallyyy", 5) shouldBe
                emptyList()
            val start = System.nanoTime()
            fresh.corrections("a".repeat(3000), 5) shouldBe
                emptyList()
            val elapsedMs =
                (System.nanoTime() - start) / 1_000_000
            (elapsedMs < 2000) shouldBe true
        }
    }
})

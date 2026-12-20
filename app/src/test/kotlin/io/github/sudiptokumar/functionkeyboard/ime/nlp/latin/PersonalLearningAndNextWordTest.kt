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
import io.kotest.matchers.shouldBe

class PersonalLearningAndNextWordTest : FunSpec({

    context("learned word tracker") {
        test("typed three times as-is learns the word") {
            val tracker = LearnedWordTracker()
            tracker.recordKept("karn") shouldBe false
            tracker.recordKept("Karn") shouldBe false
            tracker.isLearned("karn") shouldBe false
            tracker.recordKept("karn") shouldBe true
            tracker.isLearned("karn") shouldBe true
            // Further keeps do not re-report learning.
            tracker.recordKept("karn") shouldBe false
        }

        test("learned name keeps its capital") {
            val tracker = LearnedWordTracker()
            tracker.recordKept("Sudipto")
            tracker.recordKept("sudipto")
            tracker.recordKept("sudipto") shouldBe true
            tracker.learnedForm("sudipto") shouldBe "Sudipto"

            val dictionary = EnglishDictionary(mapOf("hello" to 250))
            dictionary.learnWord("Sudipto")
            dictionary.learnedForm("sudipto") shouldBe "Sudipto"
            // Lowercase typing restores the taught capital...
            AutocorrectRules.correctionFor("sudipto", dictionary) shouldBe "Sudipto"
            // ...but the correctly capitalized form is left alone.
            AutocorrectRules.correctionFor("Sudipto", dictionary) shouldBe null
        }

        test("undoing an autocorrect learns immediately") {
            val tracker = LearnedWordTracker()
            tracker.recordUndo("teh") shouldBe true
            tracker.isLearned("teh") shouldBe true
            tracker.recordUndo("teh") shouldBe false
        }

        test("counts survive serialization, learned words are not resurrected") {
            val tracker = LearnedWordTracker()
            tracker.recordKept("dhaka")
            tracker.recordKept("dhaka")
            tracker.recordUndo("karn")
            val serialized = tracker.serializeCounts()
            serialized shouldBe "dhaka=2"

            val restored = LearnedWordTracker()
            restored.setLearned(listOf("karn"))
            restored.deserializeCounts(serialized)
            restored.isLearned("karn") shouldBe true
            restored.recordKept("dhaka") shouldBe true
        }

        test("junk input is ignored") {
            val tracker = LearnedWordTracker()
            tracker.recordKept("a") shouldBe false
            tracker.recordKept("hello123") shouldBe false
            tracker.recordKept("'tis") shouldBe false
            tracker.serializeCounts() shouldBe ""
        }
    }

    context("learned words in the dictionary") {
        val dictionary = EnglishDictionary(
            mapOf("the" to 255, "teh" to 155, "karen" to 206, "earn" to 219),
        )

        test("learned word is never autocorrected or spell-flagged") {
            dictionary.autocorrectWord("teh") shouldBe "the"
            dictionary.learnWord("teh")
            dictionary.autocorrectWord("teh") shouldBe null
            dictionary.spellCheck("teh") shouldBe EnglishDictionary.SpellVerdict.Valid
            AutocorrectRules.correctionFor("Teh", dictionary) shouldBe null
        }

        test("learned word leads its own suggestions and completes by prefix") {
            dictionary.learnWord("karn")
            dictionary.suggestWords("karn", 5).first().word shouldBe "karn"
            dictionary.prefixCompletions("kar", 5) shouldContain "karn"
        }
    }

    context("suggestion strip ordering") {
        val dictionary = EnglishDictionary(
            mapOf(
                "the" to 255, "teh" to 155, "ten" to 237, "tea" to 228,
                "features" to 233, "feature" to 233, "many" to 251,
            ),
        )

        test("correction leads, literal typed word is second") {
            val suggestions = dictionary.suggestWords("teh", 5)
            suggestions[0].word shouldBe "the"
            suggestions[0].isAutoCommitEligible shouldBe true
            suggestions[1].word shouldBe "teh"
        }

        test("known word leads itself with completions after") {
            val suggestions = dictionary.suggestWords("many", 5)
            suggestions.first().word shouldBe "many"
            suggestions.none { it.isAutoCommitEligible } shouldBe true
        }

        test("prefix completion leads an unknown partial word, literal second") {
            val suggestions = dictionary.suggestWords("featur", 5)
            suggestions.first().word shouldBe "feature"
            suggestions[1].word shouldBe "featur"
        }
    }

    context("keyboard adjacency") {
        test("neighbouring QWERTY keys are adjacent, distant keys are not") {
            EnglishDictionary.isAdjacentKey('w', 'e') shouldBe true
            EnglishDictionary.isAdjacentKey('s', 'a') shouldBe true
            EnglishDictionary.isAdjacentKey('n', 'm') shouldBe true
            EnglishDictionary.isAdjacentKey('e', 's') shouldBe true
            EnglishDictionary.isAdjacentKey('q', 'p') shouldBe false
            EnglishDictionary.isAdjacentKey('a', 'l') shouldBe false
            EnglishDictionary.isAdjacentKey('a', 'a') shouldBe false
        }
    }

    context("learning gate and forget") {
        test("forget removes one word and its count, forgetAll clears everything") {
            val tracker = LearnedWordTracker()
            tracker.recordUndo("karn")
            tracker.recordKept("dhaka")
            tracker.recordKept("dhaka")
            tracker.keptCounts() shouldBe mapOf("dhaka" to 2)

            tracker.forget("Karn") shouldBe true
            tracker.isLearned("karn") shouldBe false
            tracker.forget("karn") shouldBe false
            // The other word's count survives a single forget.
            tracker.recordKept("dhaka") shouldBe true

            tracker.recordKept("sylhet")
            tracker.forgetAll()
            tracker.isLearned("dhaka") shouldBe false
            tracker.keptCounts() shouldBe emptyMap()
            tracker.serializeCounts() shouldBe ""
        }

        test("learned words are ignored while use is off, restored when back on") {
            val dictionary = EnglishDictionary(
                mapOf("the" to 255, "teh" to 155, "karen" to 206),
            )
            dictionary.learnWord("teh")
            dictionary.learnWord("Karn")
            dictionary.isLearned("teh") shouldBe true

            // "Learn from typing" off: stored but not used anywhere.
            dictionary.useLearnedWords = false
            dictionary.isLearned("teh") shouldBe false
            dictionary.learnedForm("karn") shouldBe null
            dictionary.autocorrectWord("teh") shouldBe "the"
            dictionary.prefixCompletions("kar", 5).contains("karn") shouldBe false
            AutocorrectRules.correctionFor("karn", dictionary) shouldBe null

            // Back on: the same stored words apply again, no relearning.
            dictionary.useLearnedWords = true
            dictionary.isLearned("teh") shouldBe true
            dictionary.autocorrectWord("teh") shouldBe null
            dictionary.prefixCompletions("kar", 5) shouldContain "karn"
        }

        test("forgetWord and clearLearnedWords drop learned words for good") {
            val dictionary = EnglishDictionary(mapOf("the" to 255, "teh" to 155))
            dictionary.learnWord("teh")
            dictionary.learnWord("karn")
            dictionary.forgetWord("teh")
            dictionary.isLearned("teh") shouldBe false
            dictionary.autocorrectWord("teh") shouldBe "the"
            dictionary.isLearned("karn") shouldBe true

            dictionary.clearLearnedWords()
            dictionary.learnedWords() shouldBe emptySet()
        }
    }

    context("next-word suggestions") {
        test("common collocations") {
            NextWordSuggestions.suggest("thank", false, 3).first() shouldBe "you"
            NextWordSuggestions.suggest("good", false, 3).first() shouldBe "morning"
            NextWordSuggestions.suggest("how", false, 3).first() shouldBe "are"
            NextWordSuggestions.suggest("many", false, 3) shouldContain "features"
        }

        test("sentence start capitalizes, i is always capital") {
            NextWordSuggestions.suggest("thanks", true, 3).first() shouldBe "For"
            NextWordSuggestions.suggest(null, true, 3) shouldBe listOf("The", "I", "You")
            NextWordSuggestions.suggest("can", false, 3) shouldContain "I"
        }

        test("unknown previous word falls back to starters, never empty") {
            NextWordSuggestions.suggest("karn", false, 3).size shouldBe 3
        }

        test("previous word extraction after space and sentence punctuation") {
            AutocorrectRules.previousWord("thank ") shouldBe "thank"
            AutocorrectRules.previousWord("thanks. ") shouldBe "thanks"
            AutocorrectRules.previousWord("how are ") shouldBe "are"
            AutocorrectRules.previousWord("thank") shouldBe null
            AutocorrectRules.previousWord("") shouldBe null
            AutocorrectRules.isSentenceStart("thanks. ") shouldBe true
            AutocorrectRules.isSentenceStart("thank ") shouldBe false
            AutocorrectRules.isSentenceStart("") shouldBe true
        }
    }
})

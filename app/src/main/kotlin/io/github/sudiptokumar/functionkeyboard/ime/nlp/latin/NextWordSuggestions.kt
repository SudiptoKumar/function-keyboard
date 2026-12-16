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

/**
 * Small bundled bigram table for next-word suggestions after a space.
 *
 * Deliberately a hand-sized table of common English collocations rather than
 * a language model: it is predictable, works offline, and never suggests
 * anything surprising. Unknown previous words fall back to common word
 * starters so the strip is never empty after a space (which also keeps the
 * smartbar from flickering between actions and candidates while typing).
 */
object NextWordSuggestions {

    private val BIGRAMS: Map<String, List<String>> = mapOf(
        "thank" to listOf("you", "goodness", "god"),
        "thanks" to listOf("for", "again", "so"),
        "good" to listOf("morning", "afternoon", "evening", "night", "luck", "job"),
        "happy" to listOf("birthday", "new", "to"),
        "merry" to listOf("christmas"),
        "best" to listOf("wishes", "regards", "of"),
        "kind" to listOf("regards", "of"),
        "looking" to listOf("forward", "for", "at"),
        "forward" to listOf("to"),
        "please" to listOf("let", "send", "note"),
        "let" to listOf("me", "us", "it"),
        "me" to listOf("know", "a", "the"),
        "know" to listOf("if", "that", "how"),
        "sorry" to listOf("for", "to", "about"),
        "welcome" to listOf("to", "back"),
        "how" to listOf("are", "is", "do", "much", "many"),
        "are" to listOf("you", "we", "they"),
        "i" to listOf("am", "will", "have", "don't", "love", "think"),
        "you" to listOf("are", "can", "will", "have", "know"),
        "we" to listOf("are", "will", "can", "have"),
        "it" to listOf("is", "was", "will"),
        "this" to listOf("is", "was", "will"),
        "that" to listOf("is", "was", "you"),
        "there" to listOf("is", "are", "was"),
        "what" to listOf("is", "are", "do", "time"),
        "when" to listOf("is", "are", "do", "you"),
        "where" to listOf("is", "are", "do", "you"),
        "who" to listOf("is", "are"),
        "see" to listOf("you", "the", "if"),
        "love" to listOf("you", "to", "it"),
        "miss" to listOf("you"),
        "call" to listOf("me", "you", "the"),
        "text" to listOf("me", "you"),
        "help" to listOf("me", "you", "with"),
        "give" to listOf("me", "you", "us"),
        "tell" to listOf("me", "you", "us"),
        "show" to listOf("me", "you"),
        "send" to listOf("me", "you", "the"),
        "ask" to listOf("me", "you", "for"),
        "going" to listOf("to", "home", "out"),
        "want" to listOf("to", "a", "the"),
        "need" to listOf("to", "a", "the", "help"),
        "have" to listOf("to", "a", "been", "you"),
        "has" to listOf("been", "to", "a"),
        "will" to listOf("be", "have", "you"),
        "would" to listOf("like", "you", "be"),
        "can" to listOf("you", "i", "we", "be"),
        "could" to listOf("you", "we", "be"),
        "do" to listOf("you", "not", "we"),
        "does" to listOf("it", "not"),
        "did" to listOf("you", "not"),
        "is" to listOf("it", "that", "there", "a", "the"),
        "was" to listOf("a", "the", "not"),
        "be" to listOf("careful", "a", "the", "able"),
        "take" to listOf("care", "a", "the"),
        "care" to listOf("of"),
        "of" to listOf("the", "course", "a", "you"),
        "in" to listOf("the", "a", "fact", "order"),
        "on" to listOf("the", "a", "my", "your"),
        "at" to listOf("the", "a", "least", "home"),
        "to" to listOf("the", "be", "you", "me", "do"),
        "for" to listOf("the", "you", "me", "example", "a"),
        "with" to listOf("the", "you", "me", "a"),
        "and" to listOf("the", "then", "i", "you"),
        "but" to listOf("i", "the", "it"),
        "if" to listOf("you", "i", "it", "there"),
        "so" to listOf("much", "that", "i"),
        "very" to listOf("much", "good", "well"),
        "much" to listOf("better", "more", "for"),
        "a" to listOf("lot", "little", "few", "good"),
        "lot" to listOf("of"),
        "many" to listOf("thanks", "people", "features", "more"),
        "more" to listOf("than", "about", "information"),
        "most" to listOf("of", "important", "people"),
        "all" to listOf("the", "of", "right"),
        "one" to listOf("of", "more", "day"),
        "first" to listOf("of", "time", "name"),
        "end" to listOf("of"),
        "part" to listOf("of"),
        "because" to listOf("of", "i", "it"),
        "instead" to listOf("of"),
        "out" to listOf("of", "there"),
        "up" to listOf("to", "with"),
        "as" to listOf("well", "soon", "a"),
        "well" to listOf("as", "done"),
        "such" to listOf("as", "a"),
        "back" to listOf("to", "home", "soon"),
        "right" to listOf("now", "away", "here"),
        "just" to listOf("a", "to", "let"),
        "not" to listOf("sure", "only", "yet"),
        "new" to listOf("year", "features", "version"),
    )

    /** Starters shown when there is no usable previous word. */
    private val DEFAULTS = listOf("the", "i", "you", "thanks", "please", "good")

    /**
     * Next-word candidates after [previousWord] (any casing; null at the start
     * of a field), best first. Capitalized when [sentenceStart] is true.
     */
    fun suggest(previousWord: String?, sentenceStart: Boolean, maxCount: Int): List<String> {
        if (maxCount <= 0) return emptyList()
        val words = previousWord?.lowercase()?.let { BIGRAMS[it] } ?: DEFAULTS
        return words.take(maxCount).map { word ->
            when {
                word == "i" -> "I"
                sentenceStart -> word.replaceFirstChar { it.uppercaseChar() }
                else -> word
            }
        }
    }
}

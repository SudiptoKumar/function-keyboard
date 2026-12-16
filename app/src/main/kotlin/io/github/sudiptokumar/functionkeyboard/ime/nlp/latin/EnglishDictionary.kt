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
 * Offline English dictionary engine backed by the bundled word-frequency asset
 * (`assets/ime/dict/data.json`, word -> frequency in 128..255, higher = more common).
 *
 * Pure Kotlin with no Android dependencies so it can be unit tested on the JVM.
 * All lookups expect lowercase input; casing is handled by [AutocorrectRules]
 * and the provider layer.
 *
 * The bundled list is a general frequency list, so it also contains common
 * misspellings (e.g. "teh", "recieve") at low frequency. The autocorrect rules
 * below use that: a known word is only replaced when a correction is far more
 * frequent, which keeps real words ("form", "hello", "thanks") untouched.
 */
class EnglishDictionary(wordFrequencies: Map<String, Int>) {

    private val frequencies: Map<String, Int> = wordFrequencies

    /** Sorted word list used as the prefix index (binary search, no trie needed at this size). */
    private val sortedWords: List<String> = wordFrequencies.keys.sorted()

    val size: Int get() = frequencies.size

    fun contains(word: String): Boolean = frequencies.containsKey(word)

    /** Frequency in 128..255, or 0 if the word is unknown. */
    fun frequency(word: String): Int = frequencies[word] ?: 0

    fun allWords(): List<String> = sortedWords

    /**
     * Words starting with [prefix] (excluding [prefix] itself), most frequent first.
     */
    fun prefixCompletions(prefix: String, maxCount: Int): List<String> {
        if (prefix.isEmpty() || maxCount <= 0) return emptyList()
        var index = sortedWords.binarySearch(prefix)
        if (index < 0) index = -index - 1
        val matches = mutableListOf<String>()
        while (index < sortedWords.size) {
            val word = sortedWords[index]
            if (!word.startsWith(prefix)) break
            if (word != prefix) matches.add(word)
            index++
        }
        return matches
            .sortedWith(compareByDescending<String> { frequency(it) }.thenBy { it.length }.thenBy { it })
            .take(maxCount)
    }

    /**
     * Edit-distance-1 corrections for [word] (delete, transpose, replace, insert),
     * ranked by frequency minus an edit-kind penalty: transposes and missing
     * apostrophes are the most trustworthy, first-letter replacements the least.
     */
    fun corrections(word: String, maxCount: Int): List<ScoredWord> {
        if (word.isEmpty() || maxCount <= 0) return emptyList()
        val penalties = mutableMapOf<String, Int>()
        fun add(candidate: String, penalty: Int) {
            if (candidate == word || candidate.isEmpty()) return
            val existing = penalties[candidate]
            if (existing == null || penalty < existing) penalties[candidate] = penalty
        }
        for (i in 0..word.length) {
            val head = word.substring(0, i)
            val tail = word.substring(i)
            if (tail.isNotEmpty()) {
                add(head + tail.substring(1), PENALTY_DELETE)
                for (c in ALPHABET) {
                    add(head + c + tail.substring(1), if (i == 0) PENALTY_REPLACE_FIRST else PENALTY_REPLACE)
                }
            }
            if (tail.length > 1) {
                add(head + tail[1] + tail[0] + tail.substring(2), PENALTY_TRANSPOSE)
            }
            for (c in ALPHABET) {
                add(head + c + tail, if (c == '\'') PENALTY_APOSTROPHE else PENALTY_INSERT)
            }
        }
        return penalties.entries
            .mapNotNull { (candidate, penalty) ->
                val freq = frequencies[candidate] ?: return@mapNotNull null
                ScoredWord(candidate, freq - penalty)
            }
            .sortedWith(compareByDescending<ScoredWord> { it.score }.thenBy { it.word })
            .take(maxCount)
    }

    /**
     * Candidate words for the suggestion strip for the (lowercase) word being typed.
     * The typed word itself is included when it is a known word; when autocorrect
     * would replace it, the correction comes first and is marked auto-commit eligible.
     */
    fun suggestWords(word: String, maxCount: Int): List<Suggestion> {
        if (word.isEmpty() || maxCount <= 0) return emptyList()
        val correction = autocorrectWord(word)
        val scored = mutableMapOf<String, Int>()
        if (word.length >= MIN_CORRECTION_LENGTH) {
            for (candidate in corrections(word, maxCount * 2)) {
                scored[candidate.word] = candidate.score
            }
        }
        for (completion in prefixCompletions(word, maxCount * 2)) {
            val score = frequency(completion) - PENALTY_COMPLETION_PER_CHAR * (completion.length - word.length)
            val existing = scored[completion]
            if (existing == null || score > existing) scored[completion] = score
        }
        val ranked = scored.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
        val result = mutableListOf<Suggestion>()
        if (correction != null) {
            result.add(Suggestion(correction, isAutoCommitEligible = true))
        }
        if (contains(word) && word != correction) {
            result.add(Suggestion(word, isAutoCommitEligible = false))
        }
        for (candidate in ranked) {
            if (result.size >= maxCount) break
            if (candidate == correction || candidate == word) continue
            result.add(Suggestion(candidate, isAutoCommitEligible = false))
        }
        return result.take(maxCount)
    }

    /**
     * The word [word] (lowercase) should be auto-corrected to, or null to leave it
     * alone. Deliberately conservative: a missed correction can be tapped in the
     * strip, a wrong correction interrupts typing.
     */
    fun autocorrectWord(word: String): String? {
        if (word == "i") return "I"
        if (word.length < MIN_CORRECTION_LENGTH) return null
        val wordFreq = frequencies[word]

        // Missing-apostrophe contractions ("dont" -> "don't", "cant" -> "can't")
        // are corrected even though the typed form appears in the frequency list,
        // but only when the contraction is clearly more common ("ill" stays "ill").
        val apostropheVariant = apostropheVariantOf(word)
        if (apostropheVariant != null) {
            val variantFreq = frequency(apostropheVariant)
            if (variantFreq >= MIN_APOSTROPHE_VARIANT_FREQUENCY &&
                (wordFreq == null || variantFreq >= wordFreq + MIN_APOSTROPHE_FREQUENCY_GAP)
            ) {
                return apostropheVariant
            }
        }

        val candidates = corrections(word, 2)
        val best = candidates.firstOrNull() ?: return null
        return if (wordFreq == null) {
            // Unknown word (could be a name or another language): only correct
            // towards a common word that clearly beats the runner-up.
            val secondScore = candidates.getOrNull(1)?.score ?: 0
            if (best.score >= MIN_UNKNOWN_CORRECTION_SCORE &&
                best.score - secondScore >= MIN_UNKNOWN_CORRECTION_MARGIN
            ) {
                best.word
            } else {
                null
            }
        } else if (word.length <= SHORT_WORD_LENGTH) {
            // Short known words are only corrected on a transposition towards a
            // very common word ("teh" -> "the"); this protects short words from
            // other languages typed in Latin script (e.g. Bangla "vai", "ami").
            if (isTranspositionOf(word, best.word) &&
                wordFreq <= MAX_SHORT_WORD_FREQUENCY &&
                frequency(best.word) >= MIN_SHORT_CORRECTION_FREQUENCY
            ) {
                best.word
            } else {
                null
            }
        } else {
            // Known word: only correct when the correction is far more frequent,
            // which matches the low-frequency misspellings in the bundled list
            // ("recieve" -> "receive", "definately" -> "definitely").
            if (frequency(best.word) - wordFreq >= MIN_KNOWN_FREQUENCY_GAP &&
                best.score >= MIN_KNOWN_CORRECTION_SCORE
            ) {
                best.word
            } else {
                null
            }
        }
    }

    /**
     * Spell-check verdict for [word] as typed (any casing). Capitalized unknown
     * words are treated as names and all-caps unknowns as acronyms; neither is
     * flagged. Known words that autocorrect would replace are flagged as typos.
     */
    fun spellCheck(word: String): SpellVerdict {
        if (word.isEmpty() || word.any { !it.isLetter() && it != '\'' }) return SpellVerdict.Valid
        val lower = word.lowercase()
        if (contains(lower)) {
            val correction = autocorrectWord(lower)
            return if (correction != null && correction != lower) {
                SpellVerdict.Typo(listOf(correction))
            } else {
                SpellVerdict.Valid
            }
        }
        val isCapitalized = word.first().isUpperCase() && word.drop(1).none { it.isUpperCase() }
        val isAllCaps = word.length > 1 && word.all { !it.isLetter() || it.isUpperCase() }
        if (isCapitalized || isAllCaps) return SpellVerdict.Valid
        return SpellVerdict.Typo(corrections(lower, MAX_SPELL_SUGGESTIONS).map { it.word })
    }

    private fun apostropheVariantOf(word: String): String? {
        if ('\'' in word) return null
        var best: String? = null
        for (i in 1 until word.length) {
            val variant = word.substring(0, i) + "'" + word.substring(i)
            if (contains(variant) && (best == null || frequency(variant) > frequency(best))) {
                best = variant
            }
        }
        return best
    }

    private fun isTranspositionOf(word: String, candidate: String): Boolean {
        if (word.length != candidate.length) return false
        val diffs = word.indices.filter { word[it] != candidate[it] }
        return diffs.size == 2 &&
            diffs[1] == diffs[0] + 1 &&
            word[diffs[0]] == candidate[diffs[1]] &&
            word[diffs[1]] == candidate[diffs[0]]
    }

    data class ScoredWord(val word: String, val score: Int)

    data class Suggestion(val word: String, val isAutoCommitEligible: Boolean)

    sealed interface SpellVerdict {
        data object Valid : SpellVerdict
        data class Typo(val suggestions: List<String>) : SpellVerdict
    }

    companion object {
        private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz'"

        private const val PENALTY_TRANSPOSE = 0
        private const val PENALTY_APOSTROPHE = 0
        private const val PENALTY_DELETE = 4
        private const val PENALTY_INSERT = 4
        private const val PENALTY_REPLACE = 12
        private const val PENALTY_REPLACE_FIRST = 24
        private const val PENALTY_COMPLETION_PER_CHAR = 2

        private const val MIN_CORRECTION_LENGTH = 2
        private const val SHORT_WORD_LENGTH = 3
        private const val MAX_SHORT_WORD_FREQUENCY = 165
        private const val MIN_SHORT_CORRECTION_FREQUENCY = 245
        private const val MIN_KNOWN_FREQUENCY_GAP = 50
        private const val MIN_KNOWN_CORRECTION_SCORE = 200
        private const val MIN_UNKNOWN_CORRECTION_SCORE = 205
        private const val MIN_UNKNOWN_CORRECTION_MARGIN = 8
        private const val MIN_APOSTROPHE_VARIANT_FREQUENCY = 230
        private const val MIN_APOSTROPHE_FREQUENCY_GAP = 25
        private const val MAX_SPELL_SUGGESTIONS = 5

        /**
         * Small blocklist applied to generated candidates when the user enables
         * "Block possibly offensive words". The typed word itself is never filtered.
         */
        val POSSIBLY_OFFENSIVE_WORDS: Set<String> = setOf(
            "asshole", "bastard", "bitch", "bitches", "bullshit", "cock", "cunt",
            "dick", "fuck", "fucked", "fucker", "fucking", "motherfucker", "nigga",
            "nigger", "piss", "pussy", "shit", "shitty", "slut", "whore",
        )
    }
}

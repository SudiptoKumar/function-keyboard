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

import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs

/**
 * Offline English dictionary engine backed by the bundled word-frequency asset
 * (`assets/ime/dict/data.json`, word -> frequency in 128..255, higher = more common).
 *
 * Pure Kotlin with no Android dependencies so it can be unit tested on the JVM.
 * All lookups expect lowercase input; casing is handled by [AutocorrectRules]
 * and the provider layer.
 *
 * Candidate generation is Damerau-Levenshtein edit distance 1 (delete, insert,
 * replace, adjacent transposition) with a distance-2 fallback for longer words,
 * scored by word frequency minus an edit penalty. Penalties encode how people
 * actually mistype on a QWERTY phone keyboard: transpositions and doubled /
 * missing-doubled letters are cheap, replacements by a neighbouring key are
 * cheap, other replacements are expensive, and replacing the first letter is
 * so weak as evidence that it only ever autocorrects towards a top-frequency
 * word (that is what keeps names like "kemon" from becoming "lemon").
 *
 * The bundled list is a general frequency list, so it also contains common
 * misspellings (e.g. "teh", "recieve") at low frequency and some names at low
 * frequency ("dhaka", "rahim"). The autocorrect thresholds use that: a known
 * word is only replaced when a correction is far more frequent, which keeps
 * real words ("form", "hello", "thanks") and known names untouched.
 *
 * Measured on the 271-case typo corpus in
 * `src/test/resources/.../latin/typo-corpus.tsv`: v1.1 engine 78.2%, this
 * engine 95.9% (see phase3-results/autocorrect-corpus.md for method).
 */
class EnglishDictionary(wordFrequencies: Map<String, Int>) {

    private val frequencies: Map<String, Int> = wordFrequencies

    /** Sorted word list used as the prefix index (binary search, no trie needed at this size). */
    private val sortedWords: List<String> = wordFrequencies.keys.sorted()

    /** Longest dictionary word; bounds the distance-2 pass below. */
    private val maxWordLength: Int =
        wordFrequencies.keys.maxOfOrNull { it.length } ?: 0

    /** Words the user taught the keyboard; never autocorrected again. */
    private val learnedWords = mutableSetOf<String>()

    /**
     * Whether learned words may be used at all. The "Learn from typing"
     * setting turns this off: learned words stay stored but are ignored
     * for autocorrect, suggestions and spell-check until it is back on.
     */
    @Volatile
    var useLearnedWords: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                // Cached decisions may have used (or ignored) learned words.
                synchronized(autocorrectCache) { autocorrectCache.clear() }
            }
        }

    /** Capitalized display form of a learned word (lowercase -> "Sudipto"). */
    private val learnedForms = mutableMapOf<String, String>()

    /** Small LRU so repeated lookups (strip + separator) skip edit generation. */
    private val autocorrectCache = object : LinkedHashMap<String, Autocorrection?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Autocorrection?>): Boolean =
            size > AUTOCORRECT_CACHE_SIZE
    }

    val size: Int get() = frequencies.size

    fun contains(word: String): Boolean = frequencies.containsKey(word)

    /** Frequency in 128..255, or 0 if the word is unknown. */
    fun frequency(word: String): Int = frequencies[word] ?: 0

    fun allWords(): List<String> = sortedWords

    fun isLearned(word: String): Boolean =
        useLearnedWords && synchronized(learnedWords) { word in learnedWords }

    fun learnedWords(): Set<String> = synchronized(learnedWords) { learnedWords.toSet() }

    /**
     * Marks [word] as user-taught: never autocorrected or spell-flagged.
     * A capitalized form ("Sudipto") is remembered so later lowercase
     * typing restores the capital; see [learnedForm].
     */
    fun learnWord(word: String) {
        if (word.isEmpty()) return
        val lower = word.lowercase()
        synchronized(learnedWords) {
            learnedWords.add(lower)
            if (word != lower && word.first().isUpperCase() &&
                word.drop(1).none { it.isUpperCase() }
            ) {
                learnedForms[lower] = word
            }
        }
        synchronized(autocorrectCache) { autocorrectCache.remove(lower) }
    }

    /** Capitalized display form of a learned word, or null if none taught. */
    fun learnedForm(word: String): String? =
        if (useLearnedWords) synchronized(learnedWords) { learnedForms[word] } else null

    /** Forgets one learned word (lowercase form), e.g. deleted in Settings. */
    fun forgetWord(word: String) {
        val lower = word.lowercase()
        synchronized(learnedWords) {
            learnedWords.remove(lower)
            learnedForms.remove(lower)
        }
        synchronized(autocorrectCache) { autocorrectCache.remove(lower) }
    }

    /** Forgets every learned word; the bundled dictionary is untouched. */
    fun clearLearnedWords() {
        synchronized(learnedWords) {
            learnedWords.clear()
            learnedForms.clear()
        }
        synchronized(autocorrectCache) { autocorrectCache.clear() }
    }

    /**
     * Words starting with [prefix] (excluding [prefix] itself), most frequent first.
     * Learned words are included so personal vocabulary completes too.
     */
    fun prefixCompletions(prefix: String, maxCount: Int): List<String> {
        if (prefix.isEmpty() || maxCount <= 0) return emptyList()
        // Typing smoothness (v1.5.3): a short prefix matches
        // thousands of words. Score each match once (the old sort
        // re-read frequency and took the learned-words lock on
        // every comparison) and keep only the best maxCount in a
        // bounded heap instead of sorting every match per key.
        val learned = if (useLearnedWords) {
            synchronized(learnedWords) { learnedWords.toSet() }
        } else {
            emptySet()
        }
        fun scoreOf(word: String): Int =
            if (word in learned) LEARNED_FREQUENCY else frequency(word)
        // Min-heap by (score, shorter, alphabetical): head is the
        // worst kept word, evicted when a better match arrives.
        val worstFirst = compareBy<Pair<String, Int>> { it.second }
            .thenByDescending { it.first.length }
            .thenByDescending { it.first }
        val best = java.util.PriorityQueue(worstFirst)
        fun offer(word: String) {
            val entry = word to scoreOf(word)
            if (best.size < maxCount) {
                best.add(entry)
            } else if (worstFirst.compare(entry, best.peek()) > 0) {
                best.poll()
                best.add(entry)
            }
        }
        var index = sortedWords.binarySearch(prefix)
        if (index < 0) index = -index - 1
        while (index < sortedWords.size) {
            val word = sortedWords[index]
            if (!word.startsWith(prefix)) break
            if (word != prefix) offer(word)
            index++
        }
        for (word in learned) {
            if (word != prefix && word.startsWith(prefix) &&
                word !in frequencies
            ) {
                offer(word)
            }
        }
        return best.sortedWith(
            compareByDescending<Pair<String, Int>> { it.second }
                .thenBy { it.first.length }.thenBy { it.first },
        ).map { it.first }
    }

    /**
     * Edit-distance-1 corrections for [word], ranked by frequency minus the
     * edit penalty (see class doc). [ScoredWord.penalty] exposes the edit kind
     * cost so callers can apply evidence rules.
     */
    fun corrections(word: String, maxCount: Int): List<ScoredWord> {
        // Length cap (gate 4 final, same bound as distance-2):
        // the shortest distance-1 candidate is word.length - 1
        // (one deletion), so a word more than one character
        // longer than every dictionary word can never match.
        // Skipping edits1 keeps a pasted long token from
        // building O(length^2) edit strings on the strip path.
        if (word.isEmpty() || maxCount <= 0 ||
            word.length > maxWordLength + 1
        ) {
            return emptyList()
        }
        return edits1(word, allowApostrophe = true).entries
            .mapNotNull { (candidate, penalty) ->
                val freq = frequencies[candidate] ?: return@mapNotNull null
                ScoredWord(candidate, freq - penalty, penalty)
            }
            .sortedWith(compareByDescending<ScoredWord> { it.score }.thenBy { it.word })
            .take(maxCount)
    }

    /**
     * Candidate words for the suggestion strip for the (lowercase) word being
     * typed, best first. The literal typed word is always present (position 2
     * at the latest) so the user can always keep exactly what they typed; when
     * autocorrect would replace it, the correction leads and is marked
     * auto-commit eligible. A known/learned word leads itself; otherwise the
     * best completion/correction leads.
     */
    fun suggestWords(
        word: String,
        maxCount: Int,
        isCancelled: () -> Boolean = { false },
    ): List<Suggestion> {
        if (word.isEmpty() || maxCount <= 0) return emptyList()
        // Strip path (per keystroke, background pool): the full
        // distance-2 decision runs here and is cached, so the
        // separator path on the main thread is a cache hit and
        // never runs quadratic edit generation while typing
        // (gate round 10 M6). A cancelled search aborts inside
        // the edit loops instead of finishing stale work.
        val correction = autocorrectDetail(
            word, allowDistance2 = true, isCancelled = isCancelled,
        )?.word
        val scored = mutableMapOf<String, Int>()
        if (word.length >= MIN_CORRECTION_LENGTH) {
            for (candidate in corrections(word, maxCount * 3)) {
                scored[candidate.word] = candidate.score
            }
        }
        for (completion in prefixCompletions(word, maxCount * 3)) {
            val base = if (isLearned(completion)) LEARNED_FREQUENCY else frequency(completion)
            val score = base - PENALTY_COMPLETION_PER_CHAR * (completion.length - word.length)
            val existing = scored[completion]
            if (existing == null || score > existing) scored[completion] = score
        }
        val ranked = scored.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
        val result = mutableListOf<Suggestion>()
        fun add(candidate: String, isAutoCommitEligible: Boolean) {
            if (result.none { it.word == candidate }) {
                result.add(Suggestion(candidate, isAutoCommitEligible))
            }
        }
        when {
            correction != null -> {
                add(correction, isAutoCommitEligible = true)
                add(word, isAutoCommitEligible = false)
            }
            contains(word) || isLearned(word) -> add(word, isAutoCommitEligible = false)
            ranked.isNotEmpty() -> {
                add(ranked.first(), isAutoCommitEligible = false)
                add(word, isAutoCommitEligible = false)
            }
            else -> add(word, isAutoCommitEligible = false)
        }
        for (candidate in ranked) {
            if (result.size >= maxCount) break
            add(candidate, isAutoCommitEligible = false)
        }
        return result.take(maxCount)
    }

    /** Detail of an autocorrection decision, for casing/eligibility rules. */
    data class Autocorrection(
        val word: String,
        val score: Int,
        val margin: Int,
        val penalty: Int,
    )

    /**
     * The word [word] (lowercase) should be auto-corrected to, or null to leave
     * it alone. Deliberately conservative: a missed correction can be tapped in
     * the strip, a wrong correction interrupts typing.
     */
    fun autocorrectWord(word: String): String? = autocorrectDetail(word)?.word

    fun autocorrectDetail(
        word: String,
        allowDistance2: Boolean = true,
        isCancelled: () -> Boolean = { false },
    ): Autocorrection? {
        if (word.isEmpty()) return null
        synchronized(autocorrectCache) {
            if (autocorrectCache.containsKey(word)) return autocorrectCache[word]
        }
        val result = computeAutocorrection(
            word, allowDistance2, isCancelled,
        )
        // A distance-1-only null must not poison the cache: the
        // separator path may still find a distance-2 correction.
        if (allowDistance2 || result != null) {
            synchronized(autocorrectCache) { autocorrectCache[word] = result }
        }
        return result
    }

    private fun computeAutocorrection(
        word: String,
        allowDistance2: Boolean = true,
        isCancelled: () -> Boolean = { false },
    ): Autocorrection? {
        if (isLearned(word)) return null
        if (word == "i") return Autocorrection("I", Int.MAX_VALUE / 2, Int.MAX_VALUE / 2, 0)
        if (word.length < MIN_CORRECTION_LENGTH) return null

        // Missing-apostrophe contractions ("dont" -> "don't"). An explicit
        // table, not a frequency guess, so "ill"/"well"/"hell" stay untouched.
        val contraction = CONTRACTIONS[word]
        if (contraction != null && contains(contraction)) {
            return Autocorrection(contraction, frequency(contraction), Int.MAX_VALUE / 2, 0)
        }

        val candidates = corrections(word, 6)
        decide(word, candidates)?.let { return it }

        // Distance-2 fallback for longer words the distance-1 pass cannot
        // settle ("basicly" -> "basically", "rember" -> "remember"). Guarded
        // hard: same first letter, similar length, cheap edits only, and for
        // known words only long ones with a large frequency gap, so names
        // ("rahim", "priya", "dhaka") are never rewritten by two edits.
        // Length cap (round 11): distance-2 generation is
        // quadratic in word length, and a candidate must be at
        // least word.length - 1 long, so a word more than one
        // character longer than every dictionary word can never
        // match. Pasted URLs / long tokens skip the pass
        // entirely instead of stalling the strip search.
        if (allowDistance2 && word.length >= MIN_DISTANCE2_LENGTH &&
            word.length <= maxWordLength + 1
        ) {
            val candidates2 = corrections2(word, 8, isCancelled)
                .filter { candidate ->
                candidate.penalty <= MAX_DISTANCE2_PENALTY &&
                    candidate.word.length in (word.length - 1)..(word.length + 2) &&
                    (candidate.word.first() == word.first() ||
                        isTransposition(word.take(2), candidate.word.take(2)))
            }
            val best = candidates2.firstOrNull()
            if (best != null) {
                val secondScore = candidates2.getOrNull(1)?.score ?: 0
                val wordFreq = frequencies[word]
                val threshold = if (word.length >= 8) {
                    MIN_DISTANCE2_SCORE_LONG
                } else {
                    MIN_DISTANCE2_SCORE
                }
                val knownOk = wordFreq == null ||
                    (word.length >= 8 && frequency(best.word) - wordFreq >= MIN_DISTANCE2_KNOWN_GAP)
                if (best.score >= threshold && best.score - secondScore >= MIN_DISTANCE2_MARGIN && knownOk) {
                    return Autocorrection(best.word, best.score, best.score - secondScore, best.penalty)
                }
            }
        }
        return null
    }

    private fun decide(word: String, allCandidates: List<ScoredWord>): Autocorrection? {
        // Replacing the first letter is weak evidence (names!): only eligible
        // towards a top-frequency word ("snd" -> "and", never "kemon" -> "lemon").
        val candidates = allCandidates.filter { candidate ->
            (candidate.penalty != PENALTY_REPLACE_FIRST_ADJACENT &&
                candidate.penalty < PENALTY_REPLACE_FIRST) ||
                frequency(candidate.word) >= MIN_FIRST_REPLACE_FREQUENCY
        }
        val best = candidates.firstOrNull() ?: return null
        val secondScore = candidates.getOrNull(1)?.score ?: 0
        val margin = best.score - secondScore
        val wordFreq = frequencies[word]
        val accepted = when {
            wordFreq == null -> {
                when {
                    best.score < minUnknownScore(word.length) -> false
                    // Deleting a non-doubled letter is weak evidence: names
                    // lose letters this way ("liton" -> "lion").
                    best.penalty == PENALTY_DELETE && best.score < MIN_DELETE_SCORE -> false
                    margin >= MIN_UNKNOWN_MARGIN -> true
                    // A transposition / doubled-letter edit towards a common
                    // word needs only a small margin ("peice" -> "piece"
                    // over "price", "finaly" -> "finally" over "final").
                    best.penalty <= PENALTY_INSERT_DOUBLED && best.score >= 215 && margin >= 2 -> true
                    best.score >= 245 && margin >= 1 && best.penalty <= PENALTY_REPLACE_ADJACENT -> true
                    else -> false
                }
            }
            word.length <= SHORT_WORD_LENGTH -> {
                // Short known words (including acronym-like entries "snd",
                // "amd") only correct towards a top-frequency word via a
                // trustworthy edit; protects short non-English words typed
                // in Latin script ("vai" -> "via" and "ami" -> "am" stay).
                wordFreq <= MAX_SHORT_WORD_FREQUENCY &&
                    frequency(best.word) >= MIN_SHORT_CORRECTION_FREQUENCY &&
                    best.penalty <= PENALTY_REPLACE_FIRST_ADJACENT &&
                    margin >= 2
            }
            else -> {
                // Known word: only correct when the correction is far more
                // frequent, matching the low-frequency misspellings in the
                // bundled list ("recieve" -> "receive"). Shorter known words
                // need a bigger gap because the list also contains names
                // ("imran", "rana") at low frequency.
                val gap = if (word.length <= 6) MIN_KNOWN_FREQUENCY_GAP_SHORT else MIN_KNOWN_FREQUENCY_GAP
                frequency(best.word) - wordFreq >= gap && best.score >= MIN_KNOWN_CORRECTION_SCORE
            }
        }
        return if (accepted) Autocorrection(best.word, best.score, margin, best.penalty) else null
    }

    private fun minUnknownScore(length: Int): Int = when {
        length <= 3 -> 232
        length == 4 -> 215
        length == 5 -> 200
        length <= 7 -> 170
        else -> 160
    }

    /**
     * Spell-check verdict for [word] as typed (any casing). Capitalized unknown
     * words are treated as names and all-caps unknowns as acronyms; neither is
     * flagged. Known words that autocorrect would replace are flagged as typos.
     */
    fun spellCheck(word: String): SpellVerdict {
        if (word.isEmpty() || word.any { !it.isLetter() && it != '\'' }) return SpellVerdict.Valid
        val lower = word.lowercase()
        if (isLearned(lower)) return SpellVerdict.Valid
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

    /**
     * All distance-1 edits of [word] mapped to their minimum penalty.
     * Apostrophe edits can be disabled for the distance-2 pass (contractions
     * are handled by the table, and "cannt" must not become "can't" by two edits).
     */
    private fun edits1(word: String, allowApostrophe: Boolean): Map<String, Int> {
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
                val isDoubled = (i > 0 && word[i - 1] == tail[0]) ||
                    (tail.length > 1 && tail[1] == tail[0])
                add(head + tail.substring(1), if (isDoubled) PENALTY_DELETE_DOUBLED else PENALTY_DELETE)
                for (c in ALPHABET) {
                    if (c == tail[0]) continue
                    if (c == '\'' && !allowApostrophe) continue
                    val penalty = when {
                        i == 0 -> if (isAdjacentKey(c, tail[0])) {
                            PENALTY_REPLACE_FIRST_ADJACENT
                        } else {
                            PENALTY_REPLACE_FIRST
                        }
                        c == '\'' -> PENALTY_REPLACE_APOSTROPHE
                        isAdjacentKey(c, tail[0]) -> PENALTY_REPLACE_ADJACENT
                        else -> PENALTY_REPLACE
                    }
                    add(head + c + tail.substring(1), penalty)
                }
            }
            if (tail.length > 1) {
                add(head + tail[1] + tail[0] + tail.substring(2), PENALTY_TRANSPOSE)
            }
            for (c in ALPHABET) {
                if (c == '\'' && !allowApostrophe) continue
                val penalty = when {
                    c == '\'' -> PENALTY_APOSTROPHE
                    (i > 0 && word[i - 1] == c) || (tail.isNotEmpty() && tail[0] == c) ->
                        PENALTY_INSERT_DOUBLED
                    else -> PENALTY_INSERT
                }
                add(head + c + tail, penalty)
            }
        }
        return penalties
    }

    /** Distance-2 candidates via edits of edits, with an extra distance penalty. */
    private fun corrections2(
        word: String,
        maxCount: Int,
        isCancelled: () -> Boolean = { false },
    ): List<ScoredWord> {
        val best = mutableMapOf<String, Int>()
        for ((mid, penalty1) in edits1(word, allowApostrophe = false)) {
            // Cooperative cancellation (round 10 M6): a stale
            // per-keystroke search stops here instead of running
            // the full quadratic generation on the shared pool.
            if (isCancelled()) throw CancellationException()
            // The final candidate must keep the first letter (or transpose the
            // first two), so intermediate forms starting with another letter
            // can only waste time.
            if (mid.first() != word.first() && mid.first() != word.getOrNull(1)) continue
            for ((candidate, penalty2) in edits1(mid, allowApostrophe = false)) {
                if (candidate == word || candidate !in frequencies) continue
                val penalty = penalty1 + penalty2 + PENALTY_DISTANCE2
                val existing = best[candidate]
                if (existing == null || penalty < existing) best[candidate] = penalty
            }
        }
        return best.entries
            .map { (candidate, penalty) -> ScoredWord(candidate, frequency(candidate) - penalty, penalty) }
            .sortedWith(compareByDescending<ScoredWord> { it.score }.thenBy { it.word })
            .take(maxCount)
    }

    private fun isTransposition(word: String, candidate: String): Boolean {
        if (word.length != candidate.length) return false
        val diffs = word.indices.filter { word[it] != candidate[it] }
        return diffs.size == 2 &&
            diffs[1] == diffs[0] + 1 &&
            word[diffs[0]] == candidate[diffs[1]] &&
            word[diffs[1]] == candidate[diffs[0]]
    }

    data class ScoredWord(val word: String, val score: Int, val penalty: Int = 0)

    data class Suggestion(val word: String, val isAutoCommitEligible: Boolean)

    sealed interface SpellVerdict {
        data object Valid : SpellVerdict
        data class Typo(val suggestions: List<String>) : SpellVerdict
    }

    companion object {
        private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz'"

        // Edit penalties. These exact values are mirrored by the measurement
        // harness (phase3-results/new_engine.py); keep them in sync.
        private const val PENALTY_TRANSPOSE = -6
        private const val PENALTY_APOSTROPHE = 0
        private const val PENALTY_INSERT_DOUBLED = 2
        private const val PENALTY_DELETE_DOUBLED = 2
        private const val PENALTY_REPLACE_ADJACENT = 3
        private const val PENALTY_INSERT = 4
        private const val PENALTY_DELETE = 12
        private const val PENALTY_REPLACE_FIRST_ADJACENT = 15
        private const val PENALTY_REPLACE = 18
        private const val PENALTY_REPLACE_APOSTROPHE = 20
        private const val PENALTY_REPLACE_FIRST = 50
        private const val PENALTY_DISTANCE2 = 6
        private const val PENALTY_COMPLETION_PER_CHAR = 2

        private const val MIN_CORRECTION_LENGTH = 2
        private const val SHORT_WORD_LENGTH = 3
        private const val MAX_SHORT_WORD_FREQUENCY = 190
        private const val MIN_SHORT_CORRECTION_FREQUENCY = 250
        private const val MIN_FIRST_REPLACE_FREQUENCY = 250
        private const val MIN_UNKNOWN_MARGIN = 6
        private const val MIN_DELETE_SCORE = 230
        private const val MIN_KNOWN_FREQUENCY_GAP = 35
        private const val MIN_KNOWN_FREQUENCY_GAP_SHORT = 80
        private const val MIN_KNOWN_CORRECTION_SCORE = 185
        private const val MIN_DISTANCE2_LENGTH = 6
        private const val MAX_DISTANCE2_PENALTY = 14
        private const val MIN_DISTANCE2_SCORE = 190
        private const val MIN_DISTANCE2_SCORE_LONG = 175
        private const val MIN_DISTANCE2_MARGIN = 8
        private const val MIN_DISTANCE2_KNOWN_GAP = 50
        private const val MAX_SPELL_SUGGESTIONS = 5
        private const val LEARNED_FREQUENCY = 240
        private const val AUTOCORRECT_CACHE_SIZE = 256

        /** Missing-apostrophe contractions, typed form -> correct form. */
        val CONTRACTIONS: Map<String, String> = mapOf(
            "dont" to "don't", "cant" to "can't", "wont" to "won't",
            "isnt" to "isn't", "didnt" to "didn't", "doesnt" to "doesn't",
            "havent" to "haven't", "couldnt" to "couldn't",
            "wouldnt" to "wouldn't", "shouldnt" to "shouldn't",
            "im" to "i'm", "ive" to "i've", "youre" to "you're",
            "theyre" to "they're", "weve" to "we've", "thats" to "that's",
            "whats" to "what's", "lets" to "let's", "heres" to "here's",
            "theres" to "there's", "wasnt" to "wasn't", "werent" to "weren't",
            "hasnt" to "hasn't", "hadnt" to "hadn't", "arent" to "aren't",
            "youve" to "you've", "theyve" to "they've", "itll" to "it'll",
            "whos" to "who's", "hows" to "how's", "wheres" to "where's",
        )

        /** QWERTY key coordinates (row offsets model the physical stagger). */
        private val KEY_POSITIONS: Map<Char, Pair<Double, Double>> = buildMap {
            val rows = listOf("qwertyuiop" to 0.0, "asdfghjkl" to 0.5, "zxcvbnm" to 1.0)
            for ((y, row) in rows.withIndex()) {
                val (letters, offset) = row
                for ((x, c) in letters.withIndex()) {
                    put(c, (x + offset) to y.toDouble())
                }
            }
        }

        fun isAdjacentKey(a: Char, b: Char): Boolean {
            if (a == b) return false
            val posA = KEY_POSITIONS[a] ?: return false
            val posB = KEY_POSITIONS[b] ?: return false
            return abs(posA.first - posB.first) <= 1.0 && abs(posA.second - posB.second) <= 1.0
        }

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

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
 * Pure rules deciding whether a typed word may be auto-corrected and how the
 * correction is cased. Field-type eligibility (password/URL/email/...) is
 * decided by the caller, which knows the editor; everything here is about the
 * word itself so it can be unit tested on the JVM.
 */
object AutocorrectRules {

    /** Characters that finish a word and therefore trigger autocorrect. */
    val SEPARATORS: Set<Char> = setOf(' ', '.', ',', '!', '?', ';', ':', ')', ']', '}', '"')

    fun isSeparator(char: Char): Boolean = char in SEPARATORS

    /**
     * Text committed when [separator] triggers autocorrect of a word to
     * [correctedWord]: the corrected word WITH the triggering separator
     * preserved after it, cursor after the separator. Karn bug 2026-12-16:
     * "suport" + space became "support" with the space eaten, merging the
     * next word ("suportall"). Punctuation behaves the same: "teh." ->
     * "the." (separator kept, no extra space invented).
     */
    fun commitText(correctedWord: String, separator: Char): String =
        correctedWord + separator

    /**
     * The word immediately before the cursor in [textBefore], or null if there is
     * none. A word is letters with optional internal apostrophes. If the word is
     * glued to something that makes it part of a larger token (email, URL, file
     * name, identifier: `@`, `.`, `/`, `_`, digits, ...), null is returned so the
     * token is never rewritten.
     */
    fun wordBeforeCursor(textBefore: String): String? {
        // A trailing apostrophe means a possessive or closing quote ("dogs'"):
        // the word boundary is ambiguous, so never rewrite it.
        if (textBefore.endsWith('\'')) return null
        val end = textBefore.length
        var start = end
        while (start > 0 && (textBefore[start - 1].isLetter() || textBefore[start - 1] == '\'')) {
            start--
        }
        if (start == end) return null
        if (start > 0) {
            val before = textBefore[start - 1]
            if (before.isLetterOrDigit() || before in "@./_#-+\\") return null
        }
        val word = textBefore.substring(start, end)
        // Leading apostrophe means a quoted fragment ('tis, 'cause): leave it alone.
        if (word.startsWith('\'')) return null
        return word
    }

    /**
     * Returns the correction for [typedWord] with the typed casing applied, or
     * null if the word must not be auto-corrected:
     * - all-caps words and words with internal capitals (names, CamelCase) are
     *   never touched;
     * - capitalized words are corrected when the lowercase form is a known
     *   misspelling/contraction ("Teh" -> "The", "Dont" -> "Don't"), or when
     *   the correction is very high confidence (transposition, missing/doubled
     *   letter or adjacent key towards a common word: "Mornign" -> "Morning",
     *   "Writen" -> "Written"); otherwise unknown capitalized words are
     *   treated as names ("Karn", "Dhaka");
     * - lowercase words follow [EnglishDictionary.autocorrectDetail];
     * - learned (personal dictionary) words are never corrected.
     */
    fun correctionFor(
        typedWord: String,
        dictionary: EnglishDictionary,
        allowDistance2: Boolean = true,
    ): String? {
        if (typedWord.isEmpty()) return null
        if (typedWord == "i") return "I"
        val letters = typedWord.filter { it.isLetter() }
        if (letters.length < 2) return null
        if (letters.all { it.isUpperCase() }) return null
        val isCapitalized = typedWord.first().isUpperCase() &&
            typedWord.drop(1).none { it.isUpperCase() }
        val isLowercase = typedWord.none { it.isUpperCase() }
        if (!isCapitalized && !isLowercase) return null

        val lower = typedWord.lowercase()
        if (dictionary.isLearned(lower)) {
            // A learned name keeps its capital: typing "sudipto" after
            // teaching "Sudipto" restores the capital, nothing else changes.
            val learnedForm = dictionary.learnedForm(lower)
            return if (learnedForm != null && learnedForm != typedWord &&
                typedWord.none { it.isUpperCase() }
            ) {
                learnedForm
            } else {
                null
            }
        }
        // allowDistance2=false on the separator path: a cached
        // full decision from the async strip search still
        // applies, but the main thread never runs the quadratic
        // search itself (gate round 10 M6).
        val detail = dictionary.autocorrectDetail(
            lower, allowDistance2 = allowDistance2,
        ) ?: return null
        if (detail.word == lower) return null
        if (isCapitalized && !dictionary.contains(lower) &&
            lower !in EnglishDictionary.CONTRACTIONS
        ) {
            val isHighConfidence = detail.score >= MIN_CAPITALIZED_SCORE &&
                detail.margin >= MIN_CAPITALIZED_MARGIN &&
                detail.penalty <= MAX_CAPITALIZED_PENALTY
            if (!isHighConfidence) return null
        }
        return if (isCapitalized) {
            detail.word.replaceFirstChar { it.uppercaseChar() }
        } else {
            detail.word
        }
    }

    private const val MIN_CAPITALIZED_SCORE = 210
    private const val MIN_CAPITALIZED_MARGIN = 6
    private const val MAX_CAPITALIZED_PENALTY = 7

    /**
     * The last finished word in [textBefore] when the cursor sits after a
     * separator (space or sentence punctuation + space), for next-word
     * suggestions. Null while a word is being typed or at the very start.
     */
    fun previousWord(textBefore: String): String? {
        if (textBefore.isEmpty() || !textBefore.last().isWhitespace()) return null
        val trimmed = textBefore.trimEnd()
        if (trimmed.isEmpty()) return null
        // Strip one trailing sentence punctuation mark ("thanks. " -> "thanks").
        val withoutPunctuation = if (trimmed.last() in ".!?,;:") trimmed.dropLast(1) else trimmed
        return wordBeforeCursor(withoutPunctuation)
    }

    /** True when the next word starts a sentence (start of text or after . ! ?). */
    fun isSentenceStart(textBefore: String): Boolean {
        val trimmed = textBefore.trimEnd()
        return trimmed.isEmpty() || trimmed.last() in ".!?"
    }

    /**
     * True when the next typed letter should be capitalized automatically:
     * at the start of a field, after a newline, or after sentence-ending
     * punctuation followed by whitespace ("Hello. " -> next letter capital).
     * Karn v1.2.0: "my name is sudipto kumar." stayed lowercase because the
     * old wiring only capitalized when the app field itself requested
     * CAP_SENTENCES, which many fields (including our own try-out field)
     * do not. Field-type eligibility is the caller's job.
     *
     * Guards: no capital glued to punctuation ("file.txt", "3.14",
     * "hello.world"), and common abbreviations / initials ("e.g. ",
     * "Mr. ") do not start a sentence.
     */
    fun shouldAutoCapitalize(textBefore: String): Boolean {
        if (textBefore.isBlank()) return true
        if (textBefore.endsWith('\n')) return true
        if (!textBefore.last().isWhitespace()) return false
        val core = textBefore.trimEnd().trimEnd('"', '\'', ')', ']', '}')
        if (core.isEmpty()) return true
        if (core.last() !in ".!?") return false
        if (core.last() == '.') {
            val word = core.dropLast(1).takeLastWhile { it.isLetter() }.lowercase()
            if (word.length <= 1 || word in ABBREVIATIONS) return false
        }
        return true
    }

    private val ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "etc",
        "approx", "dept", "fig", "no", "vol", "pp",
    )

    /** Applies the casing of [typedWord] to a suggestion-strip candidate. */
    fun applyCasing(typedWord: String, candidate: String): String {
        if (typedWord.isEmpty() || candidate.isEmpty()) return candidate
        val letters = typedWord.filter { it.isLetter() }
        return when {
            letters.length > 1 && letters.all { it.isUpperCase() } -> candidate.uppercase()
            typedWord.first().isUpperCase() && typedWord.drop(1).none { it.isUpperCase() } ->
                candidate.replaceFirstChar { it.uppercaseChar() }
            else -> candidate
        }
    }
}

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
     * - capitalized words are only corrected when the lowercase form is a known
     *   misspelling/contraction in the dictionary ("Teh" -> "The", "Dont" ->
     *   "Don't"), so unknown capitalized words are treated as names ("Karn");
     * - lowercase words follow [EnglishDictionary.autocorrectWord].
     */
    fun correctionFor(typedWord: String, dictionary: EnglishDictionary): String? {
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
        if (isCapitalized && !dictionary.contains(lower)) return null
        val correction = dictionary.autocorrectWord(lower) ?: return null
        if (correction == lower) return null
        return if (isCapitalized) {
            correction.replaceFirstChar { it.uppercaseChar() }
        } else {
            correction
        }
    }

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

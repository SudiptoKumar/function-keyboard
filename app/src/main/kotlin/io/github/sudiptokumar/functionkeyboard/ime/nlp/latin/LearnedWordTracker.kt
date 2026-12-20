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
 * Personal-dictionary learning rules, pure Kotlin for JVM unit tests.
 *
 * A word becomes learned (never autocorrected again, offered in the strip,
 * spell-check valid) when either:
 * - the user undoes an autocorrect of it with an immediate backspace
 *   ([recordUndo] — the strongest possible signal, learns at once), or
 * - the user finishes typing it as-is [LEARN_THRESHOLD] times
 *   ([recordKept]).
 *
 * Persistence is the caller's job: learned words go to the user dictionary
 * (visible/editable in Settings > Dictionary), the in-progress counts are
 * serialized with [serializeCounts] to a small private file. When a word is
 * learned its count entry is dropped, so deleting it from the user dictionary
 * in Settings is respected instead of being resurrected from the counts file.
 */
class LearnedWordTracker {

    private val learned = mutableSetOf<String>()
    private val learnedForms = mutableMapOf<String, String>()
    private val keptCounts = mutableMapOf<String, Int>()

    @Synchronized
    fun isLearned(word: String): Boolean = normalize(word)?.let { it in learned } ?: false

    @Synchronized
    fun learnedWords(): Set<String> = learned.toSet()

    /** Capitalized display form taught for [word], e.g. "Sudipto". */
    @Synchronized
    fun learnedForm(word: String): String? =
        normalize(word)?.let { learnedForms[it] }

    private fun rememberForm(word: String, normalized: String) {
        val trimmed = word.trim()
        if (trimmed != normalized && trimmed.firstOrNull()?.isUpperCase() == true &&
            trimmed.drop(1).none { it.isUpperCase() }
        ) {
            learnedForms[normalized] = trimmed
        }
    }

    /** Seeds the learned set from persistent storage (user dictionary). */
    @Synchronized
    fun setLearned(words: Collection<String>) {
        learned.clear()
        learnedForms.clear()
        for (word in words) {
            normalize(word)?.let {
                learned.add(it)
                rememberForm(word, it)
            }
        }
        keptCounts.keys.removeAll(learned)
    }

    /**
     * Records that [word] was finished exactly as typed (no correction was
     * applied). Returns true when this call made the word learned.
     */
    @Synchronized
    fun recordKept(word: String): Boolean {
        val normalized = normalize(word) ?: return false
        rememberForm(word, normalized)
        if (normalized in learned) return false
        val count = (keptCounts[normalized] ?: 0) + 1
        return if (count >= LEARN_THRESHOLD) {
            keptCounts.remove(normalized)
            learned.add(normalized)
            rememberForm(word, normalized)
            true
        } else {
            keptCounts[normalized] = count
            false
        }
    }

    /**
     * Records that the user undid an autocorrect of [word]. Learns immediately;
     * returns true when the word was not already learned.
     */
    @Synchronized
    fun recordUndo(word: String): Boolean {
        val normalized = normalize(word) ?: return false
        keptCounts.remove(normalized)
        rememberForm(word, normalized)
        return learned.add(normalized)
    }

    /**
     * Forgets one word completely: learned state, taught form and any
     * in-progress count. Returns true when anything was forgotten.
     */
    @Synchronized
    fun forget(word: String): Boolean {
        val normalized = normalize(word) ?: return false
        val wasLearned = learned.remove(normalized)
        learnedForms.remove(normalized)
        val hadCount = keptCounts.remove(normalized) != null
        return wasLearned || hadCount
    }

    /** Forgets every learned word and every in-progress count. */
    @Synchronized
    fun forgetAll() {
        learned.clear()
        learnedForms.clear()
        keptCounts.clear()
    }

    /** In-progress kept-word counts (the learned frequencies). */
    @Synchronized
    fun keptCounts(): Map<String, Int> = keptCounts.toMap()

    /** Counts file format: one `word=count` per line. */
    @Synchronized
    fun serializeCounts(): String =
        keptCounts.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}=${it.value}" }

    @Synchronized
    fun deserializeCounts(serialized: String) {
        keptCounts.clear()
        for (line in serialized.lineSequence()) {
            val separator = line.lastIndexOf('=')
            if (separator <= 0) continue
            val word = normalize(line.substring(0, separator)) ?: continue
            val count = line.substring(separator + 1).toIntOrNull() ?: continue
            if (word !in learned && count in 1 until LEARN_THRESHOLD) {
                keptCounts[word] = count
            }
        }
    }

    private fun normalize(word: String): String? {
        val normalized = word.trim().lowercase()
        if (normalized.length < 2) return null
        if (normalized.any { !it.isLetter() && it != '\'' }) return null
        if (normalized.startsWith('\'') || normalized.endsWith('\'')) return null
        return normalized
    }

    companion object {
        const val LEARN_THRESHOLD = 3
    }
}

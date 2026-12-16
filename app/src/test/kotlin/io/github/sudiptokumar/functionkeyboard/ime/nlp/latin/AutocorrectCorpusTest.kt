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
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * Typo-corpus regression test against the real bundled dictionary.
 *
 * Corpus: `typo-corpus.tsv` test resource (271 cases: transpositions,
 * missing/extra letters, adjacent-key substitutions, phonetic spellings,
 * contractions, capitalization, phrases, and "keep" cases that must never be
 * rewritten). Phrase rows correct only the final word, matching how the
 * typing path autocorrects one finished word at a time.
 *
 * History (same corpus, same dictionary): v1.1 engine 212/271 = 78.2%,
 * v1.2 engine 260/271 = 95.9% with all 28 keep cases intact. The assertion
 * floor leaves a little room for dictionary updates without letting the
 * engine silently regress.
 */
class AutocorrectCorpusTest : FunSpec({

    val dictionary = EnglishDictionary(loadBundledFrequencies())
    val corpus = loadCorpus()

    test("corpus has at least 200 cases") {
        (corpus.size >= 200) shouldBe true
    }

    test("autocorrect pass rate stays at or above 94%") {
        val failures = mutableListOf<String>()
        var passed = 0
        for ((category, typed, expected) in corpus) {
            val words = typed.split(" ")
            val corrected = AutocorrectRules.correctionFor(words.last(), dictionary)
            val got = (words.dropLast(1) + (corrected ?: words.last())).joinToString(" ")
            if (got == expected) {
                passed++
            } else {
                failures.add("[$category] '$typed' -> '$got' (want '$expected')")
            }
        }
        val rate = passed.toDouble() / corpus.size
        println("Autocorrect corpus: $passed/${corpus.size} = ${rate * 100}%")
        failures.forEach { println("  FAIL $it") }
        rate shouldBeGreaterThanOrEqual 0.94
    }

    test("keep cases are never rewritten") {
        for ((category, typed, expected) in corpus) {
            if (category != "keep") continue
            val corrected = AutocorrectRules.correctionFor(typed, dictionary)
            (corrected ?: typed) shouldBe expected
        }
    }

    test("literal typed word is always within the first three suggestions") {
        for ((_, typed, _) in corpus) {
            val word = typed.split(" ").last().lowercase()
            if (word.length < 2) continue
            val suggestions = dictionary.suggestWords(word, 8).map { it.word }
            (word in suggestions.take(3)) shouldBe true
        }
    }
})

private data class CorpusCase(val category: String, val typed: String, val expected: String)

private fun loadCorpus(): List<CorpusCase> {
    val stream = AutocorrectCorpusTest::class.java.getResourceAsStream(
        "/io/github/sudiptokumar/functionkeyboard/ime/nlp/latin/typo-corpus.tsv",
    ) ?: error("typo-corpus.tsv test resource not found")
    return stream.bufferedReader().readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line ->
            val (category, typed, expected) = line.split("\t")
            CorpusCase(category, typed, expected)
        }
}

/**
 * Reads the bundled dictionary asset from the source tree (unit tests run
 * with the app module as working directory; the fallback covers repo root).
 * Parsed with a regex so the test needs no JSON dependency.
 */
private fun loadBundledFrequencies(): Map<String, Int> {
    val candidates = listOf(
        File("src/main/assets/ime/dict/data.json"),
        File("app/src/main/assets/ime/dict/data.json"),
    )
    val file = candidates.firstOrNull { it.exists() }
        ?: error("bundled dictionary asset not found from ${File(".").absolutePath}")
    val entry = Regex(""""([^"]+)":\s*(\d+)""")
    return entry.findAll(file.readText()).associate { match ->
        match.groupValues[1] to match.groupValues[2].toInt()
    }
}

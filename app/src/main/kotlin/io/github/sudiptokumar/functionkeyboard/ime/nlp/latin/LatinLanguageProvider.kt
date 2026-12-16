/*
 * Copyright (C) 2022-2026 The FlorisBoard Contributors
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

import android.content.Context
import io.github.sudiptokumar.functionkeyboard.appContext
import io.github.sudiptokumar.functionkeyboard.ime.core.Subtype
import io.github.sudiptokumar.functionkeyboard.ime.nlp.SpellingProvider
import io.github.sudiptokumar.functionkeyboard.ime.nlp.SpellingResult
import io.github.sudiptokumar.functionkeyboard.ime.nlp.SuggestionCandidate
import io.github.sudiptokumar.functionkeyboard.ime.nlp.SuggestionProvider
import io.github.sudiptokumar.functionkeyboard.ime.nlp.WordSuggestionCandidate
import io.github.sudiptokumar.functionkeyboard.lib.android.readText
import io.github.sudiptokumar.functionkeyboard.lib.devtools.flogDebug
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.k3lp.runtime.K3Content

/**
 * Offline English suggestion/spelling provider backed by the bundled
 * word-frequency dictionary asset (`ime/dict/data.json`, ~50k words).
 *
 * Only English subtypes are served; other languages honestly return no
 * suggestions and unspecified spelling results instead of wrong-language ones.
 */
class LatinLanguageProvider(context: Context) : SpellingProvider, SuggestionProvider {
    companion object {
        const val ProviderId = "io.github.sudiptokumar.functionkeyboard.nlp.providers.latin"
        private const val DICTIONARY_ASSET_PATH = "ime/dict/data.json"
    }

    private val appContext by context.appContext()

    private val loadMutex = Mutex()
    @Volatile
    private var dictionary: EnglishDictionary? = null

    /** Words the user long-pressed to remove; kept for the process lifetime. */
    private val removedWords = mutableSetOf<String>()

    override val providerId = ProviderId

    override suspend fun create() {
        // Nothing language independent to set up; the dictionary loads lazily.
    }

    override suspend fun preload(subtype: Subtype) {
        if (isEnglish(subtype)) ensureDictionaryLoaded()
    }

    private fun isEnglish(subtype: Subtype): Boolean =
        subtype.locales().any { it.language == "en" }

    private suspend fun ensureDictionaryLoaded(): EnglishDictionary? {
        dictionary?.let { return it }
        return loadMutex.withLock {
            dictionary ?: withContext(Dispatchers.IO) {
                runCatching {
                    val rawData = appContext.assets.readText(DICTIONARY_ASSET_PATH)
                    val wordData = Json.decodeFromString(
                        MapSerializer(String.serializer(), Int.serializer()),
                        rawData,
                    )
                    EnglishDictionary(wordData)
                }.getOrNull()
            }.also { dictionary = it }
        }
    }

    override suspend fun spell(
        subtype: Subtype,
        word: String,
        precedingWords: List<String>,
        followingWords: List<String>,
        maxSuggestionCount: Int,
        allowPossiblyOffensive: Boolean,
        isPrivateSession: Boolean,
    ): SpellingResult {
        if (!isEnglish(subtype)) return SpellingResult.unspecified()
        val dict = ensureDictionaryLoaded() ?: return SpellingResult.unspecified()
        return when (val verdict = dict.spellCheck(word)) {
            is EnglishDictionary.SpellVerdict.Valid -> SpellingResult.validWord()
            is EnglishDictionary.SpellVerdict.Typo -> SpellingResult.typo(
                verdict.suggestions
                    .filter { allowPossiblyOffensive || it !in EnglishDictionary.POSSIBLY_OFFENSIVE_WORDS }
                    .take(maxSuggestionCount.coerceAtLeast(0))
                    .toTypedArray(),
                isHighConfidenceResult = verdict.suggestions.isNotEmpty(),
            )
        }
    }

    override suspend fun suggest(
        subtype: Subtype,
        content: K3Content,
        maxCandidateCount: Int,
        allowPossiblyOffensive: Boolean,
        isPrivateSession: Boolean,
    ): List<SuggestionCandidate> {
        if (!isEnglish(subtype) || maxCandidateCount <= 0) return emptyList()
        val typedWord = content.compositionText?.takeIf { it.isNotBlank() }
            ?: AutocorrectRules.wordBeforeCursor(content.surroundingText.textBefore)
            ?: return emptyList()
        // Only plain letter words get dictionary suggestions (no emails, URLs,
        // numbers or emoji-shortcode queries, which other providers handle).
        if (typedWord.any { !it.isLetter() && it != '\'' }) return emptyList()
        val dict = ensureDictionaryLoaded() ?: return emptyList()
        return dict.suggestWords(typedWord.lowercase(), maxCandidateCount)
            .filter { suggestion ->
                suggestion.word !in removedWords &&
                    (allowPossiblyOffensive ||
                        suggestion.word == typedWord.lowercase() ||
                        suggestion.word !in EnglishDictionary.POSSIBLY_OFFENSIVE_WORDS)
            }
            .map { suggestion ->
                WordSuggestionCandidate(
                    text = AutocorrectRules.applyCasing(typedWord, suggestion.word),
                    confidence = dict.frequency(suggestion.word) / 255.0,
                    isEligibleForAutoCommit = suggestion.isAutoCommitEligible,
                    sourceProvider = this,
                )
            }
    }

    /**
     * Synchronous autocorrect lookup for the typing path. Returns null when the
     * dictionary has not finished loading yet or the word must not be corrected;
     * never blocks the caller on asset IO.
     */
    fun autocorrect(typedWord: String): String? {
        val dict = dictionary ?: return null
        return AutocorrectRules.correctionFor(typedWord, dict)
    }

    override suspend fun notifySuggestionAccepted(subtype: Subtype, candidate: SuggestionCandidate) {
        flogDebug { candidate.toString() }
    }

    override suspend fun notifySuggestionReverted(subtype: Subtype, candidate: SuggestionCandidate) {
        flogDebug { candidate.toString() }
    }

    override suspend fun removeSuggestion(subtype: Subtype, candidate: SuggestionCandidate): Boolean {
        removedWords.add(candidate.text.toString().lowercase())
        return true
    }

    override suspend fun getListOfWords(subtype: Subtype): List<String> {
        if (!isEnglish(subtype)) return emptyList()
        return ensureDictionaryLoaded()?.allWords() ?: emptyList()
    }

    override suspend fun getFrequencyForWord(subtype: Subtype, word: String): Double {
        if (!isEnglish(subtype)) return 0.0
        val dict = ensureDictionaryLoaded() ?: return 0.0
        return dict.frequency(word.lowercase()) / 255.0
    }

    override suspend fun destroy() {
        dictionary = null
    }
}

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
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.appContext
import io.github.sudiptokumar.functionkeyboard.ime.core.Subtype
import io.github.sudiptokumar.functionkeyboard.ime.dictionary.DictionaryManager
import io.github.sudiptokumar.functionkeyboard.ime.dictionary.UserDictionaryEntry
import io.github.sudiptokumar.functionkeyboard.ime.nlp.SpellingProvider
import io.github.sudiptokumar.functionkeyboard.ime.nlp.SpellingResult
import io.github.sudiptokumar.functionkeyboard.ime.nlp.SuggestionCandidate
import io.github.sudiptokumar.functionkeyboard.ime.nlp.SuggestionProvider
import io.github.sudiptokumar.functionkeyboard.ime.nlp.WordSuggestionCandidate
import io.github.sudiptokumar.functionkeyboard.lib.android.readText
import io.github.sudiptokumar.functionkeyboard.lib.devtools.flogDebug
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
        private const val LEARNED_COUNTS_FILE = "learned-word-counts.txt"
        private const val LEARNED_WORD_FREQUENCY = 200
        private const val LEARNED_WORD_LOCALE = "en"
    }

    private val appContext by context.appContext()
    private val prefs by FlorisPreferenceStore

    /**
     * The "Learn from typing" setting. Off means: record nothing (no
     * kept-word counts, no undo learning, nothing persisted) and use
     * nothing personal (learned words are ignored for autocorrect,
     * suggestions and spell-check). Stored words are kept, so switching
     * back on restores them without relearning. Read fresh on every
     * entry point so toggling takes effect without a restart.
     */
    private fun learningEnabled(): Boolean = prefs.typing.learnFromTyping.get()

    /** Applies the current learning gate to the loaded dictionary. */
    private fun applyLearningGate(dict: EnglishDictionary) {
        dict.useLearnedWords = learningEnabled()
    }

    private val loadMutex = Mutex()
    @Volatile
    private var dictionary: EnglishDictionary? = null

    /** Words the user long-pressed to remove; kept for the process lifetime. */
    private val removedWords = mutableSetOf<String>()

    /** Personal-dictionary learning (undo / typed 3x), see [LearnedWordTracker]. */
    private val learnedTracker = LearnedWordTracker()
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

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
                    EnglishDictionary(wordData).also { loadLearnedWords(it) }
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
        applyLearningGate(dict)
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
        val textBefore = content.surroundingText.textBefore
        val typedWord = content.compositionText?.takeIf { it.isNotBlank() }
            ?: AutocorrectRules.wordBeforeCursor(textBefore)
            ?: return nextWordCandidates(textBefore, maxCandidateCount)
        // Only plain letter words get dictionary suggestions (no emails, URLs,
        // numbers or emoji-shortcode queries, which other providers handle).
        if (typedWord.any { !it.isLetter() && it != '\'' }) return emptyList()
        val dict = ensureDictionaryLoaded() ?: return emptyList()
        applyLearningGate(dict)
        // Cooperative cancellation (round 10 M6): a superseded
        // keystroke search aborts inside the dictionary loops.
        val searchContext = currentCoroutineContext()
        searchContext.ensureActive()
        return dict.suggestWords(
            typedWord.lowercase(), maxCandidateCount,
            isCancelled = { !searchContext.isActive },
        )
            .filter { suggestion ->
                suggestion.word !in removedWords &&
                    (allowPossiblyOffensive ||
                        suggestion.word == typedWord.lowercase() ||
                        suggestion.word !in EnglishDictionary.POSSIBLY_OFFENSIVE_WORDS)
            }
            .map { suggestion ->
                WordSuggestionCandidate(
                    text = dict.learnedForm(suggestion.word)
                        ?.takeIf { typedWord.none { c -> c.isUpperCase() } }
                        ?: AutocorrectRules.applyCasing(typedWord, suggestion.word),
                    confidence = if (dict.isLearned(suggestion.word)) {
                        240 / 255.0
                    } else {
                        dict.frequency(suggestion.word) / 255.0
                    },
                    isEligibleForAutoCommit = suggestion.isAutoCommitEligible,
                    sourceProvider = this,
                )
            }
    }

    /**
     * Next-word candidates after a space (or at the start of a field), so the
     * strip always has stable content between words instead of blanking and
     * letting the smartbar flip to quick actions mid-sentence. Tapping one
     * inserts it plus a trailing space (see emitCompletion).
     */
    private fun nextWordCandidates(textBefore: String, maxCandidateCount: Int): List<SuggestionCandidate> {
        val previousWord = AutocorrectRules.previousWord(textBefore)
        val atFieldStart = textBefore.isBlank()
        if (previousWord == null && !atFieldStart) return emptyList()
        val sentenceStart = atFieldStart || AutocorrectRules.isSentenceStart(textBefore)
        return NextWordSuggestions.suggest(previousWord, sentenceStart, maxCandidateCount)
            .filter { it.lowercase() !in removedWords }
            .map { word ->
                WordSuggestionCandidate(
                    text = word,
                    confidence = 0.5,
                    isEligibleForAutoCommit = false,
                    sourceProvider = this,
                )
            }
    }

    /**
     * Synchronous autocorrect lookup for the typing path. Returns null when the
     * dictionary has not finished loading yet or the word must not be corrected;
     * never blocks the caller on asset IO.
     *
     * This is called for every finished word in an eligible field, so it also
     * drives personal learning: a word kept exactly as typed three times (and
     * not already a common dictionary word) becomes learned. In a private
     * (incognito) session the correction is still offered, but nothing is
     * learned or counted.
     */
    fun autocorrect(typedWord: String, isPrivateSession: Boolean = false): String? {
        val dict = dictionary ?: return null
        applyLearningGate(dict)
        // Separator path, main thread: cache/distance-1 only,
        // never the quadratic distance-2 search (round 10 M6).
        val correction = AutocorrectRules.correctionFor(
            typedWord, dict, allowDistance2 = false,
        )
        if (correction == null && !isPrivateSession && learningEnabled()) {
            val lower = typedWord.lowercase()
            // Only words the dictionary does not already know well need
            // learning; counting "hello" would just churn the counts file.
            if (lower.length >= 2 && (!dict.contains(lower) || dict.frequency(lower) < 190)) {
                if (learnedTracker.recordKept(typedWord)) {
                    onWordLearned(learnedTracker.learnedForm(typedWord) ?: lower, dict)
                } else {
                    persistCounts()
                }
            }
        }
        return correction
    }

    /**
     * The user undid an autocorrect of [typedWord] with an immediate
     * backspace: learn it at once so it is never corrected again.
     * Never learns in a private (incognito) session.
     */
    fun notifyAutocorrectUndone(typedWord: String, isPrivateSession: Boolean = false) {
        if (isPrivateSession || !learningEnabled()) return
        val dict = dictionary ?: return
        if (learnedTracker.recordUndo(typedWord)) {
            onWordLearned(learnedTracker.learnedForm(typedWord) ?: typedWord.lowercase(), dict)
        }
    }

    private fun onWordLearned(word: String, dict: EnglishDictionary) {
        dict.learnWord(word)
        removedWords.remove(word.lowercase())
        ioScope.launch {
            persistLearnedWord(word)
            persistCountsNow()
        }
    }

    /**
     * Forgets one learned word in memory and in the counts file. The
     * caller deletes the user-dictionary entry itself (Settings manager);
     * this keeps the running keyboard from using the word until restart.
     */
    fun forgetLearnedWord(word: String) {
        learnedTracker.forget(word)
        dictionary?.forgetWord(word)
        persistCounts()
    }

    /**
     * Forgets everything learned: in-memory words, taught forms and the
     * in-progress counts file. The caller clears the personal dictionary
     * entries; together that is the Settings "Forget learned words".
     */
    fun forgetAllLearned() {
        learnedTracker.forgetAll()
        dictionary?.clearLearnedWords()
        ioScope.launch {
            runCatching { File(appContext.filesDir, LEARNED_COUNTS_FILE).delete() }
        }
    }

    /** Loads learned words (user dictionary) + in-progress counts. IO thread only. */
    private fun loadLearnedWords(dict: EnglishDictionary) {
        runCatching {
            val countsFile = File(appContext.filesDir, LEARNED_COUNTS_FILE)
            if (countsFile.exists()) {
                learnedTracker.deserializeCounts(countsFile.readText())
            }
        }
        val learned = runCatching {
            val manager = DictionaryManager.default()
            manager.loadUserDictionariesIfNecessary()
            manager.florisUserDictionaryDao()?.queryAll()
                ?.filter { entry ->
                    val locale = entry.locale
                    locale == null || locale.startsWith(LEARNED_WORD_LOCALE)
                }
                ?.map { it.word }
                .orEmpty()
        }.getOrDefault(emptyList())
        learnedTracker.setLearned(learned)
        for (word in learnedTracker.learnedWords()) {
            dict.learnWord(learnedTracker.learnedForm(word) ?: word)
        }
    }

    /**
     * Mirrors a learned word into the Floris user dictionary so it is visible
     * and deletable in Settings > Dictionary. If that dictionary is disabled
     * in settings the word stays learned for this process and re-derives from
     * the counts file only if typed again (its count was dropped on learning).
     */
    private fun persistLearnedWord(word: String) {
        runCatching {
            val manager = DictionaryManager.default()
            manager.loadUserDictionariesIfNecessary()
            val dao = manager.florisUserDictionaryDao() ?: return
            val existing = dao.queryExact(word)
            if (existing.isEmpty()) {
                dao.insert(
                    UserDictionaryEntry(
                        id = 0,
                        word = word,
                        freq = LEARNED_WORD_FREQUENCY,
                        locale = LEARNED_WORD_LOCALE,
                        shortcut = null,
                    ),
                )
            }
        }
    }

    private fun persistCounts() {
        ioScope.launch { persistCountsNow() }
    }

    private fun persistCountsNow() {
        runCatching {
            File(appContext.filesDir, LEARNED_COUNTS_FILE)
                .writeText(learnedTracker.serializeCounts())
        }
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

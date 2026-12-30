/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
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

package io.github.sudiptokumar.functionkeyboard.ime.nlp

import android.content.Context
import android.util.LruCache
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.clipboardManager
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ClipboardItem
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ItemType
import io.github.sudiptokumar.functionkeyboard.ime.core.Subtype
import io.github.sudiptokumar.functionkeyboard.ime.editor.TerminalEditor
import io.github.sudiptokumar.functionkeyboard.ime.media.emoji.EmojiSuggestionProvider
import io.github.sudiptokumar.functionkeyboard.ime.nlp.latin.LatinLanguageProvider
import io.github.sudiptokumar.functionkeyboard.inferFlorisApplication
import io.github.sudiptokumar.functionkeyboard.lib.util.NetworkUtils
import io.github.sudiptokumar.functionkeyboard.subtypeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.sudiptokumar.functionkeyboard.lib.kotlin.guardedByLock
import io.github.sudiptokumar.functionkeyboard.lib.kotlin.collectLatestIn
import org.k3lp.runtime.K3Content
import org.k3lp.runtime.K3TextRange
import java.util.concurrent.atomic.AtomicBoolean

private const val BLANK_STR_PATTERN = "^\\s*$"
private const val SUGGEST_COALESCE_MS = 30L

/**
 * Which Smartbar prefs an auto expand/collapse must write.
 * Pure and unit-tested: steady-state typing (already collapsed,
 * animation flag already false) writes nothing, so suggestions
 * never churn DataStore or recompose settings per keystroke.
 */
object SmartbarAutoExpandWrites {
    data class Plan(val writeExpanded: Boolean, val writeAnimate: Boolean)

    fun plan(
        currentExpanded: Boolean,
        currentAnimate: Boolean,
        targetExpanded: Boolean,
    ): Plan {
        val writeExpanded = currentExpanded != targetExpanded
        // Animation flag only matters when expanded state flips:
        // auto flips must not animate.
        return Plan(
            writeExpanded = writeExpanded,
            writeAnimate = writeExpanded && currentAnimate,
        )
    }
}

class NlpManager(context: Context) {
    private val blankStrRegex = Regex(BLANK_STR_PATTERN)

    private val prefs by FlorisPreferenceStore
    val appContext = context.inferFlorisApplication()
    val imeController = appContext.imeController
    private val clipboardManager by context.clipboardManager()
    private val subtypeManager by context.subtypeManager()

    /**
     * The effective incognito state of the current input session: the
     * IME state flag already folds in the Typing-settings mode, the
     * editor's no-personalized-learning flag and the smartbar toggle
     * (the same flag ImeController syncs into
     * `clipboardManager.isIncognitoMode`). Providers must not learn
     * from, or surface personal content in, a private session.
     */
    private val isPrivateSession: Boolean
        get() = imeController.snapshotState().flags.isIncognitoMode

    /**
     * Terminal-aware mode in a terminal/SSH/code editor: no suggestions,
     * no autocorrect and no learning, whatever triggered the request.
     * (ImeController already gates its own calls; this covers the rest.)
     */
    private val isTerminalSession: Boolean
        get() = prefs.typing.terminalAware.get() &&
            TerminalEditor.isTerminalEditor(imeController.snapshotState().editor.info)

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val clipboardSuggestionProvider = ClipboardSuggestionProvider(context)
    private val emojiSuggestionProvider = EmojiSuggestionProvider(context)
    // Direct reference for the synchronous autocorrect path, which must not
    // block on the providers lock (preload holds it during dictionary IO).
    private val latinLanguageProvider = LatinLanguageProvider(context)
    private val providers = guardedByLock {
        mapOf(
            LatinLanguageProvider.ProviderId to ProviderInstanceWrapper(latinLanguageProvider),
            //HanShapeBasedLanguageProvider.ProviderId to ProviderInstanceWrapper(HanShapeBasedLanguageProvider(context)),
        )
    }
    // lock unnecessary because values constant
    private val providersForceSuggestionOn = mutableMapOf<String, Boolean>()

    private val internalSuggestionsGuard = Mutex()

    /** Request sequence to candidates; guarded by the mutex. */
    private var internalSuggestions =
        0L to listOf<SuggestionCandidate>()

    /**
     * Latest-wins ordering (gate round 10 M7, atomic round
     * 11): a clear beats every earlier suggest, however fast
     * the search finishes, and the strip stays cleared until
     * a newer request's results actually apply.
     */
    private val suggestionGate = SuggestionRequestGate()

    private val _activeCandidatesFlow = MutableStateFlow(listOf<SuggestionCandidate>())
    val activeCandidatesFlow = _activeCandidatesFlow.asStateFlow()
    inline var activeCandidates
        get() = activeCandidatesFlow.value
        private set(v) {
            _activeCandidatesFlow.value = v
        }

    val debugOverlaySuggestionsInfos = LruCache<Long, Pair<String, SpellingResult>>(10)
    var debugOverlayVersion = MutableStateFlow(0)

    init {
        clipboardManager.primaryClipFlow.collectLatestIn(scope) {
            assembleCandidates()
        }
        prefs.suggestion.enabled.asFlow().collectLatestIn(scope) {
            assembleCandidates()
        }
        prefs.clipboard.suggestionEnabled.asFlow().collectLatestIn(scope) {
            assembleCandidates()
        }
        prefs.emoji.suggestionEnabled.asFlow().collectLatestIn(scope) {
            assembleCandidates()
        }
        subtypeManager.activeSubtypeFlow.collectLatestIn(scope) { subtype ->
            preload(subtype)
        }
    }

    /**
     * Gets the punctuation rule from the currently active subtype and returns it. Falls back to a default one if the
     * subtype does not exist or defines an invalid punctuation rule.
     *
     * @return The punctuation rule or a fallback.
     */
    fun getActivePunctuationRule(): PunctuationRule {
        return getPunctuationRule(subtypeManager.activeSubtype)
    }

    /**
     * Gets the punctuation rule from the given subtype and returns it. Falls back to a default one if the subtype does
     * not exist or defines an invalid punctuation rule.
     *
     * @return The punctuation rule or a fallback.
     */
    fun getPunctuationRule(subtype: Subtype): PunctuationRule {
        return PunctuationRule.Fallback
    }

    private suspend fun getSpellingProvider(subtype: Subtype): SpellingProvider {
        return providers.withLock { it[subtype.nlpProviders.spelling] }?.provider as? SpellingProvider
            ?: FallbackNlpProvider
    }

    private suspend fun getSuggestionProvider(subtype: Subtype): SuggestionProvider {
        return providers.withLock { it[subtype.nlpProviders.suggestion] }?.provider as? SuggestionProvider
            ?: FallbackNlpProvider
    }

    fun preload(subtype: Subtype) {
        scope.launch {
            emojiSuggestionProvider.preload(subtype)
            providers.withLock { providers ->
                subtype.nlpProviders.forEach { _, providerId ->
                    providers[providerId]?.let { provider ->
                        provider.createIfNecessary()
                        provider.preload(subtype)
                    }
                }
            }
        }
    }

    /**
     * Spell wrapper helper which calls the spelling provider and returns the result. Coroutine management must be done
     * by the source spell checker service.
     */
    suspend fun spell(
        subtype: Subtype,
        word: String,
        precedingWords: List<String>,
        followingWords: List<String>,
        maxSuggestionCount: Int,
    ): SpellingResult {
        if (!prefs.spelling.enabled.get()) {
            // Spell check switched off in Typing settings: report every word as
            // valid so no underlines appear, even if this service is the
            // system-selected spell checker.
            return SpellingResult.validWord()
        }
        return getSpellingProvider(subtype).spell(
            subtype = subtype,
            word = word,
            precedingWords = precedingWords,
            followingWords = followingWords,
            maxSuggestionCount = maxSuggestionCount,
            allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
            isPrivateSession = isPrivateSession,
        )
    }

    suspend fun determineLocalComposing(
        textBeforeSelection: CharSequence, breakIterators: BreakIteratorGroup, localLastCommitPosition: Int
    ): K3TextRange {
        return getSuggestionProvider(subtypeManager.activeSubtype).determineLocalComposing(
            subtypeManager.activeSubtype, textBeforeSelection, breakIterators, localLastCommitPosition
        )
    }

    fun providerForcesSuggestionOn(subtype: Subtype): Boolean {
        // Using a cache because I have no idea how fast the runBlocking is
        return providersForceSuggestionOn.getOrPut(subtype.nlpProviders.suggestion) {
            runBlocking {
                getSuggestionProvider(subtype).forcesSuggestionOn
            }
        }
    }

    fun isSuggestionOn(): Boolean =
        prefs.suggestion.enabled.get()
            || prefs.emoji.suggestionEnabled.get()
            || providerForcesSuggestionOn(subtypeManager.activeSubtype)

    // Latest-wins (v1.5.3 typing smoothness): fast typing used
    // to queue one full dictionary search per keystroke on the
    // shared Default pool, all competing with the UI. Now a new
    // keystroke cancels the stale search and coalesces bursts
    // for 30 ms, so only the newest word is ever searched.
    @Volatile private var suggestJob: Job? = null

    fun suggest(subtype: Subtype, content: K3Content) {
        if (isTerminalSession) {
            clearSuggestions()
            return
        }
        val requestSeq = suggestionGate.beginRequest()
        suggestJob?.cancel()
        suggestJob = scope.launch {
            delay(SUGGEST_COALESCE_MS)
            ensureActive()
            val emojiSuggestions = when {
                prefs.emoji.suggestionEnabled.get() -> {
                    emojiSuggestionProvider.suggest(
                        subtype = subtype,
                        content = content,
                        maxCandidateCount = prefs.emoji.suggestionCandidateMaxCount.get(),
                        allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                        isPrivateSession = isPrivateSession,
                    )
                }
                else -> emptyList()
            }
            val suggestions = when {
                !prefs.suggestion.enabled.get() -> {
                    // Word suggestions switched off in Typing settings; emoji and
                    // clipboard suggestions have their own toggles.
                    emptyList()
                }
                emojiSuggestions.isNotEmpty() && prefs.emoji.suggestionType.get().prefix.isNotEmpty() -> {
                    emptyList()
                }
                else -> {
                    getSuggestionProvider(subtype).suggest(
                        subtype = subtype,
                        content = content,
                        maxCandidateCount = 8,
                        allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                        isPrivateSession = isPrivateSession,
                    )
                }
            }
            ensureActive()
            // Publication is atomic with clear (round 11): the
            // gate lock decides latest-vs-cleared and reopens a
            // cleared strip in the same transition that stores
            // the results, so a clear can never be overwritten
            // by this search landing afterwards.
            val applied = internalSuggestionsGuard.withLock {
                suggestionGate.publishIfLatest(requestSeq) {
                    internalSuggestions = requestSeq to buildList {
                        addAll(emojiSuggestions)
                        addAll(suggestions)
                    }
                }
            }
            if (applied) assembleCandidates()
        }
    }

    fun suggestDirectly(suggestions: List<SuggestionCandidate>) {
        val requestSeq = suggestionGate.beginRequest()
        suggestJob?.cancel()
        scope.launch {
            val applied = internalSuggestionsGuard.withLock {
                suggestionGate.publishIfLatest(requestSeq) {
                    internalSuggestions = requestSeq to suggestions
                }
            }
            if (applied) assembleCandidates()
        }
    }

    fun clearSuggestions() {
        // Synchronous visible clear (gate round 10 M7): the
        // strip empties now, on the caller's thread, instead of
        // after a queued coroutine wins the mutex from a running
        // dictionary search. In a password field that async
        // window showed the previous field's suggestions. The
        // gate makes every earlier search stale, and assembly
        // stays empty until a newer request's results actually
        // apply. The visible clear publishes under the gate
        // lock (round 11), atomic with candidate publication:
        // an in-flight assembly either landed before this
        // clear (and is emptied here) or is refused after it.
        val clearSeq = suggestionGate.clear {
            activeCandidates = emptyList()
        }
        suggestJob?.cancel()
        scope.launch {
            internalSuggestionsGuard.withLock {
                if (internalSuggestions.first < clearSeq) {
                    internalSuggestions = clearSeq to emptyList()
                }
            }
            autoExpandCollapseSmartbarActions(
                emptyList<SuggestionCandidate>(),
                NlpInlineAutofill.suggestions.value,
            )
        }
    }

    fun getAutoCommitCandidate(): SuggestionCandidate? {
        return activeCandidates.firstOrNull { it.isEligibleForAutoCommit }
    }

    /**
     * Synchronous autocorrect lookup for the word just finished by a separator.
     * Returns the corrected word, or null to leave the typed word unchanged
     * (autocorrect off, non-English subtype, dictionary still loading, or the
     * word must not be corrected). Never blocks on IO.
     */
    fun autocorrect(typedWord: String): String? {
        if (isTerminalSession) return null
        if (!prefs.correction.autoCorrection.get()) return null
        val subtype = subtypeManager.activeSubtype
        if (subtype.nlpProviders.suggestion != LatinLanguageProvider.ProviderId ||
            subtype.locales().none { it.language == "en" }
        ) {
            // The bundled dictionary is English only; never "correct" other
            // languages towards English words.
            return null
        }
        return latinLanguageProvider.autocorrect(typedWord, isPrivateSession)
    }

    /** The user undid an autocorrect; teach the personal dictionary. */
    fun notifyAutocorrectUndone(typedWord: String) {
        if (isTerminalSession) return
        latinLanguageProvider.notifyAutocorrectUndone(typedWord, isPrivateSession)
    }

    /** Forgets one learned word in the running keyboard (Settings manager). */
    fun forgetLearnedWord(word: String) {
        latinLanguageProvider.forgetLearnedWord(word)
    }

    /** Forgets all learned words and counts in the running keyboard. */
    fun forgetAllLearned() {
        latinLanguageProvider.forgetAllLearned()
        clearSuggestions()
    }

    fun removeSuggestion(subtype: Subtype, candidate: SuggestionCandidate): Boolean {
        return runBlocking { candidate.sourceProvider?.removeSuggestion(subtype, candidate) == true }.also { result ->
            if (result) {
                scope.launch {
                    // Need to re-trigger the suggestions algorithm
                    if (candidate is ClipboardSuggestionCandidate) {
                        assembleCandidates()
                    } else {
                        suggest(subtypeManager.activeSubtype, imeController.snapshotState().content)
                    }
                }
            }
        }
    }

    fun getListOfWords(subtype: Subtype): List<String> {
        return runBlocking { getSuggestionProvider(subtype).getListOfWords(subtype) }
    }

    fun getFrequencyForWord(subtype: Subtype, word: String): Double {
        return runBlocking { getSuggestionProvider(subtype).getFrequencyForWord(subtype, word) }
    }

    private suspend fun assembleCandidates() {
        // Snapshot the sequence this assembly belongs to: if a
        // newer request or a clear lands while candidates are
        // computed, this assembly must not publish over it.
        val assemblySeq = suggestionGate.currentSequence()
        if (suggestionGate.isCleared()) {
            // The clear already emptied the strip atomically;
            // writing empty again here could overwrite a newer
            // request that applied in between.
            return
        }
        run {
            val candidates = when {
                isSuggestionOn() -> {
                    clipboardSuggestionProvider.suggest(
                        subtype = Subtype.DEFAULT,
                        content = imeController.snapshotState().content,
                        maxCandidateCount = 8,
                        allowPossiblyOffensive = !prefs.suggestion.blockPossiblyOffensive.get(),
                        isPrivateSession = isPrivateSession,
                    ).ifEmpty {
                        buildList {
                            internalSuggestionsGuard.withLock {
                                addAll(internalSuggestions.second)
                            }
                        }
                    }
                }
                else -> emptyList()
            }
            // Atomic publication (round 11): refused when a
            // clear (or a newer request) landed during assembly,
            // so stale candidates can never refill a cleared
            // strip; a clear landing after this publish empties
            // it under the same gate lock.
            val published =
                suggestionGate.publishIfCurrentAndNotCleared(
                    assemblySeq,
                ) {
                    // Same strip, no recomposition (v1.5.3).
                    if (candidates.map {
                            it.text.toString() to
                                it.isEligibleForAutoCommit
                        } !=
                        activeCandidates.map {
                            it.text.toString() to
                                it.isEligibleForAutoCommit
                        }
                    ) {
                        activeCandidates = candidates
                    }
                }
            if (!published) return
            autoExpandCollapseSmartbarActions(candidates, NlpInlineAutofill.suggestions.value)
        }
    }

    fun autoExpandCollapseSmartbarActions(list1: List<*>?, list2: List<*>?) {
        if (!prefs.smartbar.enabled.get()) {// || !prefs.smartbar.sharedActionsAutoExpandCollapse.get()) {
            return
        }
        // TODO: this is a mess and needs to be cleaned up in v0.5 with the NLP development
        /*if (keyboardManager.inputEventDispatcher.isRepeatableCodeLastDown()
            && !keyboardManager.inputEventDispatcher.isPressed(KeyCode.DELETE)
            && !keyboardManager.inputEventDispatcher.isPressed(KeyCode.FORWARD_DELETE)
            || keyboardManager.activeState.isActionsOverflowVisible
        ) {
            return // We do not auto switch if a repeatable action key was last pressed or if the actions overflow
                   // menu is visible to prevent annoying UI changes
        }*/
        val isSelection = imeController.snapshotState().content.selection.isNotCollapsed()
        // Only a selection auto-expands the quick actions. An empty candidate
        // list while typing is transient (between words, while suggestions
        // recompute); expanding on it made the smartbar flicker between
        // actions and candidates on every space/delete. Candidates arriving
        // still auto-collapse the actions.
        val hasCandidates = !list1.isNullOrEmpty() || !list2.isNullOrEmpty()
        if (!isSelection && !hasCandidates) return
        // v1.5.5 settings-test hang: this runs on every suggestion
        // publish (every keystroke). Writing both prefs unconditionally
        // hit DataStore per keystroke and, with the Smartbar SideEffect
        // resetting the animation flag to true, ping-ponged pref flows
        // forever on the shared main thread - worst in our own Settings
        // preview field, where settings + IME compose in one process.
        // Only write when a value actually changes.
        val writes = SmartbarAutoExpandWrites.plan(
            currentExpanded = prefs.smartbar.sharedActionsExpanded.get(),
            currentAnimate = prefs.smartbar.sharedActionsExpandWithAnimation.get(),
            targetExpanded = isSelection,
        )
        if (!writes.writeExpanded && !writes.writeAnimate) return
        scope.launch {
            if (writes.writeAnimate) {
                prefs.smartbar.sharedActionsExpandWithAnimation.set(false)
            }
            if (writes.writeExpanded) {
                prefs.smartbar.sharedActionsExpanded.set(isSelection)
            }
        }
    }

    fun addToDebugOverlay(word: String, info: SpellingResult) {
        debugOverlaySuggestionsInfos.put(System.currentTimeMillis(), word to info)
        debugOverlayVersion.update { it + 1 }
    }

    fun clearDebugOverlay() {
        debugOverlaySuggestionsInfos.evictAll()
        debugOverlayVersion.update { it + 1 }
    }

    private class ProviderInstanceWrapper(val provider: NlpProvider) {
        private var isInstanceAlive = AtomicBoolean(false)

        suspend fun createIfNecessary() {
            if (!isInstanceAlive.getAndSet(true)) provider.create()
        }

        suspend fun preload(subtype: Subtype) {
            provider.preload(subtype)
        }

        suspend fun destroyIfNecessary() {
            if (isInstanceAlive.getAndSet(true)) provider.destroy()
        }
    }

    inner class ClipboardSuggestionProvider internal constructor(private val context: Context) : SuggestionProvider {
        private var lastClipboardItemId: Long = -1

        override val providerId = "io.github.sudiptokumar.functionkeyboard.nlp.providers.clipboard"

        override suspend fun create() {
            // Do nothing
        }

        override suspend fun preload(subtype: Subtype) {
            // Do nothing
        }

        override suspend fun suggest(
            subtype: Subtype,
            content: K3Content,
            maxCandidateCount: Int,
            allowPossiblyOffensive: Boolean,
            isPrivateSession: Boolean,
        ): List<SuggestionCandidate> {
            // Check if enabled; never surface clipboard content in a
            // private (incognito) session.
            if (isPrivateSession) return emptyList()
            if (!prefs.clipboard.suggestionEnabled.get()) return emptyList()

            val text = buildString {
                // TODO hack
                append(content.surroundingText.textBefore)
                append(content.surroundingText.textSelected)
                append(content.surroundingText.textAfter)
            }
            val currentItem = validateClipboardItem(clipboardManager.primaryClip, lastClipboardItemId, text)
                ?: return emptyList()

            return buildList {
                val now = System.currentTimeMillis()
                if ((now - currentItem.creationTimestampMs) < prefs.clipboard.suggestionTimeout.get() * 1000) {
                    add(
                        ClipboardSuggestionCandidate(
                            currentItem,
                            sourceProvider = this@ClipboardSuggestionProvider,
                            context = context,
                            showSensitive = prefs.clipboard.historyShowSensitiveEnabled.get(),
                        )
                    )
                    if (currentItem.isSensitive) {
                        return@buildList
                    }
                    if (currentItem.type == ItemType.TEXT) {
                        val text = currentItem.stringRepresentation()
                        val matches = buildList {
                            addAll(NetworkUtils.getEmailAddresses(text))
                            addAll(NetworkUtils.getUrls(text))
                            addAll(NetworkUtils.getPhoneNumbers(text))
                        }
                        matches.forEachIndexed { i, match ->
                            val isUniqueMatch = matches.subList(0, i).all { prevMatch ->
                                prevMatch.value != match.value && prevMatch.range.intersect(match.range).isEmpty()
                            }
                            if (match.value != text && isUniqueMatch) {
                                add(ClipboardSuggestionCandidate(
                                    clipboardItem = currentItem.copy(
                                        // TODO: adjust regex of phone number so we don't need to manually strip the
                                        //  parentheses from the match results
                                        text = if (match.value.startsWith("(") && match.value.endsWith(")")) {
                                            match.value.substring(1, match.value.length - 1)
                                        } else {
                                            match.value
                                        }
                                    ),
                                    sourceProvider = this@ClipboardSuggestionProvider,
                                    context = context,
                                ))
                            }
                        }
                    }
                }
            }
        }

        override suspend fun notifySuggestionAccepted(subtype: Subtype, candidate: SuggestionCandidate) {
            if (candidate is ClipboardSuggestionCandidate) {
                lastClipboardItemId = candidate.clipboardItem.id
            }
        }

        override suspend fun notifySuggestionReverted(subtype: Subtype, candidate: SuggestionCandidate) {
            // Do nothing
        }

        override suspend fun removeSuggestion(subtype: Subtype, candidate: SuggestionCandidate): Boolean {
            if (candidate is ClipboardSuggestionCandidate) {
                lastClipboardItemId = candidate.clipboardItem.id
                return true
            }
            return false
        }

        override suspend fun getListOfWords(subtype: Subtype): List<String> {
            return emptyList()
        }

        override suspend fun getFrequencyForWord(subtype: Subtype, word: String): Double {
            return 0.0
        }

        override suspend fun destroy() {
            // Do nothing
        }

        private fun validateClipboardItem(currentItem: ClipboardItem?, lastItemId: Long, contentText: String) =
            currentItem?.takeIf {
                // Check if already used
                it.id != lastItemId
                    // Check if content is empty
                    && contentText.isBlank()
                    // Check if clipboard content has any valid characters
                    && !currentItem.text.isNullOrBlank()
                    && !blankStrRegex.matches(currentItem.text)
            }
    }
}

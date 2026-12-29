/*
 * Copyright (C) 2026 The Function Keyboard Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 */

package io.github.sudiptokumar.functionkeyboard.ime.voice

import kotlin.math.sqrt

/**
 * Silence endpoint for one dictation segment (unit-tested).
 *
 * v1.5.0 root cause (Karn phone test): a recognized Bangla sentence
 * sat in the listening bar until he tapped stop, because the only
 * auto-end was the model's end-of-turn event and there was no silence
 * endpoint after speech. This detector ends a segment after about
 * one second of quiet with stable text, or sooner when the model
 * also reports end-of-turn. Quiet speech is protected two ways: the
 * threshold adapts to the room noise floor, and any change in the
 * recognized text resets the silence count, so words still arriving
 * can never be cut off mid-sentence.
 *
 * Feed one 0.1 s microphone chunk at a time.
 */
internal class VoiceSilenceEndpoint(
    private val silenceChunksNeeded: Int = 10,
    private val endOfTurnSilenceChunks: Int = 3,
) {
    private var noiseFloor: Double? = null
    private var silenceChunks = 0

    fun reset() {
        silenceChunks = 0
    }

    /**
     * Returns true when the current segment should auto-commit.
     * [rms] is the chunk energy on the int16 scale, [hasText] whether
     * the segment has recognized text, [textChanged] whether that
     * text changed with this chunk, [endOfTurn] the model event.
     */
    fun feed(
        rms: Double,
        hasText: Boolean,
        textChanged: Boolean,
        endOfTurn: Boolean,
    ): Boolean {
        // Judge against the floor learned so far, and learn only
        // from non-speech chunks (gate round 3): speech itself must
        // never become the floor, or quieter speech after a loud
        // first chunk counts as silence.
        val threshold = maxOf(MIN_SPEECH_RMS, (noiseFloor ?: 0.0) * 2.5)
        if (rms <= threshold && rms <= MAX_FLOOR_LEARN_RMS) {
            val floor = noiseFloor
            noiseFloor = if (floor == null) {
                rms
            } else {
                minOf(rms, floor * 1.02 + 1.0)
            }
        }
        if (rms > threshold || textChanged) {
            silenceChunks = 0
        } else {
            silenceChunks++
        }
        if (!hasText) return false
        return silenceChunks >= silenceChunksNeeded ||
            (endOfTurn && silenceChunks >= endOfTurnSilenceChunks)
    }

    companion object {
        const val MIN_SPEECH_RMS = 150.0
        const val MAX_FLOOR_LEARN_RMS = 100.0

        /** Root-mean-square energy of one PCM16 chunk. */
        fun rms(buffer: ShortArray, count: Int): Double {
            if (count <= 0) return 0.0
            var sum = 0.0
            for (i in 0 until count) {
                val sample = buffer[i].toDouble()
                sum += sample * sample
            }
            return sqrt(sum / count)
        }
    }
}

/**
 * One continuous dictation session as segments (unit-tested).
 *
 * Partial text is composing text in the field. A segment is delivered
 * exactly once: by the silence/end-of-turn endpoint while listening
 * continues, or by stop for the pending tail, never both. Cancel
 * discards only the composing partial; segments already delivered
 * stay in the field. Identical consecutive sentences are legitimate
 * dictation and are both delivered; duplicate prevention is about
 * the same segment, not the same words.
 */
internal class VoiceSegmentTracker {
    var currentPartial: String = ""
        private set
    var deliveredSegments: Int = 0
        private set
    private var pendingDelivered = false

    /** Returns the new composing text, or null when unchanged. */
    fun onPartial(text: String): String? {
        val trimmed = text.trim()
        if (trimmed == currentPartial) return null
        currentPartial = trimmed
        if (trimmed.isNotEmpty()) pendingDelivered = false
        return trimmed
    }

    /**
     * Segment endpoint while listening continues. Returns the text to
     * commit into the field, or null when there is nothing new.
     */
    fun onEndpoint(finalText: String): String? {
        val text = finalText.trim().ifBlank { currentPartial }
        currentPartial = ""
        if (text.isBlank() || pendingDelivered) return null
        pendingDelivered = true
        deliveredSegments++
        return text
    }

    /**
     * User tapped stop: commit the pending tail once. A segment the
     * endpoint already delivered is never delivered again.
     */
    fun onStop(finalText: String): String? = onEndpoint(finalText)

    /** Cancel: true when composing text must be discarded. */
    fun onCancel(): Boolean {
        val hadComposing = currentPartial.isNotBlank()
        currentPartial = ""
        return hadComposing
    }
}

/**
 * What a hide / field switch / superseding session does to the
 * pending tail (unit-tested).
 *
 * Stop-then-hide root cause: the user tapped stop, then hid the
 * keyboard before the finish pass delivered, and cancel discarded
 * the tail. Once stop was requested the tail is the user's finished
 * text, so it is finalized synchronously instead of discarded.
 * Cancel without stop still discards only the composing partial.
 */
internal object VoiceCancelDecision {
    enum class Action { FINALIZE_TAIL, DISCARD_PARTIAL, NONE }

    fun decide(
        stopRequested: Boolean,
        cancelled: Boolean,
        alreadyNotified: Boolean,
    ): Action = when {
        alreadyNotified -> Action.NONE
        stopRequested && !cancelled -> Action.FINALIZE_TAIL
        else -> Action.DISCARD_PARTIAL
    }
}

/**
 * Typing while listening (unit-tested). A manual key must never edit
 * inside the composing dictation partial: that corrupts both texts.
 * The visible partial is committed as the finished tail, dictation
 * is cancelled, and only then is the key processed. The mic key
 * (stop) and hide keep their own meaning.
 */
internal object VoiceTypingInterrupt {
    enum class Action { ALLOW, COMMIT_PARTIAL_AND_CANCEL }

    fun decide(voiceActive: Boolean, isMicOrHide: Boolean): Action =
        if (voiceActive && !isMicOrHide) {
            Action.COMMIT_PARTIAL_AND_CANCEL
        } else {
            Action.ALLOW
        }
}

/**
 * Per-utterance language choice (unit-tested). The featured bundle
 * is not locked to the first language spoken: a Bangla/Hindi
 * keyboard starts its first utterance directly, and every later
 * utterance is language-detected again among all bundle languages,
 * so switching English to Bangla to Hindi mid-session works.
 * Multi-language single packs re-detect every utterance too.
 */
internal object VoiceUtterancePlanner {
    sealed interface Plan {
        data class Direct(val code: String) : Plan
        data class Detect(val candidates: List<String>) : Plan
    }

    fun bundlePlan(
        segmentIndex: Int,
        preferredLanguage: String?,
        candidates: List<String>,
    ): Plan {
        val preferred = preferredLanguage?.lowercase()
            ?.takeIf { it in candidates && it != "en" }
        return if (segmentIndex == 0 && preferred != null) {
            Plan.Direct(preferred)
        } else {
            Plan.Detect(candidates)
        }
    }

    fun singlePlan(codes: List<String>): Plan =
        if (codes.size > 1) Plan.Detect(codes) else Plan.Direct(codes.first())
}

/**
 * When language detection runs on buffered audio (unit-tested).
 * A short utterance ("হ্যাঁ", one second) ends in silence long
 * before the normal buffer, and a stop tap can arrive even sooner;
 * both must detect on what was actually spoken instead of waiting,
 * erroring, and losing the words.
 *
 * Attempts are scheduled by elapsed audio, never by buffered size
 * (gate round 3): pre-speech roll caps the buffer, so a
 * buffered-size schedule stalls forever once the cap is reached
 * and quiet speech is rolled away while detection never retries.
 */
internal object VoiceLidBuffer {
    const val FIRST_ATTEMPT_AFTER_ONSET_SAMPLES = 16000 * 2
    const val RETRY_AFTER_SAMPLES = 16000
    const val MAX_BUFFER_SAMPLES = 16000 * 10
    const val MIN_SHORT_SAMPLES = 16000 / 2
    const val SILENCE_CHUNKS = 10

    fun shouldDetect(
        bufferedSamples: Int,
        speechSeen: Boolean,
        silenceChunks: Int,
        stopRequested: Boolean,
        elapsedSamples: Long,
        nextDetectAtElapsed: Long,
    ): Boolean = when {
        bufferedSamples <= 0 -> false
        stopRequested -> true
        speechSeen && silenceChunks >= SILENCE_CHUNKS &&
            bufferedSamples >= MIN_SHORT_SAMPLES -> true
        bufferedSamples >= MAX_BUFFER_SAMPLES -> true
        else -> speechSeen && elapsedSamples >= nextDetectAtElapsed
    }

    /** Next retry is one elapsed second later, buffer size aside. */
    fun nextAttemptAt(elapsedSamples: Long): Long =
        elapsedSamples + RETRY_AFTER_SAMPLES

    /** The utterance is over: accept the best guess, never lose it. */
    fun isFinalAttempt(
        bufferedSamples: Int,
        speechSeen: Boolean,
        silenceChunks: Int,
        stopRequested: Boolean,
    ): Boolean =
        stopRequested ||
            bufferedSamples >= MAX_BUFFER_SAMPLES ||
            (speechSeen && silenceChunks >= SILENCE_CHUNKS &&
                bufferedSamples >= MIN_SHORT_SAMPLES)
}

/**
 * Ten-minute open-microphone limit (unit-tested). The mic never
 * stays open silently forever: a plain warning shows one minute
 * before the limit, then dictation stops and commits the tail.
 * The cap is wall-clock open-microphone time, not successfully
 * read samples: a stalled reader, a long language-ID pass or a
 * finish pass must not stretch the session past the limit.
 */
internal object VoiceSessionLimit {
    const val WARN_AFTER_MS = 540_000L
    const val MAX_MS = 600_000L
    const val WARNING_TEXT =
        "Voice stops in 1 minute. Tap the mic to stop now."
    const val STOPPED_TEXT =
        "Voice stopped after 10 minutes. Tap the mic to continue."

    fun shouldWarnElapsed(elapsedMs: Long, alreadyWarned: Boolean): Boolean =
        !alreadyWarned && elapsedMs >= WARN_AFTER_MS && elapsedMs < MAX_MS

    fun shouldStopElapsed(elapsedMs: Long): Boolean = elapsedMs >= MAX_MS
}

/**
 * Adaptive speech onset for language-ID buffering (unit-tested).
 *
 * Gate round 3 root cause: the floor learned the first chunk
 * before judging it, so quiet speech (RMS 90-150) from the very
 * first chunk became its own noise floor, the threshold rose to
 * the cap, and the speech was rolled away as pre-speech silence.
 * The floor now learns only from clearly quiet chunks, and an
 * absolute threshold makes RMS 90-150 speech from the first chunk
 * in a quiet room. A learned room floor raises the bar adaptively
 * (a floor of 60 needs about 108), capped so normal speech still
 * clears it. Speech-like chunks are never rolled away: once onset
 * fires, buffering keeps everything and language ID decides.
 */
internal class VoiceSpeechOnset {
    private var noiseFloor: Double? = null
    var speechSeen: Boolean = false
        private set
    var maxRms: Double = 0.0
        private set

    /** Current onset threshold on the int16 RMS scale. */
    val threshold: Double
        get() = ((noiseFloor ?: 0.0) * FLOOR_MULTIPLIER)
            .coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)

    /**
     * Feeds one chunk. Returns true when this chunk is speech-like.
     * Only clearly quiet chunks teach the floor, so speech itself
     * never raises the bar against the next word.
     */
    fun feed(rms: Double): Boolean {
        if (rms > maxRms) maxRms = rms
        val speechLike = rms >= threshold
        if (speechLike) {
            speechSeen = true
        } else if (rms <= MAX_FLOOR_LEARN_RMS) {
            val floor = noiseFloor
            noiseFloor = if (floor == null) {
                rms
            } else {
                minOf(rms, floor * 1.02 + 1.0)
            }
        }
        return speechLike
    }

    companion object {
        const val MIN_THRESHOLD = 90.0
        const val MAX_THRESHOLD = 160.0
        const val FLOOR_MULTIPLIER = 1.8
        const val MAX_FLOOR_LEARN_RMS = 70.0

        /** Pre-roll kept while waiting for speech (3 s at 16 kHz). */
        const val PRE_ROLL_SAMPLES = 16000 * 3
    }
}

/**
 * Cursor moves while listening (unit-tested).
 *
 * Tapping elsewhere in the field while a composing partial was
 * showing moved the cursor, and the next partial/commit then
 * landed at the new cursor while the old partial stayed behind,
 * duplicating text. Every selection update caused by our own
 * composing/commit/discard writes is recorded here first
 * ([expect]); a selection update that matches none of them is the
 * user's own cursor move, and dictation must commit its visible
 * partial and cancel BEFORE the move is processed.
 *
 * Expected echoes expire (gate round 3): an echo the editor never
 * sends, or coalesces away, must not stay in the queue forever,
 * or a later user tap to that stale position reads as our own
 * echo and dictation is never interrupted. The same echo reported
 * twice in quick succession (cursor-anchor and onUpdateSelection
 * both fire for one move) is one self-induced update, not a user
 * move on the second report.
 */
internal class VoiceSelectionGuard(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private data class Expected(
        val start: Int,
        val end: Int,
        val atMs: Long,
    )

    private val expected = ArrayDeque<Expected>()
    private var lastSelf: Pair<Int, Int>? = null
    private var lastSelfAtMs = 0L
    private var latest: Pair<Int, Int>? = null

    /** Records a selection our own editor write will report back. */
    fun expect(start: Int, end: Int) {
        if (start < 0 || end < start) return
        pruneExpired()
        expected.addLast(Expected(start, end, nowMs()))
        latest = start to end
        while (expected.size > MAX_EXPECTED) expected.removeFirst()
    }

    fun expectCursor(position: Int) = expect(position, position)

    /** True when [start]..[end] is our newest expected echo. */
    fun isLatestExpected(start: Int, end: Int): Boolean =
        latest == (start to end)

    enum class Decision { SELF_INDUCED, USER_MOVE }

    /**
     * Classifies one reported selection. Self-induced updates are
     * consumed in order (intermediate echoes before the final one
     * are dropped with it); anything else is a user move. Unknown
     * selections (negative, from editors that do not report) are
     * not treated as moves. A user move clears every stale echo.
     */
    fun decide(start: Int, end: Int): Decision {
        if (start < 0 || end < 0) return Decision.SELF_INDUCED
        pruneExpired()
        val index = expected.indexOfFirst {
            it.start == start && it.end == end
        }
        if (index >= 0) {
            repeat(index + 1) { expected.removeFirst() }
            lastSelf = start to end
            lastSelfAtMs = nowMs()
            return Decision.SELF_INDUCED
        }
        if (lastSelf == (start to end) &&
            nowMs() - lastSelfAtMs <= DUPLICATE_WINDOW_MS
        ) {
            return Decision.SELF_INDUCED
        }
        clear()
        return Decision.USER_MOVE
    }

    fun clear() {
        expected.clear()
        latest = null
    }

    private fun pruneExpired() {
        val now = nowMs()
        while (expected.isNotEmpty() &&
            now - expected.first().atMs > ECHO_EXPIRY_MS
        ) {
            expected.removeFirst()
        }
    }

    private companion object {
        const val MAX_EXPECTED = 16
        const val ECHO_EXPIRY_MS = 2_000L
        const val DUPLICATE_WINDOW_MS = 500L
    }
}

/**
 * Bounded chunk queue between the microphone reader thread and the
 * dictation loop (unit-tested).
 *
 * Gate round 2 root cause: the recorder's roughly one-second buffer
 * clipped audio whenever the loop stalled on a pack switch, finish
 * pass or language ID. A dedicated reader thread now drains the
 * recorder into this queue continuously; the queue is bounded
 * (about fifteen seconds) and drops the oldest chunk rather than
 * blocking the reader, because a blocked reader overruns the
 * recorder buffer and loses the newest audio instead.
 */
internal class VoiceChunkQueue(private val capacityChunks: Int) {
    private val lock = Object()
    private val chunks = ArrayDeque<ShortArray>()

    /** Oldest chunks dropped to keep the reader unblocked. */
    @Volatile var droppedChunks: Int = 0
        private set

    fun offer(chunk: ShortArray) {
        synchronized(lock) {
            while (chunks.size >= capacityChunks) {
                chunks.removeFirst()
                droppedChunks++
            }
            chunks.addLast(chunk)
            lock.notifyAll()
        }
    }

    /** Next chunk, waiting up to [timeoutMs]; null on timeout. */
    fun poll(timeoutMs: Long): ShortArray? {
        synchronized(lock) {
            var remaining = timeoutMs
            val deadline = System.currentTimeMillis() + timeoutMs
            while (chunks.isEmpty() && remaining > 0) {
                lock.wait(remaining)
                remaining = deadline - System.currentTimeMillis()
            }
            return if (chunks.isEmpty()) null else chunks.removeFirst()
        }
    }

    fun isEmpty(): Boolean = synchronized(lock) { chunks.isEmpty() }
}

/** Recorder buffer sizing (unit-tested): about twelve seconds. */
internal object VoiceRecorderBuffer {
    const val BUFFER_SECONDS = 12
    const val CHUNK_SAMPLES = 1600
    const val QUEUE_CHUNKS = 150 // 15 s of 0.1 s chunks

    fun bytesFor(minBufferBytes: Int, sampleRate: Int): Int =
        maxOf(minBufferBytes, sampleRate * 2 * BUFFER_SECONDS)
}

/**
 * Hardware keys while listening (unit-tested). A physical keyboard
 * bypasses the on-screen key pipeline, so every editing key must
 * run the same commit-partial-and-cancel guard before the editor
 * sees it. Only editing keys interrupt (gate round 3): volume,
 * back, media and other non-editing keys edit nothing and must
 * not end dictation; pure modifiers edit nothing either, the key
 * they modify interrupts instead.
 */
internal object VoiceHardwareKeyInterrupt {
    fun shouldInterrupt(
        voiceActive: Boolean,
        isEditingKey: Boolean,
    ): Boolean = voiceActive && isEditingKey
}

/**
 * Composing support for dictation (unit-tested). Web, terminal and
 * other non-rich editors corrupt or ignore composing text, so
 * partials stay in the listening bar there and only finished
 * segments are committed with commitText. A composing write the
 * editor refuses (returns false) also switches the session to that
 * fallback instead of desyncing silently.
 */
internal object VoiceComposingPolicy {
    enum class Mode { COMPOSING, COMMIT_ONLY }

    fun initialMode(
        composingEnabled: Boolean,
        richInputEditor: Boolean,
        terminalEditor: Boolean,
        passwordEditor: Boolean,
    ): Mode = if (
        composingEnabled && richInputEditor && !terminalEditor &&
        !passwordEditor
    ) {
        Mode.COMPOSING
    } else {
        Mode.COMMIT_ONLY
    }

    /** A refused composing write downgrades the session, never retries. */
    fun afterComposingWrite(mode: Mode, accepted: Boolean): Mode =
        if (mode == Mode.COMPOSING && !accepted) Mode.COMMIT_ONLY else mode
}

/**
 * Detached-finalize tail delivery (unit-tested).
 *
 * Stop-then-hide: the visible partial is committed synchronously
 * before the editor goes away, and decoding of the buffered tail
 * continues detached. When the decoded final arrives it revises
 * the visible text word by word (gate round 3): an exact-prefix
 * final adds only its suffix with the final's own spacing, so a
 * fragment ("world" -> "worlds") never gains a space; a final
 * that revises the last visible word replaces that word instead
 * of duplicating it or dropping the rest of the sentence.
 */
internal object VoiceDetachedTail {
    /**
     * Replace the last [replaceVisibleChars] characters of the
     * committed visible text with [insertText], verbatim: spacing
     * comes from the final text itself, never re-prepared.
     */
    data class Revision(
        val replaceVisibleChars: Int,
        val insertText: String,
    )

    private data class WordAt(val text: String, val start: Int)

    private fun wordsOf(text: String): List<WordAt> =
        Regex("\\S+").findAll(text).map {
            WordAt(it.value, it.range.first)
        }.toList()

    /** Revision to apply, or null when nothing safe remains. */
    fun revision(
        finalText: String,
        committedVisible: String?,
    ): Revision? {
        val final = finalText.trim()
        if (final.isBlank()) return null
        val visible = committedVisible?.trim().orEmpty()
        if (visible.isEmpty()) return Revision(0, final)
        if (final == visible) return null
        if (final.startsWith(visible)) {
            val suffix = final.substring(visible.length)
            return if (suffix.isBlank()) null else Revision(0, suffix)
        }
        val visibleWords = wordsOf(visible)
        val finalWords = wordsOf(final)
        var common = 0
        while (common < visibleWords.size &&
            common < finalWords.size &&
            visibleWords[common].text == finalWords[common].text
        ) {
            common++
        }
        if (common == visibleWords.size) {
            // Every visible word survives; only spacing or
            // punctuation differed. Add the final's remaining
            // words with one separating space.
            if (common >= finalWords.size) return null
            val rest = final.substring(finalWords[common].start)
            val needsSpace = visible.lastOrNull()?.let {
                !it.isWhitespace() && it !in "([{"
            } == true && rest.firstOrNull()?.let {
                it !in ".,!?;:%)]}।،؟؛。！？、"
            } == true
            return Revision(0, if (needsSpace) " $rest" else rest)
        }
        // The final revises the visible text from word [common]
        // on: replace that visible tail with the final's tail.
        var replaceStart = visibleWords[common].start
        val insertText = if (common < finalWords.size) {
            final.substring(finalWords[common].start)
        } else {
            // Final is shorter: also take the space before the
            // removed words so no trailing space is left behind.
            if (replaceStart > 0 && visible[replaceStart - 1] == ' ') {
                replaceStart--
            }
            ""
        }
        val revision = Revision(visible.length - replaceStart, insertText)
        return revision.takeIf {
            it.replaceVisibleChars > 0 || it.insertText.isNotBlank()
        }
    }

    /**
     * Applies [revision] to a plain accumulated string (test-voice
     * screen), where [committedVisible] is its exact suffix.
     */
    fun applyToAccumulated(
        accumulated: String,
        committedVisible: String?,
        finalText: String,
    ): String {
        val visible = committedVisible?.trim().orEmpty()
        val revision = revision(finalText, visible) ?: return accumulated
        if (visible.isEmpty()) return accumulated + revision.insertText
        if (!accumulated.endsWith(visible)) return accumulated
        val keep = accumulated.length - revision.replaceVisibleChars
        return accumulated.substring(0, keep) + revision.insertText
    }
}

/**
 * Where a detached suffix lands after intervening typing or a
 * cursor move (unit-tested). The anchor is the text that ended at
 * the original commit position; if typing before it shifted that
 * position, the anchor occurrence nearest the original position
 * is the same place. No anchor, no insert: resync instead of
 * guessing into the wrong place.
 */
internal object VoiceDetachedInsert {
    fun locateAnchorEnd(
        textAround: String,
        aroundStartOffset: Int,
        anchor: String,
        originalEnd: Int,
    ): Int? {
        if (anchor.isEmpty()) return originalEnd
        var best: Int? = null
        var from = 0
        while (true) {
            val index = textAround.indexOf(anchor, from)
            if (index < 0) break
            val end = aroundStartOffset + index + anchor.length
            if (best == null ||
                kotlin.math.abs(end - originalEnd) <
                kotlin.math.abs(best - originalEnd)
            ) {
                best = end
            }
            from = index + 1
        }
        return best
    }

    /** User cursor after an insert at [insertEnd] of [delta] chars. */
    fun restoredCursor(
        userCursor: Int,
        insertEnd: Int,
        delta: Int,
        cursorWasAtInsertEnd: Boolean,
    ): Int = when {
        userCursor > insertEnd -> userCursor + delta
        userCursor == insertEnd && cursorWasAtInsertEnd ->
            insertEnd + delta
        else -> userCursor
    }
}

/**
 * Identity-guarded slot for the active session's typing guard
 * (unit-tested). A stale session finishing, erroring or being
 * cancelled late must never clear the guard of the session that
 * replaced it: only the exact handler instance that was installed
 * can clear itself. Finish -> start -> typing therefore always
 * interrupts the new session, never wipes its guard and lets typed
 * keys corrupt the new composing partial.
 */
internal class VoiceSessionGuardSlot<T> {
    var current: T? = null
        private set

    fun set(handler: T) {
        current = handler
    }

    /** Clears only if [handler] is still the installed guard. */
    fun clearIfSame(handler: T): Boolean {
        if (current !== handler) return false
        current = null
        return true
    }

}

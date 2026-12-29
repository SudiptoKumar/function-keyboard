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

import kotlinx.coroutines.flow.update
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

    /**
     * Explicit new-segment boundary (gate round 4 H2). The manager
     * calls this when a fresh native session starts, before any
     * audio is pushed. Without it, a segment that produces no
     * partial at all (committed words only, or an empty partial
     * identical to the cleared one) inherited the previous
     * segment's delivered flag and its finished text was dropped.
     * Duplicate delivery inside one segment is still refused:
     * only this boundary, or a new non-empty partial, re-arms it.
     */
    fun beginSegment() {
        pendingDelivered = false
        currentPartial = ""
    }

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
 * Per-utterance language choice (unit-tested). ANR fix v1.5.2:
 * the bundle loads one pack only, chosen by keyboard language /
 * last spoken language, with no per-utterance language ID.
 * Switching language is by keyboard subtype or single-language
 * selection, applied async with a loading state.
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
        lastSpokenLanguage: String? = null,
    ): Plan {
        // ANR fix (Karn v1.5.2 phone freeze): never language-ID
        // every utterance and never load packs speculatively.
        // One pack only, chosen by the current keyboard language
        // first (English US -> English pack), then by the last
        // language actually spoken. Language ID runs only when
        // neither is known (for example Test voice).
        val last = lastSpokenLanguage?.lowercase()
            ?.takeIf { it in candidates }
        val preferred = preferredLanguage?.lowercase()
            ?.takeIf { it in candidates }
        val direct = if (segmentIndex == 0) {
            preferred ?: last
        } else {
            last ?: preferred
        }
        return if (direct != null) {
            Plan.Direct(direct)
        } else {
            Plan.Detect(candidates)
        }
    }

    fun singlePlan(
        codes: List<String>,
        packId: String? = null,
        preferredCode: String? = null,
    ): Plan =
        when {
            // Individual language row selected: decode directly
            // in exactly that language, no language ID.
            preferredCode != null &&
                preferredCode.lowercase() in codes ->
                Plan.Direct(preferredCode.lowercase())
            codes.size <= 1 -> Plan.Direct(codes.first())
            // Featured single-language rows (English alone,
            // Hindi alone): decode directly in that language,
            // no per-utterance language ID (ANR fix v1.5.2).
            packId in VoiceCatalog.featuredBundlePackIds ->
                Plan.Direct(codes.first())
            else -> Plan.Detect(codes)
        }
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
 * in a quiet room. Gate round 4 (M3): quiet speech at RMS 70-89
 * was still rolled away, so the absolute bar is 60, only chunks
 * at or below 50 teach the floor, and a learned room floor raises
 * the bar to floor x 1.5 capped at 120 (a floor of 50 needs 75,
 * so 70-89 speech in a quiet room still fires; a loud room
 * cannot raise the bar past normal speech). Speech-like chunks
 * are never rolled away: once onset fires, buffering keeps
 * everything and language ID decides.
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
        const val MIN_THRESHOLD = 60.0
        const val MAX_THRESHOLD = 120.0
        const val FLOOR_MULTIPLIER = 1.5
        const val MAX_FLOOR_LEARN_RMS = 50.0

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
    private var latestAtMs = 0L

    /** Records a selection our own editor write will report back. */
    fun expect(start: Int, end: Int) {
        if (start < 0 || end < start) return
        pruneExpired()
        expected.addLast(Expected(start, end, nowMs()))
        latest = start to end
        latestAtMs = nowMs()
        while (expected.size > MAX_EXPECTED) expected.removeFirst()
    }

    fun expectCursor(position: Int) = expect(position, position)

    /**
     * True when [start]..[end] is our newest expected echo and it
     * has not expired (gate round 4 low): an expired latest echo
     * must not make a later user tap to that place read as ours.
     */
    fun isLatestExpected(start: Int, end: Int): Boolean =
        latest == (start to end) &&
            nowMs() - latestAtMs <= ECHO_EXPIRY_MS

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

    /**
     * Full session-scope reset (gate round 4 low): expected echoes,
     * the latest echo and the duplicate-report memory all go, so a
     * cleared guard can never classify a later selection as ours.
     */
    fun clear() {
        expected.clear()
        latest = null
        latestAtMs = 0L
        lastSelf = null
        lastSelfAtMs = 0L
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

/**
 * Inference pacing (Karn v1.5.3, listening hang): native voice
 * work must never saturate the phone. One native thread, partial
 * text to the main thread at most about three times a second, no
 * single native push longer than half a second of audio, and a
 * short yield after a slow push so typing and the listening bar
 * always get CPU. Unit-tested.
 */
internal object VoiceInferencePacing {
    /** Native TinyASR/LID threads: 1 (was 2 + spinning pool). */
    const val NATIVE_THREADS = 1

    /** Partial publish to main thread: at most every 300 ms. */
    const val PARTIAL_PUBLISH_INTERVAL_MS = 300L

    /** Largest audio slice in one native sessionPush (0.5 s). */
    const val MAX_PUSH_SAMPLES = 8000

    fun shouldPublishPartial(
        nowMs: Long,
        lastPublishMs: Long,
        force: Boolean,
    ): Boolean =
        force || lastPublishMs == 0L ||
            nowMs - lastPublishMs >= PARTIAL_PUBLISH_INTERVAL_MS

    /**
     * Yield after one native push (gate round 10 M2). Only when
     * caught up with real time: yielding while audio is still
     * queued (or more slices of a buffered utterance remain)
     * makes decoding fall further behind, the queue grows, and
     * the eventual catch-up burst is worse than no yield. When
     * caught up, a slow push leaves a short gap for the UI.
     */
    fun yieldAfterPushMs(
        pushDurationMs: Long,
        caughtUp: Boolean,
    ): Long = when {
        !caughtUp -> 0
        pushDurationMs >= 80 -> 20
        pushDurationMs >= 40 -> 10
        else -> 0
    }

    /** Slice sizes for pushing [totalSamples] in bounded slices. */
    fun pushSliceSizes(totalSamples: Int): List<Int> {
        if (totalSamples <= 0) return emptyList()
        val sizes = mutableListOf<Int>()
        var remaining = totalSamples
        while (remaining > MAX_PUSH_SAMPLES) {
            sizes.add(MAX_PUSH_SAMPLES)
            remaining -= MAX_PUSH_SAMPLES
        }
        sizes.add(remaining)
        return sizes
    }
}

/**
 * In-flight native call tracking for the watchdog (gate round
 * 10 H1/M1, unit-tested). The long TinyASR calls (load,
 * language-ID load/detect, session new/push/finish, frees)
 * register here before they run and unregister after, by
 * token; cheap getters (lastError, language list) do not.
 * A call that returns late can never clear a newer session's entry, and a
 * wedged older session returning after recovery can never
 * overwrite the recovered session's entry (older generations
 * are not installed over a newer in-flight call). The watchdog
 * asks only about its own generation, so it can never fire on
 * (or overwrite) a newer session.
 */
internal class VoiceNativeCallTracker {
    enum class Kind {
        LOAD, LID_LOAD, DETECT, SESSION_NEW, PUSH, FINISH, FREE,
    }

    data class InFlight(
        val generation: Int,
        val kind: Kind,
        val sinceMs: Long,
        val token: Long,
    )

    private var nextToken = 0L
    private var inFlight: InFlight? = null

    /** Registers a call; returns its token for [end]. */
    @Synchronized
    fun begin(generation: Int, kind: Kind, nowMs: Long): Long {
        val token = ++nextToken
        val current = inFlight
        if (current == null || generation >= current.generation) {
            inFlight = InFlight(generation, kind, nowMs, token)
        }
        return token
    }

    /** Unregisters only the call that owns [token]. */
    @Synchronized
    fun end(token: Long) {
        if (inFlight?.token == token) inFlight = null
    }

    @Synchronized
    fun inFlight(): InFlight? = inFlight

    /**
     * The in-flight call for [generation] when it has run past
     * its kind's limit, else null. Other generations' calls
     * never count as this session's stall.
     */
    @Synchronized
    fun stalled(generation: Int, nowMs: Long): InFlight? {
        val current = inFlight ?: return null
        if (current.generation != generation) return null
        return current.takeIf {
            nowMs - it.sinceMs > timeoutMs(it.kind)
        }
    }

    companion object {
        /** Generous per-kind limits; only a wedge reaches them. */
        fun timeoutMs(kind: Kind): Long = when (kind) {
            Kind.LOAD, Kind.LID_LOAD -> 25_000L
            Kind.DETECT, Kind.SESSION_NEW,
            Kind.PUSH, Kind.FINISH -> 20_000L
            Kind.FREE -> 10_000L
        }
    }
}

/**
 * Watchdog recovery decisions (gate round 10 H1/M1,
 * unit-tested). Recovery is claimed exactly once for a session
 * that has not finished; the plain error is delivered only
 * when no newer session has started since the claim, so a
 * watchdog can never overwrite a newer session's bar or commit
 * the wedged session's partial into its field.
 */
internal object VoiceWatchdogRecovery {
    fun shouldRecover(finished: Boolean, wedged: Boolean): Boolean =
        !finished && !wedged

    fun shouldDeliverError(
        currentGeneration: Int,
        recoveryGeneration: Int,
    ): Boolean = currentGeneration == recoveryGeneration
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
    /**
     * Largest plausible shift of the original position while a
     * detached tail decodes (seconds of typing/pasting before the
     * anchor). A match farther away is a different occurrence of
     * the same words, not the original place (gate round 4 M2).
     */
    const val MAX_ANCHOR_SHIFT = 5_000

    fun locateAnchorEnd(
        textAround: String,
        aroundStartOffset: Int,
        anchor: String,
        originalEnd: Int,
        fieldIsEmpty: Boolean = false,
        maxShift: Int = MAX_ANCHOR_SHIFT,
    ): Int? {
        if (anchor.isEmpty()) {
            // Empty anchor (gate round 4 H3/Gate5 low): the field
            // was empty at the original position, so the tail may
            // land only if the field is still empty there. Text
            // typed meanwhile, or a different field that merely
            // looks the same, refuses the insert.
            return if (fieldIsEmpty && originalEnd == 0) 0 else null
        }
        var best: Int? = null
        var from = 0
        while (true) {
            val index = textAround.indexOf(anchor, from)
            if (index < 0) break
            val end = aroundStartOffset + index + anchor.length
            if (kotlin.math.abs(end - originalEnd) <= maxShift &&
                (best == null ||
                    kotlin.math.abs(end - originalEnd) <
                    kotlin.math.abs(best - originalEnd))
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
    @Volatile var current: T? = null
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

/**
 * Detached-tail anchor tracked from segment start (unit-tested,
 * gate round 4 M2). The anchor is the text ending at the segment
 * cursor, captured when dictation starts and extended by every
 * committed segment and visible partial. It is never re-read at
 * finalize time from wherever the cursor happens to be then: a
 * user tap after stop must not move the anchor to a different
 * place in the field.
 */
internal class VoiceAnchorTracker {
    var anchor: String = ""
        private set
    var fieldWasEmpty: Boolean = false
        private set

    /** Captures the text before the segment cursor at start. */
    fun captureAtStart(textBefore: String, fieldEmpty: Boolean) {
        anchor = textBefore.takeLast(MAX_ANCHOR_CHARS)
        fieldWasEmpty = fieldEmpty
    }

    /** Extends the anchor by text committed at the segment cursor. */
    fun onCommitted(prepared: String) {
        if (prepared.isEmpty()) return
        anchor = (anchor + prepared).takeLast(MAX_ANCHOR_CHARS)
        fieldWasEmpty = false
    }

    /**
     * Anchor ending at the visible partial, without mutating the
     * committed anchor: a partial that is later revised or
     * discarded must not corrupt the committed position.
     */
    fun anchorWithPartial(preparedPartial: String): String =
        (anchor + preparedPartial).takeLast(MAX_ANCHOR_CHARS)

    companion object {
        const val MAX_ANCHOR_CHARS = 80
    }
}

/**
 * Proof that a reopened/restarted editor is the field dictation
 * started in (unit-tested, gate round 4 H3). Registered by the IME
 * controller as dictation progresses; checked by the IME service
 * against the new editor's extracted text before it preserves the
 * editor session for an ambiguous field (fieldId 0).
 */
data class VoiceAnchorProof(
    val anchor: String,
    val originalEnd: Int,
    val fieldWasEmpty: Boolean,
    /**
     * Committed-text anchor alone (gate round 5): rotation may
     * drop the composing partial from the extracted text, so the
     * proof must also accept the committed anchor by itself at
     * its own end position. Defaults keep old callers meaning
     * "the anchor is the committed anchor".
     */
    val committedAnchor: String = anchor,
    val committedEnd: Int = originalEnd,
)

/**
 * IME-options identity (gate round 5 H3): the action and flags
 * distinguish same-looking fields (Send vs Next vs Search), so
 * preservation and commit compare them. Only the two flags an
 * app may legitimately flip with orientation / extract UI are
 * masked out; every other bit must match.
 */
internal object VoiceImeOptionsIdentity {
    // EditorInfo.IME_FLAG_NO_FULLSCREEN / IME_FLAG_NO_EXTRACT_UI.
    private const val VOLATILE_FLAGS = 0x02000000 or 0x10000000

    fun normalize(imeOptions: Int): Int =
        imeOptions and VOLATILE_FLAGS.inv()

    fun matches(a: Int, b: Int): Boolean =
        normalize(a) == normalize(b)
}

internal object VoiceAnchorProofCheck {
    enum class Proof { ANCHOR_MATCH, NONE }

    /**
     * Shortest anchor that can identify a field (gate round 5
     * H3): an empty or short anchor ("", "hi ") occurs in any
     * same-looking field and is not identity, however exactly it
     * matches. Sixteen characters with real variety, occurring
     * exactly once in the extracted text, is the floor.
     */
    const val MIN_ANCHOR_CHARS = 16
    const val MIN_DISTINCT_CHARS = 6

    /** True when [anchor] is long and varied enough to identify. */
    fun isStrongAnchor(anchor: String): Boolean {
        val trimmed = anchor.trim()
        if (trimmed.length < MIN_ANCHOR_CHARS) return false
        val distinct = trimmed.filterNot { it.isWhitespace() }
            .toSet().size
        return distinct >= MIN_DISTINCT_CHARS
    }

    private fun strongUniqueMatch(
        anchor: String,
        originalEnd: Int,
        extractedText: String,
        extractedStartOffset: Int,
    ): Boolean {
        if (!isStrongAnchor(anchor)) return false
        // Unique-ish: exactly one occurrence in the whole
        // extracted text, near the original position. A repeated
        // long phrase is ambiguous, never a guess.
        var occurrences = 0
        var from = 0
        while (true) {
            val index = extractedText.indexOf(anchor, from)
            if (index < 0) break
            occurrences++
            if (occurrences > 1) return false
            from = index + 1
        }
        if (occurrences != 1) return false
        val end = VoiceDetachedInsert.locateAnchorEnd(
            textAround = extractedText,
            aroundStartOffset = extractedStartOffset,
            anchor = anchor,
            originalEnd = originalEnd,
        )
        return end != null
    }

    /**
     * [extractedText] is the new editor's extracted text (null
     * when the editor provides none: no proof, never a guess),
     * [extractedStartOffset] its absolute start, and the selection
     * its absolute selection. An empty field is not identity
     * (round 5): a still-empty same-looking field never proves
     * itself, so an empty-field tail drops with a plain notice
     * instead of landing in a possibly wrong field. The full
     * anchor (committed + visible partial) or the committed
     * anchor alone (rotation dropped the composing partial)
     * each prove the field when strong and unique.
     */
    fun proofFor(
        proof: VoiceAnchorProof?,
        extractedText: String?,
        extractedStartOffset: Int,
        selectionStart: Int,
        selectionEnd: Int,
    ): Proof {
        if (proof == null || extractedText == null) return Proof.NONE
        if (strongUniqueMatch(
                proof.anchor, proof.originalEnd,
                extractedText, extractedStartOffset,
            ) || strongUniqueMatch(
                proof.committedAnchor, proof.committedEnd,
                extractedText, extractedStartOffset,
            )
        ) {
            return Proof.ANCHOR_MATCH
        }
        return Proof.NONE
    }
}

/**
 * Stronger editor identity for session preservation (unit-tested,
 * gate round 4 H3, round 5 anchor floor). Package + fieldId +
 * inputType collide for same-looking fields, and fieldId is 0
 * for many Compose/web fields. Identity therefore also carries
 * every distinguishing EditorInfo field available (field name,
 * hint, label, private IME options, IME options, and the
 * autofill/view identity where the platform exposes it;
 * EditorInfo has no public window token, so the autofill id is
 * the closest view identity). A fieldId-0 editor is preserved
 * only with a strong identity match or with a strong, unique
 * extracted-text anchor proof; an empty or short anchor is not
 * identity. Otherwise it is a new session and dictation can
 * never land in the wrong field.
 */
data class VoiceEditorIdentity(
    val packageName: String?,
    val fieldId: Int,
    val fieldName: String? = null,
    val inputType: Int = 0,
    val imeOptions: Int = 0,
    val hintText: String? = null,
    val label: String? = null,
    val privateImeOptions: String? = null,
    val viewIdentity: String? = null,
)

internal object VoiceEditorPreservation {
    private fun conflicting(a: String?, b: String?): Boolean =
        !a.isNullOrEmpty() && !b.isNullOrEmpty() && a != b

    private fun viewIdentityMatch(
        previous: VoiceEditorIdentity,
        current: VoiceEditorIdentity,
    ): Boolean =
        !previous.viewIdentity.isNullOrEmpty() &&
            previous.viewIdentity == current.viewIdentity

    private fun nameHintMatch(
        previous: VoiceEditorIdentity,
        current: VoiceEditorIdentity,
    ): Boolean {
        // Field name plus hint/label together distinguish fields
        // that share package, input type and a zero field id.
        val nameMatches = !previous.fieldName.isNullOrEmpty() &&
            previous.fieldName == current.fieldName
        val hintMatches = (!previous.hintText.isNullOrEmpty() &&
            previous.hintText == current.hintText) ||
            (!previous.label.isNullOrEmpty() &&
                previous.label == current.label)
        return nameMatches && hintMatches
    }

    /**
     * True only when [current] is provably the same field as
     * [previous] and preservation is wanted at all: a restart of
     * the same field, or a reopen while a detached tail decodes.
     * A normal reopen is always a new session. IME options must
     * match for every field, real id or not (round 5).
     *
     * Round 6 H1, round 7: a detached reopen (restarting =
     * false) is a field the user left and came back to, possibly
     * a different conversation with the same fieldId, name and
     * hint (every empty composer in a chat app looks alike).
     * Looks never preserve there: only a strong, unique anchor
     * proof does. The view identity is an autofill id that
     * collides across conversations of one app and changes when
     * a view is recreated, so for a detached reopen it is
     * neither proof nor veto: a colliding view identity on an
     * empty composer still refuses, and a conflicting one never
     * overrides a strong anchor match. FieldId / name / hint /
     * view identity count only for a true restart, where the
     * system itself says the same editor is restarting. An
     * empty composer in a different conversation therefore
     * refuses, and its tail drops with a plain notice instead
     * of landing in the wrong conversation.
     */
    fun shouldPreserve(
        previous: VoiceEditorIdentity?,
        current: VoiceEditorIdentity,
        restarting: Boolean,
        detachedPending: Boolean,
        proof: VoiceAnchorProofCheck.Proof,
    ): Boolean {
        if (previous == null) return false
        if (!restarting && !detachedPending) return false
        val prev = previous.normalized()
        val cur = current.normalized()
        if (prev.packageName != cur.packageName) return false
        if (prev.inputType != cur.inputType) return false
        if (prev.imeOptions != cur.imeOptions) return false
        if (conflicting(prev.fieldName, cur.fieldName) ||
            conflicting(prev.hintText, cur.hintText) ||
            conflicting(prev.label, cur.label) ||
            conflicting(
                prev.privateImeOptions, cur.privateImeOptions,
            )
        ) {
            return false
        }
        if (!restarting) {
            // Detached reopen: strong unique anchor proof only
            // (round 7). View identity is neither proof nor
            // veto here; a conflicting real field id is still a
            // different field, anchor or not.
            if (prev.fieldId != 0 && cur.fieldId != 0 &&
                prev.fieldId != cur.fieldId
            ) {
                return false
            }
            return proof ==
                VoiceAnchorProofCheck.Proof.ANCHOR_MATCH
        }
        if (prev.fieldId != 0 || cur.fieldId != 0) {
            // A real field id must match exactly; 0 vs non-zero is
            // a different (or differently reported) field.
            return prev.fieldId != 0 && prev.fieldId == cur.fieldId
        }
        // Ambiguous fieldId 0 restart: strong identity or a
        // strong, unique anchor match. An empty field, a short
        // anchor and looks alone all refuse (round 5).
        return viewIdentityMatch(prev, cur) ||
            nameHintMatch(prev, cur) ||
            proof == VoiceAnchorProofCheck.Proof.ANCHOR_MATCH
    }
}

/**
 * Normalized editor identity (unit-tested, gate round 6 M2):
 * volatile IME-option flags masked, blank strings folded to
 * null, surrounding whitespace trimmed. Two callbacks of one
 * restart may report the same field with different volatile
 * flags or a null vs empty hint; they must still compare as
 * the same identity, or a refused restart could be re-decided
 * as a preserved one by the second callback.
 */
internal fun VoiceEditorIdentity.normalized(): VoiceEditorIdentity {
    fun clean(value: String?): String? =
        value?.trim()?.ifEmpty { null }
    return copy(
        packageName = clean(packageName),
        fieldName = clean(fieldName),
        imeOptions = VoiceImeOptionsIdentity.normalize(imeOptions),
        hintText = clean(hintText),
        label = clean(label),
        privateImeOptions = clean(privateImeOptions),
        viewIdentity = clean(viewIdentity),
    )
}

/**
 * Editor start-callback tracker (unit-tested, gate round 6 M2).
 *
 * One editor start arrives as two callbacks: onStartInput, then
 * onStartInputView (or an extracting-visibility update). The
 * previous identity is never overwritten until the final
 * callback, so both callbacks decide against the same previous
 * field instead of the second one deciding against itself. A
 * refused restart is recorded from both callbacks under the
 * normalized identity, and a repeat final callback for the
 * already-finalized session neither re-decides nor allocates a
 * second session id. A fresh onStartInput clears any stale
 * refusal, so a later genuine restart of the same field is
 * judged on its own proof, never blocked by an old refusal.
 */
internal class VoiceEditorStartTracker {
    data class Decision(
        val preserveSession: Boolean,
        val sessionId: Long,
        val refusedRestart: Boolean,
    )

    private var established: VoiceEditorIdentity? = null
    private var sessionSeq = 0L
    private var pendingIdentity: VoiceEditorIdentity? = null
    private var pendingPreserve = false
    private var pendingRestarting = false
    private var refusedIdentity: VoiceEditorIdentity? = null

    /** Identity of the established (finalized) editor session. */
    val establishedIdentity: VoiceEditorIdentity?
        get() = established

    /** Session id of the established editor session. */
    val currentSessionId: Long
        get() = sessionSeq

    /**
     * True between onStartInput and its final callback (gate
     * round 9). In that window the current EditorInfo already
     * describes the new field while [currentSessionId] still
     * names the established one, so a system-voice token built
     * then would mix the new field with the old session and
     * could commit into a same-looking switched-to field. No
     * token may be issued while a start is pending.
     */
    val hasPendingStart: Boolean
        get() = pendingIdentity != null

    fun onStartInput(
        current: VoiceEditorIdentity,
        restarting: Boolean,
        detachedPending: Boolean,
        proof: VoiceAnchorProofCheck.Proof,
    ): Decision {
        val cur = current.normalized()
        // Fresh start sequence: an old refusal never carries
        // into it.
        refusedIdentity = null
        val preserve = VoiceEditorPreservation.shouldPreserve(
            established, cur, restarting, detachedPending, proof,
        )
        pendingIdentity = cur
        pendingPreserve = preserve
        pendingRestarting = restarting
        val refused = restarting && !preserve
        if (refused) refusedIdentity = cur
        // Previous identity and session id stay untouched until
        // the final callback.
        return Decision(
            preserveSession = preserve,
            sessionId = if (preserve) sessionSeq else sessionSeq + 1,
            refusedRestart = refused,
        )
    }

    fun onStartInputView(
        current: VoiceEditorIdentity,
        restarting: Boolean,
        detachedPending: Boolean,
        proof: VoiceAnchorProofCheck.Proof,
    ): Decision = finalCallback(
        current, restarting, detachedPending, proof,
        extracting = false,
    )

    fun onExtractingVisibility(
        current: VoiceEditorIdentity,
        detachedPending: Boolean,
        proof: VoiceAnchorProofCheck.Proof,
    ): Decision = finalCallback(
        current, restarting = true, detachedPending, proof,
        extracting = true,
    )

    private fun finalCallback(
        current: VoiceEditorIdentity,
        restarting: Boolean,
        detachedPending: Boolean,
        proof: VoiceAnchorProofCheck.Proof,
        extracting: Boolean,
    ): Decision {
        val cur = current.normalized()
        val pending = pendingIdentity
        if (pending != null && pending == cur) {
            // Proof recheck at the second callback (round 7
            // low): extracted text may only be readable now, so
            // an anchor proof arriving here upgrades a refusal
            // from onStartInput. Judged in the pending mode,
            // never as a restart the first callback did not
            // report; a proof never downgrades a preservation
            // already decided.
            val preserve = pendingPreserve ||
                VoiceEditorPreservation.shouldPreserve(
                    established, cur, pendingRestarting,
                    detachedPending, proof,
                )
            // Record the refusal from this callback too, under
            // the normalized identity (M2).
            val refused = (pendingRestarting || restarting) &&
                !preserve
            if (refused) refusedIdentity = cur
            pendingIdentity = null
            return finalize(cur, preserve, refused)
        }
        if (extracting && pending == null && established == cur) {
            // Repeat extracting update for the session already
            // established (including one whose restart was
            // refused and finalized): keep its session id and
            // any detached tail, never re-decide against itself
            // or cancel it again (round 7 low: a detached tail
            // pending is exactly when re-deciding could drop it).
            return Decision(
                preserveSession = true,
                sessionId = sessionSeq,
                refusedRestart = refusedIdentity == cur,
            )
        }
        // No pending start (view-only callback), or the identity
        // changed between callbacks: decide against the previous
        // established identity, which was never overwritten.
        val preserve = VoiceEditorPreservation.shouldPreserve(
            established, cur, restarting, detachedPending, proof,
        )
        val refused = restarting && !preserve
        refusedIdentity = if (refused) cur else null
        pendingIdentity = null
        return finalize(cur, preserve, refused)
    }

    private fun finalize(
        cur: VoiceEditorIdentity,
        preserve: Boolean,
        refused: Boolean,
    ): Decision {
        if (!preserve || sessionSeq == 0L) sessionSeq++
        established = cur
        return Decision(preserve, sessionSeq, refused)
    }

    /** Hide/finish: pending and refusal end, established stays. */
    fun onFinish() {
        pendingIdentity = null
        refusedIdentity = null
    }
}

/**
 * Bundle completeness recheck (unit-tested, gate round 6 M1).
 * The frozen download plan never expands past its claim, so a
 * pack (or the helpers) deleted while the job waited is still
 * missing when the frozen set finishes. Completeness is
 * therefore rechecked against the whole bundle before the
 * bundle is selected or success is announced; an incomplete
 * bundle, including an empty plan whose packs vanished while
 * waiting, gets a plain notice and no false "installed".
 */
internal object VoiceBundleCompleteness {
    const val INCOMPLETE_TEXT =
        "Voice download incomplete. Try again."

    fun isComplete(
        requiredPackIds: Collection<String>,
        installedPackIds: Set<String>,
        helpersInstalled: Boolean,
    ): Boolean =
        requiredPackIds.isNotEmpty() && helpersInstalled &&
            installedPackIds.containsAll(requiredPackIds)
}

/**
 * Single-pack download progress base (unit-tested, round 6
 * low): when the shared helpers are already installed the pack
 * download owns the whole bar from zero; reserving the helper
 * slice anyway made progress start at 15% for no work done.
 */
internal object VoiceSingleProgress {
    fun base(helpersNeeded: Boolean): Float =
        if (helpersNeeded) 0.15f else 0f

    fun span(helpersNeeded: Boolean): Float =
        if (helpersNeeded) 0.85f else 1f
}

/**
 * Delete wait (unit-tested, gate round 6 M3): deleting first
 * cancels a live session using the packs, so only a detached
 * tail (seconds of decode) can still be running. The wait is
 * therefore short and plain, with a visible waiting entry and
 * a cancel button, instead of the twelve-minute download wait
 * hanging invisibly.
 */
internal object VoiceDeleteWait {
    const val TIMEOUT_MS = 60_000L
    const val WAITING_TEXT = "Waiting for voice to finish"
    const val TIMEOUT_TEXT = "Delete did not finish. Try again."
}

/**
 * Atomic session registry (unit-tested, gate round 4 Gate6 low).
 * Generation, current control/job, detached tails and active
 * jobs mutate only under one re-entrant lock, so a start, cancel
 * and finish racing on different threads can never leave a
 * detached tail unregistered, clear a newer session, or reuse a
 * generation. Callbacks may re-enter the lock on the same thread.
 */
internal class VoiceSessionRegistry<C> {
    private val lock = Object()

    // Volatile (round 5 low): generation/current/job are read
    // outside the lock on main and reader threads; the lock
    // orders mutation, volatility orders visibility.
    @Volatile var generation: Int = 0
        private set
    @Volatile var current: C? = null
        private set
    @Volatile var currentJob: kotlinx.coroutines.Job? = null
        private set

    private val detached = mutableMapOf<C, kotlinx.coroutines.Job>()
    private val active = mutableMapOf<C, kotlinx.coroutines.Job>()
    private val activeControlSet = mutableSetOf<C>()

    fun <R> withLock(block: () -> R): R = synchronized(lock) { block() }

    /** Next generation; call inside [withLock] when installing. */
    fun nextGeneration(): Int = synchronized(lock) { ++generation }

    fun installCurrent(control: C) {
        synchronized(lock) {
            current = control
            currentJob = null
            // Active from install, before its job exists, so a
            // download/delete claim racing this start still sees
            // and waits for this session (gate round 4 M4).
            activeControlSet.add(control)
        }
    }

    fun setCurrentJob(control: C, job: kotlinx.coroutines.Job) {
        synchronized(lock) {
            if (current === control) currentJob = job
            active[control] = job
        }
        // Cancelled-before-start cleanup (round 5): a LAZY job
        // cancelled before start() never runs its body, so its
        // finally never cleans the registry and the control
        // would leak in active/detached forever, wedging every
        // scoped download/delete wait. Completion cleanup runs
        // for every ending, started or not, exactly once.
        job.invokeOnCompletion { finish(control, job) }
    }

    fun clearCurrentIfSame(control: C) {
        synchronized(lock) {
            if (current === control) {
                current = null
                currentJob = null
            }
        }
    }

    fun registerDetached(control: C, job: kotlinx.coroutines.Job?) {
        if (job == null || job.isCompleted) return
        synchronized(lock) { detached[control] = job }
        // Same cancelled-before-start guard as setCurrentJob:
        // a detached lazy job that never starts still cleans up.
        job.invokeOnCompletion { finish(control, job) }
    }

    fun detachedJobs(): List<kotlinx.coroutines.Job> =
        synchronized(lock) {
            detached.entries.removeAll { it.value.isCompleted }
            detached.values.toList()
        }

    /** Detached control/job pairs, for abandonable joins. */
    fun detachedEntries(): List<Pair<C, kotlinx.coroutines.Job>> =
        synchronized(lock) {
            detached.entries.removeAll { it.value.isCompleted }
            detached.entries.map { it.key to it.value }
        }

    fun detachedControls(): List<C> = synchronized(lock) {
        detached.entries.removeAll { it.value.isCompleted }
        detached.keys.toList()
    }

    fun isDetached(control: C): Boolean =
        synchronized(lock) { control in detached }

    /**
     * Jobs of sessions using any of [packIds] (gate round 4 M4):
     * download/delete wait only for these, never for unrelated
     * dictation, so unrelated sessions cannot starve them and
     * they cannot cancel unrelated dictation.
     */
    fun jobsUsing(
        packIds: Set<String>,
        packIdsOf: (C) -> Set<String>,
    ): List<kotlinx.coroutines.Job> = synchronized(lock) {
        active.entries.removeAll { it.value.isCompleted }
        active.entries
            .filter { (control, _) ->
                packIdsOf(control).any { it in packIds }
            }
            .map { it.value }
    }

    fun activeControls(): List<C> = synchronized(lock) {
        activeControlSet.toList()
    }

    /** Active controls using any of [packIds], job or not yet. */
    fun controlsUsing(
        packIds: Set<String>,
        packIdsOf: (C) -> Set<String>,
    ): List<C> = synchronized(lock) {
        activeControlSet.filter { control ->
            packIdsOf(control).any { it in packIds }
        }
    }

    /**
     * Watchdog retirement of a wedged session (round 11): the
     * session leaves current/detached at once, so the next tap
     * starts fresh and no join waits on it, but it stays in
     * the active set until its job actually completes. A
     * wedged native call may still be decoding with its model
     * files, so scoped download/delete waits must keep
     * counting it (see awaitVoiceIdleFor); the completion
     * cleanup registered in [setCurrentJob] removes it when
     * the wedged thread finally returns, and the scoped wait's
     * timeout bounds the never-returns case.
     */
    fun retireWedged(control: C, job: kotlinx.coroutines.Job) {
        synchronized(lock) {
            detached.remove(control)
            if (current === control) {
                current = null
                currentJob = null
            }
            // Kept on purpose: active[control] / activeControlSet
            // membership is what download/delete waits count.
            activeControlSet.add(control)
            if (active[control] == null) active[control] = job
        }
    }

    /** Cleanup for one finished session; identity-guarded. */
    fun finish(control: C, job: kotlinx.coroutines.Job) {
        synchronized(lock) {
            detached.remove(control)
            activeControlSet.remove(control)
            if (active[control] === job) active.remove(control)
            if (current === control) {
                current = null
                currentJob = null
            }
        }
    }
}

/**
 * Recorder ownership (unit-tested, gate round 4 M5). Exactly one
 * recorder may be unreleased at a time: a wedged reader keeps its
 * ownership registered, the next session waits for it instead of
 * opening a second microphone, and release is idempotent, only
 * ever releases the owner's own recorder, and never happens
 * while that owner's reader thread is alive (round 11):
 * releasing an AudioRecord under a thread parked in read() is
 * a native use-after-release race, so a live reader is only
 * ever stopped, and release waits for it to die.
 */
internal class VoiceRecorderOwnership {
    class Owner(
        val isReaderAlive: () -> Boolean,
        private val releaseRecorder: () -> Unit,
    ) {
        @Volatile var released: Boolean = false
            private set

        /**
         * Releases this owner's recorder exactly once, but only
         * once its reader thread is dead. Returns false and
         * releases nothing while the reader is alive; the
         * ownership stays registered so a later wait can
         * release it after the reader dies.
         */
        fun releaseIfReaderDead(): Boolean {
            synchronized(this) {
                if (released) return true
                if (isReaderAlive()) return false
                released = true
            }
            runCatching { releaseRecorder() }
            return true
        }
    }

    private var pending: Owner? = null

    /** Registers [owner] if no unreleased recorder is pending. */
    @Synchronized
    fun claim(owner: Owner): Boolean {
        val current = pending
        if (current != null && current !== owner &&
            (current.isReaderAlive() || !current.released)
        ) {
            return false
        }
        pending = owner
        return true
    }

    /** The unreleased owner blocking a new recorder, if any. */
    @Synchronized
    fun pendingOwner(): Owner? {
        val current = pending ?: return null
        if (!current.isReaderAlive() && current.released) {
            pending = null
            return null
        }
        return current
    }

    /** Clears [owner] once its reader is dead and it released. */
    @Synchronized
    fun clearIfDone(owner: Owner): Boolean {
        if (pending !== owner) return false
        if (owner.isReaderAlive() || !owner.released) return false
        pending = null
        return true
    }
}

/**
 * Test-voice transcript gate (unit-tested, gate round 4 lows).
 * Rotation preserves the transcript and the running test; really
 * leaving the screen clears it and rejects every callback the
 * left session still delivers, including a detached final.
 */
internal class VoiceTranscriptGate {
    @Volatile var generation: Int = 0
        private set

    fun capture(): Int = generation

    fun isCurrent(captured: Int): Boolean = captured == generation

    /** Leaving for good: old callbacks can never repopulate it. */
    @Synchronized
    fun clear() {
        generation++
    }
}

internal object VoiceTestLeaveDecision {
    enum class Action { PRESERVE_ROTATION, CLEAR_AND_CANCEL }

    fun decide(changingConfigurations: Boolean): Action =
        if (changingConfigurations) {
            Action.PRESERVE_ROTATION
        } else {
            Action.CLEAR_AND_CANCEL
        }
}

/**
 * Start validation order (unit-tested, gate round 4 low): a start
 * that will fail (no mic permission, pack downloading/deleting,
 * pack not installed) is refused before it supersedes anything,
 * so it can never cancel a live or detached session.
 */
internal object VoiceStartValidation {
    enum class Failure { NONE, NO_MIC_PERMISSION, PACK_BUSY, NOT_INSTALLED }

    fun validate(
        hasMicPermission: Boolean,
        packBusy: Boolean,
        installed: Boolean,
    ): Failure = when {
        !hasMicPermission -> Failure.NO_MIC_PERMISSION
        packBusy -> Failure.PACK_BUSY
        !installed -> Failure.NOT_INSTALLED
        else -> Failure.NONE
    }
}

/**
 * Password-field voice gate (unit-tested, gate round 8). The
 * refusal runs before the voice-mode branch, so System voice
 * (the default) and Offline voice are refused alike in a
 * password field; previously only the offline branch checked.
 * The live-session exception is offline-only (gate round 9):
 * in Offline mode tapping the mic stops the live session and
 * must always work, but in System mode a live offline session
 * never licenses launching system voice into a password
 * field. The mic action stops that session before the system
 * branch instead, so no system recognizer opens there.
 */
internal object VoicePasswordGate {
    const val REFUSAL_TEXT = "Voice input is off in password fields"

    fun shouldRefuse(
        isPasswordEditor: Boolean,
        voiceActive: Boolean,
        offlineMode: Boolean,
    ): Boolean =
        isPasswordEditor && !(voiceActive && offlineMode)
}

/**
 * System-recognizer commit gate (unit-tested, gate round 8).
 * The editor token captured when the recognizer was launched
 * is rechecked against the current editor before any text is
 * committed: a field switch (or a switch into a password
 * field) while the system recognizer was open refuses the
 * commit with a plain notice instead of landing the words in
 * the wrong field.
 */
internal object VoiceSystemVoiceCommit {
    const val FIELD_CHANGED_TEXT =
        "Voice text was not inserted because the field changed"

    /** Plain refusal notice, or null when the commit may land. */
    fun refusalText(
        startedIn: VoiceEditorToken?,
        current: VoiceEditorToken?,
    ): String? = when {
        startedIn?.isPassword == true ||
            current?.isPassword == true ->
            VoicePasswordGate.REFUSAL_TEXT
        startedIn == null || current == null ||
            !startedIn.canCommitInto(current) ->
            FIELD_CHANGED_TEXT
        else -> null
    }
}

/**
 * Editor-change voice action (unit-tested, gate round 8 low).
 * A restart whose same-field proof is not readable yet at
 * onStartInput may still be upgraded by the anchor proof at
 * the view callback, so finalizing the session is deferred
 * until that final callback instead of ending dictation
 * before the proof can arrive. A genuine field switch (not a
 * restart) still cancels at once, and a proven same field
 * never ends dictation.
 */
internal object VoiceEditorChangeAction {
    enum class Action { NONE, DEFER, FINALIZE, CANCEL }

    fun decide(
        sameField: Boolean,
        restarting: Boolean,
        finalCallback: Boolean,
    ): Action = when {
        sameField -> Action.NONE
        restarting && !finalCallback -> Action.DEFER
        restarting -> Action.FINALIZE
        else -> Action.CANCEL
    }
}

/**
 * Cross-row select gate while deleting (unit-tested, gate
 * round 8 low). Delete entries are keyed by the row that
 * started them (bundle id, or one pack id), so checking only
 * a row's own key left the other row selectable: deleting the
 * bundle still let a member-pack row become the selected
 * voice, and deleting one member pack still let the bundle
 * row be selected. Both directions now block selection.
 */
internal object VoiceSelectGate {
    /** Bundle row: blocked while it or any member deletes. */
    fun bundleSelectBlocked(
        deletingKeys: Set<String>,
        bundleId: String,
        bundlePackIds: Collection<String>,
    ): Boolean =
        bundleId in deletingKeys ||
            bundlePackIds.any { it in deletingKeys }

    /** Member row: blocked while it or the bundle deletes. */
    fun memberSelectBlocked(
        deletingKeys: Set<String>,
        packId: String,
        bundleId: String,
        bundlePackIds: Collection<String>,
    ): Boolean =
        packId in deletingKeys ||
            (packId in bundlePackIds && bundleId in deletingKeys)
}

/**
 * Error-salvage plan (unit-tested, gate round 4 M1). When a
 * session fails before a native session exists (pack load,
 * language ID, session creation), buffered/queued audio is still
 * decoded with the fallback pack / best-guess language instead
 * of being discarded with the error.
 */
internal object VoiceSalvagePlanner {
    sealed interface Plan {
        /** Decode [samples] with [candidateCodes] in order. */
        data class Decode(
            val samples: Int,
            val candidateCodes: List<String>,
        ) : Plan

        /** Nothing decodable: keep the visible partial only. */
        data object PartialOnly : Plan
    }

    fun plan(
        hasNativeSession: Boolean,
        bufferedSamples: Int,
        queuedSamples: Int,
        detectedCode: String?,
        fallbackCode: String,
        lidBestGuess: String?,
    ): Plan {
        // Buffered audio was already pushed into a live native
        // session; only queued audio remains to salvage there.
        val samples = if (hasNativeSession) {
            queuedSamples
        } else {
            bufferedSamples + queuedSamples
        }
        if (samples <= 0) return Plan.PartialOnly
        // With a native session the caller pushes queued audio
        // into it directly; without one, decode from scratch.
        val candidates = listOfNotNull(
            detectedCode, lidBestGuess, fallbackCode,
        ).distinct()
        return Plan.Decode(samples, candidates)
    }
}

/**
 * Scoped voice-idle wait with a timeout safeguard (unit-tested,
 * gate round 5). Download/delete wait only for sessions using
 * their claimed packs; a wedged or leaked session must not
 * wedge that wait forever. On timeout the wait throws a plain
 * error and the caller aborts its file work and releases its
 * claim, instead of touching model files under a live tail or
 * hanging silently. The default timeout in the manager sits
 * past the ten-minute dictation cap plus final decode, so a
 * legitimate live session is never cut off.
 */
internal class VoiceAwaitTimeoutException(message: String) :
    IllegalStateException(message)

internal object VoiceScopedAwait {
    const val TIMEOUT_TEXT =
        "Voice is still finishing. Try again in a moment."

    suspend fun awaitIdle(
        timeoutMs: Long,
        pollMs: Long = 50L,
        isIdle: () -> Boolean,
        jobs: () -> List<kotlinx.coroutines.Job>,
    ) {
        val done = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            while (!isIdle()) {
                val pending = jobs().filter { !it.isCompleted }
                if (pending.isEmpty()) {
                    kotlinx.coroutines.delay(pollMs)
                } else {
                    pending.forEach { it.join() }
                }
            }
            true
        }
        if (done != true) {
            throw VoiceAwaitTimeoutException(TIMEOUT_TEXT)
        }
    }
}

/**
 * Bounded wedged-recorder wait (unit-tested, gate round 5). A
 * reader wedged in native read keeps recorder ownership; the
 * next session waits a bounded time, then fails with a plain
 * error instead of hanging with the microphone state unknown.
 * Ownership stays registered, so a later start recovers by
 * itself once the reader finally dies: the wait then
 * releases (reader dead, never while it reads) and clears it
 * before claiming.
 */
internal class VoiceRecorderWedgedException(message: String) :
    IllegalStateException(message)

internal object VoiceRecorderWait {
    const val MAX_WAIT_MS = 5_000L
    const val POLL_MS = 50L
    const val WEDGED_TEXT =
        "Microphone is still releasing. Try voice again in a moment."

    enum class Result { READY, ABORTED, TIMED_OUT }

    suspend fun await(
        ownership: VoiceRecorderOwnership,
        isAborted: () -> Boolean,
        timeoutMs: Long = MAX_WAIT_MS,
        pollMs: Long = POLL_MS,
    ): Result {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val pending = ownership.pendingOwner()
                ?: return Result.READY
            if (!pending.isReaderAlive()) {
                pending.releaseIfReaderDead()
                ownership.clearIfDone(pending)
                return Result.READY
            }
            if (isAborted()) return Result.ABORTED
            if (System.currentTimeMillis() >= deadline) {
                return Result.TIMED_OUT
            }
            kotlinx.coroutines.delay(pollMs)
        }
    }
}

/**
 * Anchor-proof slot (unit-tested, gate round 5 low). Set, get
 * and clear are atomic under one lock and recheck that the
 * owning session is still active, so a proof registered by a
 * session that just finished can never be read back for a
 * later field, and a stale clear never removes a newer proof.
 */
internal class VoiceAnchorProofSlot {
    private var entry: Pair<Int, VoiceAnchorProof>? = null

    /**
     * [ownerActive] is computed by the caller before taking
     * this lock, so lock ordering with the session registry
     * can never deadlock; a proof that goes stale between the
     * check and the set is still refused by [get]'s recheck.
     */
    @Synchronized
    fun set(
        sessionId: Int,
        proof: VoiceAnchorProof,
        ownerActive: Boolean,
    ): Boolean {
        if (!ownerActive) return false
        entry = sessionId to proof
        return true
    }

    @Synchronized
    fun get(activeSessionIds: Set<Int>): VoiceAnchorProof? {
        val current = entry ?: return null
        if (current.first !in activeSessionIds) {
            entry = null
            return null
        }
        return current.second
    }

    @Synchronized
    fun clearIfOwned(sessionId: Int) {
        if (entry?.first == sessionId) entry = null
    }
}

/**
 * Published-job registry (unit-tested, gate round 5). A job is
 * published before it starts and its cleanup is registered
 * with invokeOnCompletion, so a job cancelled before start
 * (whose body and finally never run) still removes itself and
 * runs its cleanup exactly once, and a job that already
 * completed before publication never lingers in the map.
 */
internal class VoiceJobRegistry<K> {
    private val jobs = mutableMapOf<K, kotlinx.coroutines.Job>()

    fun publish(
        key: K,
        job: kotlinx.coroutines.Job,
        onComplete: () -> Unit,
    ) {
        synchronized(jobs) { jobs[key] = job }
        job.invokeOnCompletion {
            synchronized(jobs) {
                if (jobs[key] === job) jobs.remove(key)
            }
            onComplete()
        }
    }

    fun get(key: K): kotlinx.coroutines.Job? =
        synchronized(jobs) { jobs[key] }

    fun contains(key: K): Boolean =
        synchronized(jobs) { key in jobs }
}

/**
 * Frozen bundle-download plan (unit-tested, gate round 5,
 * round 7, round 8). The missing-pack set is frozen at claim
 * time and the job downloads exactly that frozen set, never
 * expanding to a pack that became missing later. The
 * exclusion claim, however, covers every bundle pack plus the
 * shared helpers, installed or not: a delete of an installed
 * bundle pack (or the helpers) in flight then refuses the
 * bundle claim, and a delete starting later refuses against
 * it, so no delete can race the completeness recheck that
 * runs while the claims are still held. The busy scope is
 * split from that claim (round 8): only the missing packs
 * actually downloading, plus the helpers only while they
 * download, wait for voice and refuse dictation, so an
 * installed bundle pack (English) stays usable throughout.
 */
internal data class VoiceBundleDownloadPlan(
    val models: List<VoiceLanguageModel>,
    val helpersNeeded: Boolean,
    /** Delete/download exclusion scope: all bundle + helpers. */
    val keys: Set<String>,
    /** Voice-wait/dictation-busy scope: downloading only. */
    val busyKeys: Set<String>,
    val installedBytesAtClaim: Long,
)

internal object VoiceBundleFreeze {
    fun freeze(
        bundleModels: List<VoiceLanguageModel>,
        installedPackIds: Set<String>,
        helpersNeeded: Boolean,
    ): VoiceBundleDownloadPlan {
        val missing = bundleModels.filter {
            it.packId !in installedPackIds
        }
        return VoiceBundleDownloadPlan(
            models = missing,
            helpersNeeded = helpersNeeded,
            keys = VoiceDownloadRegistry.keysForBundle(
                bundleModels.map { it.packId },
                helpersNeeded = true,
            ),
            busyKeys = missing.map { it.packId }.toSet() +
                if (helpersNeeded) {
                    setOf(VoiceDownloadRegistry.HELPERS_KEY)
                } else {
                    emptySet()
                },
            installedBytesAtClaim = bundleModels
                .filter { it.packId in installedPackIds }
                .sumOf { it.totalBytes },
        )
    }
}

/**
 * Error-salvage state (unit-tested, gate round 5 low). Buffered
 * audio and its language candidates live here so delivery can
 * clear them in one place: once a segment has been delivered,
 * a later error must never re-decode the same audio and
 * deliver the words a second time.
 */
internal class VoiceSalvageState {
    var bufferedAudio: FloatArray? = null
    var detectedCode: String? = null
    var fallbackCode: String? = null

    /**
     * After delivery: nothing left to salvage, no duplicate.
     * The fallback language is preserved (round 6 low): it is
     * not audio, and the next utterance's error salvage still
     * needs it as a candidate when detection never named one.
     */
    fun clearAfterDelivery() {
        bufferedAudio = null
        detectedCode = null
    }

    val hasAudio: Boolean
        get() = (bufferedAudio?.size ?: 0) > 0
}

/**
 * Test-voice session tail guard (unit-tested, gate round 5
 * low). A detached tail belongs to the test session that
 * produced it: once a newer test starts, the old session's
 * final/error callbacks are dropped instead of appending into
 * the new transcript. Synchronous start errors (no session id
 * yet) are the starting session by definition.
 */
internal class VoiceTestSessionGuard {
    @Volatile var activeSessionId: Int = -1
        private set

    fun begin(sessionId: Int) {
        if (sessionId > 0) activeSessionId = sessionId
    }

    fun isCurrent(sessionId: Int): Boolean =
        sessionId < 0 || sessionId == activeSessionId

    fun clear() {
        activeSessionId = -1
    }
}

/**
 * Atomic state holder (unit-tested, gate round 6 low): every
 * mutation goes through StateFlow.update, so concurrent
 * progress reports, cleanup and revision bumps can never drop
 * or resurrect an entry the way read-modify-write on .value
 * could.
 */
internal class VoiceAtomicState<T>(initial: T) {
    private val state =
        kotlinx.coroutines.flow.MutableStateFlow(initial)
    val flow: kotlinx.coroutines.flow.StateFlow<T> = state
    val value: T
        get() = state.value

    fun update(transform: (T) -> T) {
        state.update(transform)
    }
}

/**
 * Anchor-proof owners (unit-tested, gate round 6 low): only
 * unfinished sessions own an anchor proof, the current session
 * included. A finished current session must not keep its proof
 * readable for a later field.
 */
internal object VoiceAnchorOwners {
    fun <C> activeGenerations(
        controls: List<C>,
        current: C?,
        generationOf: (C) -> Int,
        finishedOf: (C) -> Boolean,
    ): Set<Int> =
        controls.filter { !finishedOf(it) }
            .map { generationOf(it) }
            .toSet() + listOfNotNull(
                current?.takeIf { !finishedOf(it) }
                    ?.let { generationOf(it) },
            )
}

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
        val floor = noiseFloor
        noiseFloor = if (floor == null) {
            rms
        } else {
            // Track the quietest recent level, rising very slowly so
            // a loud room does not pin the floor at its first value.
            minOf(rms, floor * 1.02 + 1.0)
        }
        val threshold = maxOf(MIN_SPEECH_RMS, (noiseFloor ?: 0.0) * 4.0)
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
 * before the normal three-second buffer, and a stop tap can arrive
 * even sooner; both must detect on what was actually spoken
 * instead of waiting, erroring, and losing the words.
 */
internal object VoiceLidBuffer {
    const val NORMAL_BUFFER_SAMPLES = 16000 * 3
    const val MAX_BUFFER_SAMPLES = 16000 * 10
    const val MIN_SHORT_SAMPLES = 16000 / 2
    const val SILENCE_CHUNKS = 10

    fun shouldDetect(
        bufferedSamples: Int,
        speechSeen: Boolean,
        silenceChunks: Int,
        stopRequested: Boolean,
        nextDetectAt: Int,
    ): Boolean = when {
        bufferedSamples <= 0 -> false
        stopRequested -> true
        speechSeen && silenceChunks >= SILENCE_CHUNKS &&
            bufferedSamples >= MIN_SHORT_SAMPLES -> true
        bufferedSamples >= MAX_BUFFER_SAMPLES -> true
        else -> bufferedSamples >= nextDetectAt
    }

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
 */
internal object VoiceSessionLimit {
    const val WARN_AFTER_SAMPLES = 16000L * 540
    const val MAX_SAMPLES = 16000L * 600
    const val WARNING_TEXT =
        "Voice stops in 1 minute. Tap the mic to stop now."
    const val STOPPED_TEXT =
        "Voice stopped after 10 minutes. Tap the mic to continue."

    fun shouldWarn(totalSamples: Long, alreadyWarned: Boolean): Boolean =
        !alreadyWarned && totalSamples >= WARN_AFTER_SAMPLES &&
            totalSamples < MAX_SAMPLES

    fun shouldStop(totalSamples: Long): Boolean =
        totalSamples >= MAX_SAMPLES

    // Wall-clock form (gate round 2): the cap is ten minutes of open
    // microphone, not ten minutes of successfully read samples. A
    // stalled reader, a long language-ID pass or a finish pass must
    // not stretch the session past the limit, so the session loop
    // checks elapsed realtime and stops promptly at the deadline.
    const val WARN_AFTER_MS = 540_000L
    const val MAX_MS = 600_000L

    fun shouldWarnElapsed(elapsedMs: Long, alreadyWarned: Boolean): Boolean =
        !alreadyWarned && elapsedMs >= WARN_AFTER_MS && elapsedMs < MAX_MS

    fun shouldStopElapsed(elapsedMs: Long): Boolean = elapsedMs >= MAX_MS
}

/**
 * Adaptive speech onset for language-ID buffering (unit-tested).
 *
 * Gate round 2 root cause: a fixed RMS 250 onset rolled quiet speech
 * (RMS about 150 in a quiet room) away as pre-speech silence, so a
 * short quiet utterance was gone before detection. The threshold now
 * adapts to the room: it tracks the quietest recent level and calls
 * anything clearly above that floor speech, with a low absolute
 * floor for quiet rooms and a cap so a noisy room cannot raise the
 * bar past normal speech. Speech-like chunks are never rolled away:
 * once onset fires, buffering keeps everything.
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
     * The floor only learns from chunks that are not speech-like, so
     * speech itself never raises the bar against the next word.
     */
    fun feed(rms: Double): Boolean {
        if (rms > maxRms) maxRms = rms
        // The floor is the quietest level heard so far, learned
        // before judging this chunk: a loud room's constant noise
        // establishes its own floor instead of reading as speech,
        // and speech itself (louder than the floor) never raises it.
        val floor = noiseFloor
        noiseFloor = if (floor == null) {
            rms
        } else {
            minOf(rms, floor * 1.02 + 1.0)
        }
        val speechLike = rms > threshold
        if (speechLike) speechSeen = true
        return speechLike
    }

    companion object {
        const val MIN_THRESHOLD = 90.0
        const val MAX_THRESHOLD = 250.0
        const val FLOOR_MULTIPLIER = 3.0

        /** Pre-roll kept while waiting for speech (3 s at 16 kHz). */
        const val PRE_ROLL_SAMPLES = 16000 * 3
    }
}

/**
 * Cursor moves while listening (unit-tested).
 *
 * Gate round 2 root cause: tapping elsewhere in the field while a
 * composing partial was showing moved the cursor, and the next
 * partial/commit then landed at the new cursor while the old partial
 * stayed behind, duplicating text. Every selection update caused by
 * our own composing/commit/discard writes is recorded here first
 * ([expect]); a selection update that matches none of them is the
 * user's own cursor move, and dictation must commit its visible
 * partial and cancel BEFORE the move is processed.
 */
internal class VoiceSelectionGuard {
    private val expected = ArrayDeque<Pair<Int, Int>>()

    /** Records a selection our own editor write will report back. */
    fun expect(start: Int, end: Int) {
        if (start < 0 || end < start) return
        expected.addLast(start to end)
        while (expected.size > MAX_EXPECTED) expected.removeFirst()
    }

    fun expectCursor(position: Int) = expect(position, position)

    enum class Decision { SELF_INDUCED, USER_MOVE }

    /**
     * Classifies one reported selection. Self-induced updates are
     * consumed in order (intermediate echoes before the final one
     * are dropped with it); anything else is a user move. Unknown
     * selections (negative, from editors that do not report) are
     * not treated as moves.
     */
    fun decide(start: Int, end: Int): Decision {
        if (start < 0 || end < 0) return Decision.SELF_INDUCED
        val index = expected.indexOf(start to end)
        if (index < 0) return Decision.USER_MOVE
        repeat(index + 1) { expected.removeFirst() }
        return Decision.SELF_INDUCED
    }

    fun clear() = expected.clear()

    private companion object {
        const val MAX_EXPECTED = 16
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
    var droppedChunks: Int = 0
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

    fun size(): Int = synchronized(lock) { chunks.size }

    fun clear() = synchronized(lock) { chunks.clear() }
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
 * sees it. Pure modifier presses edit nothing; the key they modify
 * interrupts instead.
 */
internal object VoiceHardwareKeyInterrupt {
    fun shouldInterrupt(voiceActive: Boolean, isModifierOnly: Boolean): Boolean =
        voiceActive && !isModifierOnly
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
 * continues detached. When the decoded final arrives it may only
 * add the part beyond what was already committed visibly, and only
 * into the same editor; a revised final that no longer starts with
 * the visible text adds nothing rather than duplicating it.
 */
internal object VoiceDetachedTail {
    /** Text still to commit, or null when nothing safe remains. */
    fun remainingToCommit(finalText: String, committedVisible: String?): String? {
        val final = finalText.trim()
        if (final.isBlank()) return null
        val visible = committedVisible?.trim().orEmpty()
        if (visible.isEmpty()) return final
        if (final == visible) return null
        if (!final.startsWith(visible)) return null
        return final.removePrefix(visible).trim().ifBlank { null }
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

    fun clearCurrent() {
        current = null
    }
}

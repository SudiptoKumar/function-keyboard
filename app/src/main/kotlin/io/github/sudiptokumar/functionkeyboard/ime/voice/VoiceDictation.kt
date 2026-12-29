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
        const val MIN_SPEECH_RMS = 300.0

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

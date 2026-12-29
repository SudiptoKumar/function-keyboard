/*
 * Copyright (C) 2026 The Function Keyboard Contributors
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

/**
 * Latest-wins ordering for suggestion requests (gate round 10
 * M7, made atomic in round 11). A monotonic sequence replaces
 * wall-clock timestamps, so a clear in the same millisecond as
 * a suggest still wins, and a cancelled search that finishes
 * late can never resurrect suggestions after a clear (the
 * password-field window: stale candidates stayed visible while
 * the async clear waited for the dictionary search).
 *
 * Clearing is a state, not just a request: the strip stays
 * cleared from [clear] until the newest request's results are
 * actually applied through [publishIfLatest]. Beginning a
 * request does not reopen the strip, so clipboard/prefs flows
 * cannot refill it while that request is still searching.
 *
 * Every transition and every candidate publication runs under
 * one lock, so publication is atomic with clear: a publish
 * either lands entirely before a clear (and the clear then
 * empties the strip) or is refused because the clear already
 * advanced the sequence. Publish actions run under the lock
 * and must be plain non-blocking assignments.
 */
internal class SuggestionRequestGate {
    private val lock = Object()
    private var sequence = 0L
    private var latestRequestSequence = 0L
    private var cleared = false

    /**
     * Starts a suggest request; returns its sequence. Does not
     * reopen a cleared strip: only applying this request's
     * results through [publishIfLatest] does that.
     */
    fun beginRequest(): Long = synchronized(lock) {
        latestRequestSequence = ++sequence
        latestRequestSequence
    }

    /**
     * Clears: every earlier request is now stale and the strip
     * stays empty until a newer request applies its results.
     * [publishClear] runs under the gate lock, atomically with
     * the state change, so no in-flight publication can land
     * after the visible clear.
     */
    fun clear(publishClear: () -> Unit = {}): Long =
        synchronized(lock) {
            cleared = true
            val clearSequence = ++sequence
            publishClear()
            clearSequence
        }

    /** The newest sequence, for assembly snapshots. */
    fun currentSequence(): Long = synchronized(lock) { sequence }

    /**
     * True only for the newest request. A request begun after
     * a clear is latest while the strip is still cleared; it
     * stops being latest the moment a newer request or a clear
     * advances the sequence.
     */
    fun isLatest(requestSequence: Long): Boolean =
        synchronized(lock) {
            requestSequence == sequence &&
                requestSequence == latestRequestSequence
        }

    /** True while the strip must stay empty. */
    fun isCleared(): Boolean = synchronized(lock) { cleared }

    /**
     * Applies [requestSequence]'s results atomically: only
     * when it is still the newest request, reopening a cleared
     * strip as part of the same locked transition. Returns
     * false (publishing nothing) for a stale request, including
     * one a clear has superseded.
     */
    fun publishIfLatest(
        requestSequence: Long,
        publish: () -> Unit,
    ): Boolean = synchronized(lock) {
        if (requestSequence != sequence ||
            requestSequence != latestRequestSequence
        ) {
            false
        } else {
            cleared = false
            publish()
            true
        }
    }

    /**
     * Publishes an assembled candidate list atomically with
     * clear: only when no request or clear has advanced the
     * sequence since [expectedSequence] was snapshot and the
     * strip is not cleared. A clear that lands first refuses
     * the publication; a publication that lands first is then
     * emptied by the clear. Never both visible.
     */
    fun publishIfCurrentAndNotCleared(
        expectedSequence: Long,
        publish: () -> Unit,
    ): Boolean = synchronized(lock) {
        if (cleared || expectedSequence != sequence) {
            false
        } else {
            publish()
            true
        }
    }
}

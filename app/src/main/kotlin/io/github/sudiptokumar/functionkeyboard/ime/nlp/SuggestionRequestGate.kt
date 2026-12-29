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

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Latest-wins ordering for suggestion requests (gate round 10
 * M7, unit-tested). A monotonic sequence replaces wall-clock
 * timestamps, so a clear in the same millisecond as a suggest
 * still wins, and a cancelled search that finishes late can
 * never resurrect suggestions after a clear (the password-field
 * window: stale candidates stayed visible while the async clear
 * waited for the dictionary search). Clearing is a state, not
 * just a request: candidate assembly stays empty until the
 * next suggest request, so clipboard/prefs flows cannot refill
 * a cleared strip either.
 */
internal class SuggestionRequestGate {
    private val sequence = AtomicLong(0)
    private val cleared = AtomicBoolean(false)

    /** Starts a suggest request; returns its sequence. */
    fun beginRequest(): Long {
        cleared.set(false)
        return sequence.incrementAndGet()
    }

    /** Clears: every earlier request is now stale. */
    fun clear(): Long {
        cleared.set(true)
        return sequence.incrementAndGet()
    }

    /** True only for the newest request, and never after clear. */
    fun isLatest(requestSequence: Long): Boolean =
        !cleared.get() && requestSequence == sequence.get()

    /** True while the strip must stay empty. */
    fun isCleared(): Boolean = cleared.get()
}

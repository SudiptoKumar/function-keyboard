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

package io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction

import kotlin.math.abs

/**
 * Karn v1.2.3: "Space bar move for move cursor like board by default and
 * in setting add turn on for language update for hold. By default move
 * cursor."
 *
 * What holding/sliding on the space bar does (Gestures setting
 * "Spacebar hold"):
 * - [MOVE_CURSOR] (default): slide left/right on the space bar to move
 *   the text cursor character by character, Gboard-style. Holding still
 *   without sliding still runs the configured space bar long-press
 *   action.
 * - [CHANGE_LANGUAGE]: holding the space bar switches to the next
 *   language; slide-to-move-cursor is disabled in this mode.
 */
enum class SpaceBarHoldMode {
    MOVE_CURSOR,
    CHANGE_LANGUAGE,
}

/**
 * Pure slide-to-cursor math so it can be unit tested without Android.
 *
 * The finger must first travel [activationPx] before the slide counts
 * (so taps and hold-still long presses are untouched); after that, every
 * additional [stepPx] of horizontal travel is one character step.
 * Returns the signed total steps for a horizontal displacement [dxPx]
 * from the down position (negative = cursor left).
 */
object SpaceBarSlide {
    fun totalSteps(dxPx: Float, activationPx: Float, stepPx: Float): Int {
        val travel = abs(dxPx) - activationPx
        if (travel <= 0f || stepPx <= 0f) return 0
        val steps = (travel / stepPx).toInt() + 1
        return if (dxPx < 0f) -steps else steps
    }

    /** True once the slide has travelled far enough to own the touch. */
    fun isActive(dxPx: Float, dyPx: Float, activationPx: Float): Boolean {
        return abs(dxPx) >= activationPx && abs(dxPx) >= abs(dyPx)
    }
}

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
import kotlin.math.roundToInt

/**
 * Pure step math for selection-delete (hold backspace, slide, release).
 * Negative steps select text before the anchor, positive after it.
 */
object SelectionDelete {
    const val HOLD_MS = 200L

    fun isActive(dxPx: Float, heldMs: Long, activationPx: Float): Boolean =
        heldMs >= HOLD_MS && abs(dxPx) >= activationPx

    fun steps(dxPx: Float, activationPx: Float, stepPx: Float): Int {
        if (abs(dxPx) < activationPx || stepPx <= 0f) return 0
        val extra = ((abs(dxPx) - activationPx) / stepPx).roundToInt()
        val magnitude = 1 + extra
        return if (dxPx < 0) -magnitude else magnitude
    }
}

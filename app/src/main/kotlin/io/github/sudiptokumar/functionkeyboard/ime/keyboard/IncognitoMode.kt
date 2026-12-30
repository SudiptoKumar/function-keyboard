/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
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

package io.github.sudiptokumar.functionkeyboard.ime.keyboard

enum class IncognitoMode {
    FORCE_OFF,
    FORCE_ON,
    DYNAMIC_ON_OFF;
}

/**
 * Effective incognito state (v1.5.4 safety fix, unit-tested).
 * An editor that asks for no personalized learning
 * (IME_FLAG_NO_PERSONALIZED_LEARNING) always wins: a user setting
 * of FORCE_OFF must never silently defeat that request and start
 * learning words or capturing clipboard history in a field that
 * asked for privacy.
 */
object IncognitoResolver {
    fun isIncognito(
        mode: IncognitoMode,
        editorNoPersonalizedLearning: Boolean,
        dynamicForced: Boolean,
    ): Boolean = editorNoPersonalizedLearning || when (mode) {
        IncognitoMode.FORCE_OFF -> false
        IncognitoMode.FORCE_ON -> true
        IncognitoMode.DYNAMIC_ON_OFF -> dynamicForced
    }
}

/** Result of tapping the incognito toggle (gate fix). */
data class IncognitoToggleResult(
    val nowIncognito: Boolean,
    /** False in a no-learning field: nothing is persisted. */
    val persist: Boolean,
)

fun IncognitoResolver.toggle(
    editorNoPersonalizedLearning: Boolean,
    currentlyIncognito: Boolean,
): IncognitoToggleResult =
    if (editorNoPersonalizedLearning) {
        // The editor asked for no learning: incognito stays on
        // for this field only. Persisting it would silently turn
        // incognito on for every later field (gate finding).
        IncognitoToggleResult(nowIncognito = true, persist = false)
    } else {
        IncognitoToggleResult(
            nowIncognito = !currentlyIncognito,
            persist = true,
        )
    }

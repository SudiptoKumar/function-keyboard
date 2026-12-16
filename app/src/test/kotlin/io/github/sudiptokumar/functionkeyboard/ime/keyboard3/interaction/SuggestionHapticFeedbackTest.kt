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

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.k3lp.lib.text.K3StringOrDescriptor

/**
 * Karn v1.2.0: "when from suggested text click haptic feedback not happen".
 * Suggestion strip taps now call
 * [InteractionController.performFeedback] with [InteractionKind.KeyPress],
 * exactly like a normal key press. This proves the shared gate: haptic
 * fires when the key-press haptic setting is on, and stays silent when
 * it is off (the emulator cannot feel vibration, so this code-path test
 * plus Karn's phone retest are the proof).
 */
class SuggestionHapticFeedbackTest : FunSpec({

    class RecordingController(
        options: InteractionFeedbackOptions,
    ) : InteractionController {
        override val activeSystemTimingOptions: StateFlow<InteractionTimingOptions> =
            MutableStateFlow(InteractionTimingOptions.Default)
        override val activeTimingOptions: StateFlow<InteractionTimingOptions> =
            MutableStateFlow(InteractionTimingOptions.Default)
        override val activeFeedbackOptions: StateFlow<InteractionFeedbackOptions> =
            MutableStateFlow(options)

        val hapticKinds = mutableListOf<InteractionKind>()
        val audioKinds = mutableListOf<InteractionKind>()

        override fun performAudioFeedback(kind: InteractionKind, output: K3StringOrDescriptor?) {
            audioKinds.add(kind)
        }

        override fun performHapticFeedback(kind: InteractionKind, output: K3StringOrDescriptor?) {
            hapticKinds.add(kind)
        }

        override suspend fun showToast(
            text: String,
            type: InteractionController.ToastType,
        ): InteractionController.ToastHandle = object : InteractionController.ToastHandle {
            override suspend fun hide() = Unit
        }
    }

    test("suggestion tap haptic fires when key-press haptic is on") {
        val controller = RecordingController(
            buildInteractionFeedbackOptions {
                enableHapticFeedback(InteractionKind.KeyPress)
                enableHapticFeedback(InteractionKind.LongPress)
            },
        )
        // What CandidateItem now does on finger down / long-press removal.
        controller.performFeedback(InteractionKind.KeyPress)
        controller.performFeedback(InteractionKind.LongPress)
        controller.hapticKinds shouldBe listOf(
            InteractionKind.KeyPress,
            InteractionKind.LongPress,
        )
        // Sound stays off unless separately enabled (Karn default).
        controller.audioKinds shouldBe emptyList()
    }

    test("suggestion tap stays silent when haptic is off") {
        val controller = RecordingController(InteractionFeedbackOptions.Fallback)
        controller.performFeedback(InteractionKind.KeyPress)
        controller.hapticKinds shouldBe emptyList()
        controller.audioKinds shouldBe emptyList()
    }
})

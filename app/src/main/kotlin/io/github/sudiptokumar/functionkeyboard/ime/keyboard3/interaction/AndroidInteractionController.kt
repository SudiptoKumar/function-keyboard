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

import android.content.Context
import android.media.AudioManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import android.view.ViewConfiguration
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceModel
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeActions
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction.InteractionController.ToastHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import io.github.sudiptokumar.functionkeyboard.lib.android.AndroidVersion
import io.github.sudiptokumar.functionkeyboard.lib.android.systemServiceOrNull
import io.github.sudiptokumar.functionkeyboard.lib.android.systemVibratorOrNull
import org.k3lp.lib.text.K3StringOrDescriptor
import java.lang.ref.WeakReference
import kotlin.time.Duration.Companion.milliseconds

private class AndroidInteractionController(
    val context: WeakReference<Context>,
    val composeView: WeakReference<View>,
    val audioManager: WeakReference<AudioManager>,
    val vibrator: WeakReference<Vibrator>,
    scope: CoroutineScope,
    prefs: FlorisPreferenceModel,
    systemTimingOptionsFlow: StateFlow<InteractionTimingOptions>,
) : InteractionController {
    override val activeSystemTimingOptions: StateFlow<InteractionTimingOptions> = systemTimingOptionsFlow

    override val activeTimingOptions = combine(
        activeSystemTimingOptions,
        prefs.keyboard.longPressTimeoutUseSystem.asFlow(),
        prefs.keyboard.longPressTimeout.asFlow(),
        prefs.keyboard.multiTapTimeoutUseSystem.asFlow(),
        prefs.keyboard.multiTapTimeout.asFlow(),
    ) { system, longPressTimeoutUseSystem, longPressTimeout, multiTapTimeOutUseSystem, multiTapTimeout ->
        InteractionTimingOptions(
            keyRepeatTimeout = system.keyRepeatTimeout,
            keyRepeatDelay = system.keyRepeatDelay,
            longPressTimeout = when {
                longPressTimeoutUseSystem -> system.longPressTimeout
                else -> longPressTimeout.milliseconds
            },
            multiTapTimeout = when {
                multiTapTimeOutUseSystem -> system.multiTapTimeout
                else -> multiTapTimeout.milliseconds
            },
            multiPressTimeout = system.multiPressTimeout,
            doubleTapTimeout = system.doubleTapTimeout,
        )
    }.stateIn(scope, SharingStarted.Eagerly, InteractionTimingOptions.Default)

    override val activeFeedbackOptions = combine<Any, InteractionFeedbackOptions>(
        // Audio
        prefs.inputFeedback.audioEnabled.asFlow(),
        prefs.inputFeedback.audioVolume.asFlow(),
        prefs.inputFeedback.audioFeatKeyPress.asFlow(),
        prefs.inputFeedback.audioFeatKeyPress.asFlow(), // TODO should be release
        prefs.inputFeedback.audioFeatKeyRepeatedAction.asFlow(),
        prefs.inputFeedback.audioFeatKeyLongPress.asFlow(),
        prefs.inputFeedback.audioFeatGestureSwipe.asFlow(),
        prefs.inputFeedback.audioFeatGestureMovingSwipe.asFlow(),
        // Haptic
        prefs.inputFeedback.hapticEnabled.asFlow(),
        prefs.inputFeedback.hapticFeatKeyPress.asFlow(),
        prefs.inputFeedback.hapticFeatKeyPress.asFlow(), // TODO should be release
        prefs.inputFeedback.hapticFeatKeyRepeatedAction.asFlow(),
        prefs.inputFeedback.hapticFeatKeyLongPress.asFlow(),
        prefs.inputFeedback.hapticFeatGestureSwipe.asFlow(),
        prefs.inputFeedback.hapticFeatGestureMovingSwipe.asFlow(),
    ) { values ->
        val audioEnabled = values[0] as Boolean
        val audioVolume = values[1] as Int
        val audioKeyPress = values[2] as Boolean
        val audioKeyRelease = values[3] as Boolean
        val audioKeyRepeat = values[4] as Boolean
        val audioLongPress = values[5] as Boolean
        val audioGestureSwipe = values[6] as Boolean
        val audioTextHandleMove = values[7] as Boolean
        val hapticEnabled = values[8] as Boolean
        val hapticKeyPress = values[9] as Boolean
        val hapticKeyRelease = values[10] as Boolean
        val hapticKeyRepeat = values[11] as Boolean
        val hapticLongPress = values[12] as Boolean
        val hapticGestureSwipe = values[13] as Boolean
        val hapticTextHandleMove = values[14] as Boolean

        buildInteractionFeedbackOptions {
            if (audioEnabled) {
                setAudioVolume(audioVolume)
                if (audioKeyPress) enableAudioFeedback(InteractionKind.KeyPress)
                if (audioKeyRelease) enableAudioFeedback(InteractionKind.KeyRelease)
                if (audioKeyRepeat) enableAudioFeedback(InteractionKind.KeyRepeat)
                if (audioLongPress) enableAudioFeedback(InteractionKind.LongPress)
                if (audioGestureSwipe) enableAudioFeedback(InteractionKind.GestureSwipe)
                if (audioTextHandleMove) enableAudioFeedback(InteractionKind.TextHandleMove)
            }
            if (hapticEnabled) {
                if (hapticKeyPress) enableHapticFeedback(InteractionKind.KeyPress)
                if (hapticKeyRelease) enableHapticFeedback(InteractionKind.KeyRelease)
                if (hapticKeyRepeat) enableHapticFeedback(InteractionKind.KeyRepeat)
                if (hapticLongPress) enableHapticFeedback(InteractionKind.LongPress)
                if (hapticGestureSwipe) enableHapticFeedback(InteractionKind.GestureSwipe)
                if (hapticTextHandleMove) enableHapticFeedback(InteractionKind.TextHandleMove)
            }
        }
    }.stateIn(scope, SharingStarted.Eagerly, InteractionFeedbackOptions.Fallback)

    override fun performAudioFeedback(kind: InteractionKind, output: K3StringOrDescriptor?) {
        val feedbackOptions = activeFeedbackOptions.value
        val composeView = composeView.get() ?: return
        if (!composeView.isSoundEffectsEnabled) return
        val audioManager = audioManager.get() ?: return
        val effect = when (output) {
            ImeActions.Backspace -> AudioManager.FX_KEYPRESS_DELETE
            ImeActions.Enter -> AudioManager.FX_KEYPRESS_RETURN
            InteractionTimingOptions.ASCII_SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
            else -> AudioManager.FX_KEYPRESS_STANDARD
        }
        val factor = when (kind) {
            InteractionKind.KeyPress -> 1.0
            InteractionKind.KeyRelease -> 0.7
            InteractionKind.KeyRepeat -> 0.4
            InteractionKind.LongPress -> 0.7
            InteractionKind.GestureSwipe -> 0.7
            InteractionKind.TextHandleMove -> 0.4
        }
        val volume = (feedbackOptions.getAudioVolume() * factor) / 100.0
        if (volume in 0.01..1.00) {
            audioManager.playSoundEffect(effect, volume.toFloat())
        }
    }

    override fun performHapticFeedback(kind: InteractionKind, output: K3StringOrDescriptor?) {
        // Karn v1.2.2 device report: suggestion tap haptic "not happen",
        // even though the candidate tap called the exact same
        // performFeedback(KeyPress) as letter keys. That path ended in
        // View.performHapticFeedback(KEYBOARD_PRESS), which OEM skins
        // (MIUI/HyperOS on Karn's POCO) gate behind system touch-haptic
        // settings and render far weaker than a real key tick, and the
        // isHapticFeedbackEnabled view flag could silently drop it.
        // Drive the Vibrator directly instead (VIBRATE permission is
        // already declared): identical strong tick for letter keys,
        // suggestion taps, quick actions and function keys, still
        // gated by the in-app haptic settings in performFeedback().
        val vibrator = vibrator.get() ?: return
        val effect = hapticEffectFor(kind) ?: return
        vibrator.vibrate(effect)
    }

    override suspend fun showToast(text: String, type: InteractionController.ToastType): ToastHandle {
        val context = context.get() ?: return ToastHandleImpl.NoToast
        val duration = when (type) {
            InteractionController.ToastType.SHORT -> Toast.LENGTH_SHORT
            InteractionController.ToastType.LONG -> Toast.LENGTH_LONG
        }
        return withContext(Dispatchers.Main.immediate) {
            val toast = Toast.makeText(context, text, duration)
            toast.show()
            ToastHandleImpl(toast)
        }
    }

    companion object {
        /**
         * Vibration for each interaction kind. KeyPress (letter keys AND
         * suggestion/quick-action taps) is a predefined EFFECT_CLICK on
         * API 29+, a 20 ms one-shot below that. Null = no vibration.
         */
        internal fun hapticEffectFor(kind: InteractionKind): VibrationEffect? {
            return when (kind) {
                InteractionKind.KeyPress -> predefinedOrOneShot(
                    VibrationEffect.EFFECT_CLICK, durationMs = 20,
                )
                InteractionKind.KeyRelease -> predefinedOrOneShot(
                    VibrationEffect.EFFECT_TICK, durationMs = 12,
                )
                InteractionKind.KeyRepeat -> predefinedOrOneShot(
                    VibrationEffect.EFFECT_TICK, durationMs = 10,
                )
                InteractionKind.LongPress -> predefinedOrOneShot(
                    VibrationEffect.EFFECT_HEAVY_CLICK, durationMs = 40,
                )
                InteractionKind.GestureSwipe -> null
                InteractionKind.TextHandleMove -> predefinedOrOneShot(
                    VibrationEffect.EFFECT_TICK, durationMs = 10,
                )
            }
        }

        private fun predefinedOrOneShot(effectId: Int, durationMs: Long): VibrationEffect {
            return if (AndroidVersion.ATLEAST_API29_Q) {
                VibrationEffect.createPredefined(effectId)
            } else {
                VibrationEffect.createOneShot(
                    durationMs, VibrationEffect.DEFAULT_AMPLITUDE,
                )
            }
        }
    }

    private class ToastHandleImpl(val toast: Toast?) : ToastHandle {
        override suspend fun hide() {
            toast?.cancel()
        }

        companion object {
            val NoToast = ToastHandleImpl(null)
        }
    }
}

@Composable
fun rememberAndroidInteractionController(
    prefs: FlorisPreferenceModel,
): InteractionController {
    val composeView = LocalView.current
    val context = LocalContext.current
    val audioManager = context.systemServiceOrNull(AudioManager::class)
    val scope = rememberCoroutineScope()

    val systemTimingOptionsFlow = MutableStateFlow(androidTimingOptions())
    LifecycleResumeEffect(Unit) {
        systemTimingOptionsFlow.value = androidTimingOptions()
        onPauseOrDispose { }
    }

    return remember {
        AndroidInteractionController(
            WeakReference(context),
            WeakReference(composeView),
            WeakReference(audioManager),
            WeakReference<Vibrator>(context.systemVibratorOrNull()),
            scope,
            prefs,
            systemTimingOptionsFlow.asStateFlow(),
        )
    }
}

private fun androidTimingOptions(): InteractionTimingOptions {
    return InteractionTimingOptions(
        keyRepeatTimeout = ViewConfiguration.getKeyRepeatTimeout().milliseconds,
        keyRepeatDelay = ViewConfiguration.getKeyRepeatDelay().milliseconds,
        longPressTimeout = ViewConfiguration.getLongPressTimeout().milliseconds,
        // no system constant available for multi tap timeout on Android
        multiTapTimeout = InteractionTimingOptions.Default.multiTapTimeout,
        multiPressTimeout = when {
            AndroidVersion.ATLEAST_API31_S -> ViewConfiguration.getMultiPressTimeout()
            else -> 300
        }.milliseconds,
        doubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().milliseconds,
    )
}

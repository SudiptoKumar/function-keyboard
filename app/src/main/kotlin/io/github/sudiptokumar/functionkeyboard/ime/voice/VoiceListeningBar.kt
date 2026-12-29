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

package io.github.sudiptokumar.functionkeyboard.ime.voice

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.sudiptokumar.functionkeyboard.ime.keyboard.FlorisImeSizing
import io.github.sudiptokumar.functionkeyboard.ime.theme.FlorisImeUi
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggIcon
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggIconButton
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggText

/**
 * Offline dictation bar. Replaces the Smartbar row content at the exact
 * same height while listening: pulsing dot, live partial text, language
 * name, stop button. Errors show plainly with a close button.
 */
@Composable
fun VoiceListeningBar(
    state: OfflineVoiceManager.State,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (state) {
            is OfflineVoiceManager.State.Loading -> {
                PulsingDot()
                SnyggText(
                    elementName = FlorisImeUi.SmartbarCandidateWordText.elementName,
                    text = "Loading voice…",
                    modifier = Modifier.weight(1f),
                )
                StopButton()
            }
            is OfflineVoiceManager.State.Listening -> {
                PulsingDot()
                val languageName = if (
                    state.languageId == VoiceCatalog.FEATURED_BUNDLE_ID
                ) {
                    "English · বাংলা · हिन्दी"
                } else {
                    VoiceCatalog.models
                        .firstOrNull { it.id == state.languageId }
                        ?.nativeName ?: ""
                }
                SnyggText(
                    elementName = FlorisImeUi.SmartbarCandidateWordText.elementName,
                    // Plain ten-minute warning replaces the partial
                    // in the bar; the partial itself stays composing
                    // in the field.
                    text = state.notice
                        ?: state.partialText.ifBlank {
                            "Listening… $languageName"
                        },
                    modifier = Modifier.weight(1f),
                )
                if (state.notice == null && languageName.isNotBlank() &&
                    state.partialText.isNotBlank()
                ) {
                    SnyggText(
                        elementName = FlorisImeUi.SmartbarCandidateWordText.elementName,
                        text = languageName,
                    )
                }
                StopButton()
            }
            is OfflineVoiceManager.State.Error -> {
                SnyggText(
                    elementName = FlorisImeUi.SmartbarCandidateWordText.elementName,
                    text = state.message,
                    modifier = Modifier.weight(1f),
                )
                SnyggIconButton(
                    elementName = FlorisImeUi.SmartbarSharedActionsToggle.elementName,
                    onClick = { OfflineVoiceManager.clearError() },
                    modifier = Modifier.size(FlorisImeSizing.smartbarHeight),
                ) {
                    SnyggIcon(imageVector = Icons.Default.Close)
                }
            }
            OfflineVoiceManager.State.Idle -> Unit
        }
    }
}

@Composable
private fun PulsingDot() {
    val transition = rememberInfiniteTransition(label = "voiceDot")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(600),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "voiceDotAlpha",
    )
    Box(
        modifier = Modifier
            .size(12.dp)
            .alpha(alpha)
            .clip(CircleShape)
            .background(Color(0xFFE53935))
            .clickable { OfflineVoiceManager.stop() },
    )
}

@Composable
private fun StopButton() {
    SnyggIconButton(
        elementName = FlorisImeUi.SmartbarSharedActionsToggle.elementName,
        onClick = { OfflineVoiceManager.stop() },
        modifier = Modifier.size(FlorisImeSizing.smartbarHeight),
    ) {
        SnyggIcon(imageVector = Icons.Default.Stop)
    }
}

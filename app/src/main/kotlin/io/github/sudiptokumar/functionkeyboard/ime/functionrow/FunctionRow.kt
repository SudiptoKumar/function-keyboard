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

package io.github.sudiptokumar.functionkeyboard.ime.functionrow

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.patrickgold.jetpref.datastore.model.collectAsState
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.ime.keyboard.FlorisImeSizing
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.LocalImeController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction.InteractionKind
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction.LocalInteractionController
import io.github.sudiptokumar.functionkeyboard.ime.smartbar.VerticalEnterTransition
import io.github.sudiptokumar.functionkeyboard.ime.smartbar.VerticalExitTransition
import io.github.sudiptokumar.functionkeyboard.ime.theme.FlorisImeUi
import io.github.sudiptokumar.functionkeyboard.ime.theme.ImeUiAttrs
import io.github.sudiptokumar.functionkeyboard.lib.snygg.SnyggSelector
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggBox
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggIcon
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggRow
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggText
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.rememberSnyggThemeQuery
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Width of a function row key. Regular keys share the same width and the
 * row height, so the row stays symmetrical; macro keys with a longer
 * label (e.g. "git status") grow just enough to fit their text.
 */
private fun functionKeyWidth(label: String) =
    maxOf(52, label.length * 8 + 20).dp

/**
 * The scrollable function row shown above the smartbar.
 *
 * Styling comes from the `function-row`, `function-row-key` and
 * `function-row-key-text` Snygg theme elements, including the
 * `modifierstate` attribute (`off`, `one_shot`, `locked`) on modifier
 * keys, so the row follows the active light/dark keyboard theme.
 */
@Composable
fun FunctionRow() {
    val prefs by FlorisPreferenceStore
    val imeController = LocalImeController.current
    val enabled by prefs.functionRow.enabled.collectAsState()
    val arrangement by prefs.functionRow.arrangement.collectAsState()
    val customMacros by prefs.functionRow.customMacros.collectAsState()
    val modifierStates by imeController.activeModifierStates.collectAsState()

    LaunchedEffect(enabled) {
        if (!enabled) {
            imeController.clearStickyModifiers()
        }
    }

    AnimatedVisibility(
        visible = enabled,
        enter = VerticalEnterTransition,
        exit = VerticalExitTransition,
    ) {
        SnyggRow(
            elementName = FlorisImeUi.FunctionRow.elementName,
            modifier = Modifier
                .fillMaxWidth()
                .height(FlorisImeSizing.smartbarHeight)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (key in arrangement.visibleKeys()) {
                FunctionRowKey(
                    identity = key.id,
                    label = key.label,
                    description = key.description,
                    isRepeatable = key.isRepeatable,
                    modifierState = key.modifier?.let { modifierStates.stateOf(it) }
                        ?: ModifierState.OFF,
                    arrowKey = key,
                    onDispatch = { imeController.onFunctionKeyTap(key) },
                    onModifierTap = key.modifier?.let { modifier ->
                        { doubleTapTimeoutMs: Long ->
                            imeController.onModifierKeyTap(modifier, doubleTapTimeoutMs)
                        }
                    },
                )
            }
            // Enabled custom macros follow the arranged keys (presets
            // included) in creation order.
            for (macro in customMacros.enabledMacros()) {
                FunctionRowKey(
                    // Content in the identity so editing a macro rebinds
                    // its tap handler instead of dispatching the old macro.
                    identity = "custom_macro_${macro.id}_${macro.hashCode()}",
                    label = macro.label,
                    description = macro.summaryText(),
                    isRepeatable = false,
                    modifierState = ModifierState.OFF,
                    arrowKey = null,
                    onDispatch = { imeController.onCustomMacroTap(macro) },
                    onModifierTap = null,
                )
            }
        }
    }
}

@Composable
private fun FunctionRowKey(
    identity: String,
    label: String,
    description: String,
    isRepeatable: Boolean,
    modifierState: ModifierState,
    arrowKey: FunctionKey?,
    onDispatch: () -> Unit,
    onModifierTap: ((doubleTapTimeoutMs: Long) -> Unit)?,
) {
    val interactionController = LocalInteractionController.current
    val scope = rememberCoroutineScope()
    val timingOptions by interactionController.activeTimingOptions.collectAsState()

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val attributes = remember(modifierState) {
        mapOf(ImeUiAttrs.FunctionModifierState.eq(modifierState))
    }
    val selector = if (isPressed) SnyggSelector.PRESSED else SnyggSelector.NONE
    val keyStyle = rememberSnyggThemeQuery(
        FlorisImeUi.FunctionRowKey.elementName,
        attributes = attributes,
        selector = selector,
    )

    fun dispatch() {
        if (onModifierTap != null) {
            onModifierTap(timingOptions.doubleTapTimeout.inWholeMilliseconds)
        } else {
            onDispatch()
        }
    }

    SnyggBox(
        elementName = FlorisImeUi.FunctionRowKey.elementName,
        attributes = attributes,
        selector = selector,
        modifier = Modifier
            .width(functionKeyWidth(label))
            .fillMaxHeight()
            .semantics {
                contentDescription = description
                role = Role.Button
            },
        clickAndSemanticsModifier = Modifier
            .indication(interactionSource, ripple())
            .pointerInput(identity, timingOptions) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    down.consume()
                    val press = PressInteraction.Press(down.position)
                    interactionSource.tryEmit(press)
                    interactionController.performFeedback(InteractionKind.KeyPress)
                    var didRepeatTrigger = false
                    val repeatJob = if (isRepeatable) {
                        scope.launch {
                            delay(timingOptions.keyRepeatTimeout)
                            while (isActive) {
                                dispatch()
                                didRepeatTrigger = true
                                interactionController.performFeedback(InteractionKind.KeyRepeat)
                                delay(timingOptions.keyRepeatDelay)
                            }
                        }
                    } else {
                        null
                    }
                    val up = waitForUpOrCancellation()
                    repeatJob?.cancel()
                    if (up != null) {
                        interactionSource.tryEmit(PressInteraction.Release(press))
                        if (!didRepeatTrigger) {
                            dispatch()
                        }
                    } else {
                        // The row was scrolled or the gesture was cancelled:
                        // the key must not fire.
                        interactionSource.tryEmit(PressInteraction.Cancel(press))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val arrowIcon = when (arrowKey) {
                FunctionKey.ARROW_LEFT -> Icons.AutoMirrored.Default.KeyboardArrowLeft
                FunctionKey.ARROW_RIGHT -> Icons.AutoMirrored.Default.KeyboardArrowRight
                FunctionKey.ARROW_UP -> Icons.Default.KeyboardArrowUp
                FunctionKey.ARROW_DOWN -> Icons.Default.KeyboardArrowDown
                else -> null
            }
            if (arrowIcon != null) {
                SnyggIcon(
                    elementName = FlorisImeUi.FunctionRowKeyText.elementName,
                    imageVector = arrowIcon,
                )
            } else {
                SnyggText(
                    elementName = FlorisImeUi.FunctionRowKeyText.elementName,
                    text = label,
                )
            }
            // One-shot modifiers show a dot, locked modifiers a bar, so the
            // two states stay distinguishable even in themes where their
            // colors are identical.
            when (modifierState) {
                ModifierState.OFF -> {
                    Box(modifier = Modifier.height(4.dp))
                }
                ModifierState.ONE_SHOT -> {
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .background(keyStyle.foreground(), CircleShape),
                    )
                }
                ModifierState.LOCKED -> {
                    Box(
                        modifier = Modifier
                            .width(16.dp)
                            .height(4.dp)
                            .background(keyStyle.foreground(), CircleShape),
                    )
                }
            }
        }
    }
}

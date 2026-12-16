/*
 * Copyright (C) 2024-2026 The FlorisBoard Contributors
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

package io.github.sudiptokumar.functionkeyboard.ime.smartbar

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeActions
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.LocalImeController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction.InteractionKind
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction.LocalInteractionController
import io.github.sudiptokumar.functionkeyboard.ime.nlp.ClipboardSuggestionCandidate
import io.github.sudiptokumar.functionkeyboard.ime.nlp.SuggestionCandidate
import io.github.sudiptokumar.functionkeyboard.ime.nlp.WordSuggestionCandidate
import io.github.sudiptokumar.functionkeyboard.ime.smartbar.quickaction.QuickAction
import io.github.sudiptokumar.functionkeyboard.ime.smartbar.quickaction.QuickActionButton
import io.github.sudiptokumar.functionkeyboard.ime.smartbar.quickaction.QuickActionsRow
import io.github.sudiptokumar.functionkeyboard.ime.theme.FlorisImeUi
import io.github.sudiptokumar.functionkeyboard.nlpManager
import io.github.sudiptokumar.functionkeyboard.subtypeManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import io.github.sudiptokumar.functionkeyboard.lib.compose.conditional
import io.github.sudiptokumar.functionkeyboard.lib.compose.florisHorizontalScroll
import io.github.sudiptokumar.functionkeyboard.lib.snygg.SnyggSelector
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggBox
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggColumn
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggIcon
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggRow
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggSpacer
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggText
import kotlin.time.Duration

val CandidatesRowScrollbarHeight = 2.dp

/**
 * Suggestion strip.
 *
 * Word candidates always render in three fixed, equal-width slots
 * (second-best | best, highlighted | third-best), with empty slots kept as
 * blank space. The previous layout sized each candidate to its text and
 * switched arrangement/scrollability with the candidate count, so the strip
 * visibly shifted and flickered on every keystroke and delete while typing
 * (e.g. "Many features"). Fixed slots never move; only their text changes.
 *
 * Emoji/clipboard candidates keep the legacy dynamic row, where variable
 * widths and scrolling are the point.
 *
 * Empty state (Karn, v1.2.0: "sometime blank in word suggested area"):
 * never blank grey boxes. With no candidates at all (after sentence
 * punctuation, on the symbols layout, ...) the strip shows the quick
 * actions row, Gboard-style; a missing slot next to real candidates shows
 * a tappable clipboard/emoji/settings action instead of empty space.
 */
@Composable
fun CandidatesRow(modifier: Modifier = Modifier) {
    val prefs by FlorisPreferenceStore
    val imeController = LocalImeController.current
    val interactionController = LocalInteractionController.current
    val context = LocalContext.current
    val nlpManager by context.nlpManager()
    val subtypeManager by context.subtypeManager()

    val displayMode by prefs.suggestion.displayMode.collectAsState()
    val candidates by nlpManager.activeCandidatesFlow.collectAsState()
    val timingOptions by interactionController.activeTimingOptions.collectAsState()

    if (candidates.isEmpty()) {
        QuickActionsRow(
            FlorisImeUi.SmartbarSharedActionsRow.elementName,
            modifier = modifier.fillMaxSize(),
        )
        return
    }
    val isWordCandidates = candidates.all { it is WordSuggestionCandidate }
    if (isWordCandidates) {
        // Slot order: second-best, best (center, highlighted), third-best.
        // The provider returns best first and always includes the literal
        // typed word within the first three, so it is always tappable.
        val slots = listOf(
            candidates.getOrNull(1),
            candidates.getOrNull(0),
            candidates.getOrNull(2),
        )
        SnyggRow(
            elementName = FlorisImeUi.SmartbarCandidatesRow.elementName,
            modifier = modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.Start,
        ) {
            for ((slotIndex, candidate) in slots.withIndex()) {
                if (slotIndex > 0) {
                    SnyggSpacer(
                        elementName = FlorisImeUi.SmartbarCandidateSpacer.elementName,
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight(0.6f)
                            .align(Alignment.CenterVertically),
                    )
                }
                if (candidate == null) {
                    // No word for this slot: a useful action, never a blank box.
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        QuickActionButton(
                            action = QuickAction.InsertK3Descriptor(
                                when (slotIndex) {
                                    0 -> ImeActions.ShowClipboardPanel
                                    1 -> ImeActions.ShowMediaPanel
                                    else -> ImeActions.Settings
                                },
                            ),
                        )
                    }
                } else {
                    CandidateItem(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        candidate = candidate,
                        displayMode = CandidatesDisplayMode.CLASSIC,
                        isHighlighted = slotIndex == 1,
                        onClick = {
                            imeController.updateStateBlocking {
                                emitCandidate(candidate)
                            }
                        },
                        onLongPress = {
                            if (candidate.isEligibleForUserRemoval) {
                                nlpManager.removeSuggestion(subtypeManager.activeSubtype, candidate)
                            } else {
                                false
                            }
                        },
                        longPressTimeout = timingOptions.longPressTimeout,
                    )
                }
            }
        }
        return
    }

    SnyggRow(
        elementName = FlorisImeUi.SmartbarCandidatesRow.elementName,
        modifier = modifier
            .fillMaxSize()
            .conditional(displayMode == CandidatesDisplayMode.DYNAMIC_SCROLLABLE && candidates.size > 1) {
                florisHorizontalScroll(scrollbarHeight = CandidatesRowScrollbarHeight)
            },
        horizontalArrangement = if (candidates.size > 1) {
            Arrangement.Start
        } else {
            Arrangement.Center
        },
    ) {
        if (candidates.isNotEmpty()) {
            val candidateModifier = if (candidates.size == 1) {
                Modifier
                    .fillMaxHeight()
                    .weight(1f, fill = false)
            } else {
                Modifier
                    .fillMaxHeight()
                    .conditional(displayMode == CandidatesDisplayMode.CLASSIC) {
                        weight(1f)
                    }
                    .conditional(displayMode != CandidatesDisplayMode.CLASSIC) {
                        wrapContentWidth().widthIn(max = 160.dp)
                    }
            }
            val list = when (displayMode) {
                CandidatesDisplayMode.CLASSIC -> candidates.subList(0, 3.coerceAtMost(candidates.size))
                else -> candidates
            }
            for ((n, candidate) in list.withIndex()) {
                if (n > 0) {
                    SnyggSpacer(
                        elementName = FlorisImeUi.SmartbarCandidateSpacer.elementName,
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight(0.6f)
                            .align(Alignment.CenterVertically),
                    )
                }
                CandidateItem(
                    modifier = candidateModifier,
                    candidate = candidate,
                    displayMode = displayMode,
                    onClick = {
                        imeController.updateStateBlocking {
                            // Can't use candidate directly
                            emitCandidate(candidates[n])
                        }
                    },
                    onLongPress = {
                        // Can't use candidate directly
                        val candidateItem = candidates[n]
                        if (candidateItem.isEligibleForUserRemoval) {
                            nlpManager.removeSuggestion(subtypeManager.activeSubtype, candidateItem)
                        } else {
                            false
                        }
                    },
                    longPressTimeout = timingOptions.longPressTimeout,
                )
            }
        }
    }
}

@Composable
private fun CandidateItem(
    candidate: SuggestionCandidate,
    displayMode: CandidatesDisplayMode,
    modifier: Modifier = Modifier,
    isHighlighted: Boolean = false,
    onClick: () -> Unit = { },
    onLongPress: () -> Boolean = { false },
    longPressTimeout: Duration,
) {
    // Karn v1.2.0: tapping a suggested word had no haptic feedback,
    // unlike every key. Same KeyPress feedback as a normal key press
    // (respects the haptic on/off + key-press settings), LongPress
    // feedback when the long-press removal fires.
    val interactionController = LocalInteractionController.current
    var isPressed by remember { mutableStateOf(false) }
    // pointerInput(Unit) below never restarts, so it must read the latest
    // callbacks through updated state; capturing onClick directly would keep
    // emitting the candidate from the first composition of this slot.
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongPress by rememberUpdatedState(onLongPress)

    val elementName = if (candidate is ClipboardSuggestionCandidate) {
        FlorisImeUi.SmartbarCandidateClip
    } else {
        FlorisImeUi.SmartbarCandidateWord
    }.elementName
    // The center (best) slot reuses the theme's auto-commit styling as its
    // highlight, whether or not it would actually auto-commit on a separator.
    val attributes = mapOf(
        "auto-commit" to if (isHighlighted || candidate.isEligibleForAutoCommit) 1 else 0,
    )
    val selector = if (isPressed) SnyggSelector.PRESSED else SnyggSelector.NONE

    SnyggRow(
        elementName = elementName,
        attributes = attributes,
        selector = selector,
        modifier = modifier
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    interactionController.performFeedback(InteractionKind.KeyPress)
                    isPressed = true
                    if (down.pressed != down.previousPressed) down.consume()
                    var upOrCancel: PointerInputChange? = null
                    try {
                        upOrCancel = withTimeout(longPressTimeout.inWholeMilliseconds) {
                            waitForUpOrCancellation()
                        }
                        upOrCancel?.let { if (it.pressed != it.previousPressed) it.consume() }
                    } catch (_: PointerEventTimeoutCancellationException) {
                        if (currentOnLongPress()) {
                            interactionController.performFeedback(InteractionKind.LongPress)
                            upOrCancel = null
                            isPressed = false
                        }
                        waitForUpOrCancellation()?.let { if (it.pressed != it.previousPressed) it.consume() }
                    }
                    if (upOrCancel != null) {
                        currentOnClick()
                    }
                    isPressed = false
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (candidate.icon != null) {
            SnyggBox(
                elementName = "$elementName-icon",
                attributes = attributes,
                selector = selector,
            ) {
                SnyggIcon(imageVector = candidate.icon!!)
            }
        }
        SnyggColumn(
            modifier = if (displayMode == CandidatesDisplayMode.CLASSIC) Modifier.weight(1f) else Modifier,
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SnyggText(
                elementName = "$elementName-text",
                attributes = attributes,
                selector = selector,
                text = candidate.text.toString(),
            )
            if (candidate.secondaryText != null) {
                SnyggText(
                    elementName = "$elementName-secondary-text",
                    attributes = attributes,
                    selector = selector,
                    text = candidate.secondaryText!!.toString(),
                )
            }
        }
    }
}

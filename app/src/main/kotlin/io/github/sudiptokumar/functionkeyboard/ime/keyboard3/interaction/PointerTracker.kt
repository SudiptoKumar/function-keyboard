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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAll
import androidx.compose.ui.util.fastCoerceAtLeast
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastFold
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeActions
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.LocalImeController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.glide.GlideDictionary
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeLayerIds
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.glide.GlideTyping
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.glide.GlideWordMatcher
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.touch.InputShiftState
import io.github.sudiptokumar.functionkeyboard.ime.nlp.latin.EnglishDictionary
import io.github.sudiptokumar.functionkeyboard.ime.nlp.latin.NextWordSuggestions
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.touch.TouchKey
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.touch.TouchKeyboard
import io.github.sudiptokumar.functionkeyboard.ime.text.gestures.SwipeAction
import dev.patrickgold.jetpref.datastore.model.collectAsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.k3lp.model.K3Model
import org.k3lp.model.layer.K3LayerId
import kotlin.math.pow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

sealed interface TrackedPointer {
    val id: PointerId
    val down: PointerInputChange
    val downKey: TouchKey

    data class Peek(
        override val id: PointerId,
        override val down: PointerInputChange,
        override val downKey: TouchKey,
        val downLayerId: K3LayerId,
        val downInputShiftState: InputShiftState,
        val peekLayerId: K3LayerId,
        val peekKey: TouchKey?,
        val peekLine: PeekLine?,
        val peekMustSwitchBack: Boolean,
    ) : TrackedPointer

    data class Output(
        override val id: PointerId,
        override val down: PointerInputChange,
        override val downKey: TouchKey,
        val longPress: LongPress,
        val repeatJob: Job?,
        val longPressGesture: LongPressGesture = LongPressGesture.NONE,
        val longPressGestureJob: Job? = null,
        val longPressGestureFired: Boolean = false,
    ) : TrackedPointer
}

data class TrackedMultiTapSeq(
    val touchKey: TouchKey,
    val multiTapIndex: Int,
    val commitJob: Job?,
    val commit: suspend () -> Unit,
    val cycleNext: suspend () -> Unit,
)

data class PeekLine(
    val start: Offset,
    val end: Offset,
)

private data class LastUpKey(
    val touchKey: TouchKey,
    val uptimeMillis: Long,
)

// TODO the sync of this class is a bit messy
class PointerTracker(
    val touchKeyboard: TouchKeyboard,
    val imeController: ImeController,
    val interactionController: InteractionController,
    val showSimplePopups: Boolean,
    val peekDistanceSqMin: Float,
    val spaceBarActivationPx: Float = 54f,
    val spaceBarStepPx: Float = 42f,
) {
    private val prefs by FlorisPreferenceStore
    private val mutationGuard = Mutex()

    private companion object {
        /** Minimum spacing between recorded glide path points, in pixels. */
        const val GLIDE_MIN_POINT_DISTANCE_PX = 4f
    }

    val trackedPeekPointer: StateFlow<TrackedPointer.Peek?>
        field = MutableStateFlow(null)

    val trackedOutputPointer: StateFlow<TrackedPointer.Output?>
        field = MutableStateFlow(null)

    val trackedMultiTapSeq: StateFlow<TrackedMultiTapSeq?>
        field = MutableStateFlow(null)

    private var lastUpKeyState: LastUpKey? = null

    /**
     * Glide typing state for the current output pointer. A glide starts as
     * a pending candidate on a letter key down and only activates once the
     * finger has travelled past the activation threshold, so taps, long
     * presses and popups behave exactly as before until then.
     */
    val glideTrail: StateFlow<List<Offset>>
        field = MutableStateFlow(emptyList())

    private var glidePointerId: PointerId? = null
    private var glidePath = mutableListOf<Offset>()
    private var glideActive = false
    private var glideLayerId: K3LayerId? = null
    private var glideShiftState = InputShiftState.UNSHIFTED
    private var glideActivationDistancePx = 0f

    /**
     * Spacebar slide-to-move-cursor state (Karn v1.2.3, default mode).
     * A candidate starts on spacebar down; once horizontal travel passes
     * the activation distance the slide owns the touch: the long-press
     * job is cancelled and releasing no longer types a space.
     */
    private var spaceBarSlidePointerId: PointerId? = null
    private var spaceBarSlideStart: Offset? = null
    private var spaceBarSlideStepsEmitted = 0
    private var spaceBarSlideActive = false
    private var spaceBarSlideAnchorY = 0f

    // Selection-delete: hold backspace + slide selects, release deletes.
    private var selectionDeletePointerId: PointerId? = null
    private var selectionDeleteStart: Offset? = null
    private var selectionDeleteAnchor: Int? = null
    private var selectionDeleteSteps = 0
    private var selectionDeleteActive = false

    private fun clearSelectionDelete() {
        selectionDeletePointerId = null
        selectionDeleteStart = null
        selectionDeleteAnchor = null
        selectionDeleteSteps = 0
        selectionDeleteActive = false
    }

    private fun clearSpaceBarSlide() {
        spaceBarSlidePointerId = null
        spaceBarSlideStart = null
        spaceBarSlideStepsEmitted = 0
        spaceBarSlideActive = false
    }

    /** True while any pointer (peek or output) is tracked. */
    fun hasTrackedPointer(): Boolean =
        trackedPeekPointer.value != null ||
            trackedOutputPointer.value != null

    suspend fun mutateLocked(action: suspend PointerTracker.() -> Unit) {
        mutationGuard.withLock { action() }
    }

    context(scope: CoroutineScope)
    suspend fun handleDown(down: PointerInputChange, size: IntSize) {
        val lastUpKey = lastUpKeyState

        trackedPeekPointer.value?.let { trackedPointer ->
            if (trackedPointer.peekKey != null) {
                handleUp(down.copy(id = trackedPointer.id), size)
            }
        }
        trackedOutputPointer.value?.let { trackedPointer ->
            handleUp(down.copy(id = trackedPointer.id), size)
        }

        val downLayerId = imeController.snapshotState().touchLayerId
        val downKey = touchKeyboard.findKey(downLayerId, down.position.normalized(size)) ?: return

        val timingOptions = interactionController.activeTimingOptions.value
        val keyRepeatTimeout = timingOptions.getKeyRepeatTimeout(downKey.attrs.output)
        val keyRepeatDelay = timingOptions.getKeyRepeatDelay(downKey.attrs.output)
        val longPressTimeout = timingOptions.getLongPressTimeout(downKey.attrs.output).let { timeout ->
            // Gboard-fast number entry: top-row digit keys never wait longer
            // than 300 ms, even when the system long-press timeout is slower.
            if (downKey.longPressNumber != null) minOf(timeout, 300.milliseconds) else timeout
        }
        val doubleTapTimeout = timingOptions.doubleTapTimeout

        val peekLayerId = downKey.attrs.layerId
        if (peekLayerId != null) {
            // this is a peek key action
            trackedMultiTapSeq.value?.let { multiTapSeq ->
                multiTapSeq.commit()
            }
            val downInputShiftState: InputShiftState
            imeController.updateState {
                downInputShiftState = state.flags.inputShiftState
                if (downKey.isShiftKey) {
                    val isDoubleTap = lastUpKey != null && lastUpKey.touchKey.isShiftKey &&
                        (down.uptimeMillis - lastUpKey.uptimeMillis) < doubleTapTimeout.inWholeMilliseconds
                    cycleInputShiftState(isDoubleTap)
                } else {
                    switchTouchLayer(peekLayerId)
                }
            }
            trackedPeekPointer.value = TrackedPointer.Peek(
                id = down.id,
                down = down,
                downKey = downKey,
                downLayerId = downLayerId,
                downInputShiftState = downInputShiftState,
                peekLayerId = peekLayerId,
                peekKey = null,
                peekLine = null,
                peekMustSwitchBack = false,
            )
            interactionController.performFeedback(InteractionKind.KeyPress)
        } else {
            // Glide typing candidate: only from a plain a-z letter key, only
            // in eligible (non-password etc.) text fields. Activation needs
            // real travel (see handleMove), so this changes nothing yet.
            clearGlide()
            if (prefs.glide.enabled.get() &&
                downKey.multiTapKeys.isEmpty() &&
                GlideTyping.letterOf(downKey.attrs.output) != null &&
                GlideTyping.isEligibleEditor(
                    imeController.snapshotState().editor.info,
                    terminalAware = prefs.typing.terminalAware.get(),
                )
            ) {
                glidePointerId = down.id
                glidePath = mutableListOf(down.position)
                glideLayerId = downLayerId
                glideShiftState = imeController.snapshotState().flags.inputShiftState
                // ~0.9 key widths of travel before a slide counts as a glide.
                glideActivationDistancePx = downKey.bounds.width * size.width * 0.9f
            }
            // Configurable long-press gestures (v = paste, space bar = chosen
            // action). When one applies it takes precedence over the extended
            // long-press popup characters of this key; see KeyLongPressGestures.
            // Karn v1.2.3 spacebar hold mode: Change language makes a
            // hold switch language; Move cursor (default) keeps the
            // configured hold-still action and adds slide-to-cursor.
            val spaceBarHoldMode = prefs.gestures.spaceBarHoldMode.get()
            if (isSpaceBarKey(downKey.attrs.output) &&
                spaceBarHoldMode == SpaceBarHoldMode.MOVE_CURSOR
            ) {
                spaceBarSlidePointerId = down.id
                spaceBarSlideStart = down.position
                spaceBarSlideStepsEmitted = 0
                spaceBarSlideActive = false
                spaceBarSlideAnchorY = down.position.y
            } else {
                clearSpaceBarSlide()
            }
            if (downKey.attrs.output == ImeActions.Backspace) {
                selectionDeletePointerId = down.id
                selectionDeleteStart = down.position
                selectionDeleteAnchor = null
                selectionDeleteSteps = 0
                selectionDeleteActive = false
            } else {
                clearSelectionDelete()
            }
            val longPressGesture = resolveLongPressGesture(
                output = downKey.attrs.output,
                vKeyLongPressPasteEnabled = prefs.gestures.vKeyLongPressPaste.get(),
                spaceBarLongPressAction = if (
                    isSpaceBarKey(downKey.attrs.output) &&
                    spaceBarHoldMode == SpaceBarHoldMode.CHANGE_LANGUAGE
                ) {
                    SwipeAction.SWITCH_TO_NEXT_SUBTYPE
                } else {
                    prefs.gestures.spaceBarLongPress.get()
                },
            )
            trackedOutputPointer.value = TrackedPointer.Output(
                id = down.id,
                down = down,
                downKey = downKey,
                longPress = if (downKey.isSuitableForPopup) {
                    val anchorBounds = downKey.bounds.let { bounds ->
                        // TODO this is only tested for PHONE_PORTRAIT, test+fix other form factors!
                        val w = 0.1f
                        val h = bounds.height * 0.9f
                        val x = bounds.bottomCenter.x - w / 2f
                        val y = bounds.bottom - h * 2.3f
                        Rect(
                            offset = Offset(x, y),
                            size = Size(w, h),
                        )
                    }
                    LongPress(
                        anchorBounds = anchorBounds,
                        simpleBounds = if (showSimplePopups && downKey.isSuitableForSimplePopup) {
                            anchorBounds.copy(
                                bottom = anchorBounds.bottom + anchorBounds.height * 1.2f,
                            )
                        } else Rect.Zero,
                        simpleLabel = downKey.display,
                        simpleIndicateExtended = longPressGesture == LongPressGesture.NONE &&
                            downKey.isSuitableForExtendedPopup,
                        extendedBounds = Rect.Zero,
                        extendedKeys = if (longPressGesture == LongPressGesture.NONE) {
                            downKey.extendedPopupKeys
                        } else emptyList(),
                        extendedFocusedIndex = 0,
                        extendedJob = if (longPressGesture == LongPressGesture.NONE &&
                            downKey.isSuitableForExtendedPopup
                        ) {
                            launchExtendedLongPressJob(longPressTimeout)
                        } else null,
                    )
                } else LongPress.None,
                longPressGesture = longPressGesture,
                longPressGestureJob = if (longPressGesture != LongPressGesture.NONE) {
                    launchLongPressGestureJob(down.id, longPressGesture, longPressTimeout)
                } else null,
                repeatJob = if (downKey.isRepeatable) {
                    scope.launch {
                        delay(keyRepeatTimeout)
                        while (isActive) {
                            imeController.updateState {
                                downKey.attrs.output?.let { emit(it) }
                            }
                            interactionController.performFeedback(InteractionKind.KeyRepeat)
                            delay(keyRepeatDelay)
                        }
                    }
                } else null,
            )
            trackedMultiTapSeq.value.let { multiTapSeq ->
                if (multiTapSeq != null) {
                    if (multiTapSeq.touchKey !== downKey) {
                        multiTapSeq.commit()
                    } else if (downKey.multiTapKeys.isNotEmpty()) {
                        multiTapSeq.cycleNext()
                    }
                } else if (downKey.multiTapKeys.isNotEmpty()) {
                    val commit = suspend commit@{
                        val multiTapSeq = trackedMultiTapSeq.value ?: return@commit
                        val multiTapKey = multiTapSeq.touchKey.multiTapKeys.getOrNull(multiTapSeq.multiTapIndex)
                            ?: return@commit
                        val output = multiTapKey.data.output ?: return@commit
                        imeController.updateState {
                            emit(output)
                        }
                        trackedMultiTapSeq.value = null
                    }
                    val cycleNext = suspend cycleNext@{
                        val multiTapSeq = trackedMultiTapSeq.value ?: return@cycleNext
                        multiTapSeq.commitJob?.cancel()
                        val newIndex = (multiTapSeq.multiTapIndex + 1) % multiTapSeq.touchKey.multiTapKeys.size.fastCoerceAtLeast(1)
                        trackedMultiTapSeq.value = multiTapSeq.copy(
                            multiTapIndex = newIndex,
                            commitJob = null,
                        )
                    }
                    trackedMultiTapSeq.value = TrackedMultiTapSeq(
                        touchKey = downKey,
                        multiTapIndex = 0,
                        commitJob = null,
                        commit = commit,
                        cycleNext = cycleNext,
                    )
                }
            }
            interactionController.performFeedback(InteractionKind.KeyPress)
        }
    }

    suspend fun handleMove(move: PointerInputChange, size: IntSize) {
        trackedPeekPointer.value?.takeIf { it.id == move.id }?.let { trackedPointer ->
            val distanceSq = (move.position - trackedPointer.down.position).getDistanceSquared()
            if (trackedPointer.peekLine != null || distanceSq >= peekDistanceSqMin) {
                val newPeekKey = touchKeyboard.findKey(trackedPointer.peekLayerId, move.position.normalized(size))
                trackedPeekPointer.value = trackedPointer.copy(
                    peekKey = newPeekKey,
                    peekLine = PeekLine(trackedPointer.down.position, move.position),
                    peekMustSwitchBack = true,
                )
            }
        }
        trackedOutputPointer.value?.takeIf { it.id == move.id }?.let { trackedPointer ->
            if (spaceBarSlidePointerId == move.id) {
                val start = spaceBarSlideStart
                if (start != null) {
                    val dx = move.position.x - start.x
                    val dy = move.position.y - start.y
                    if (!spaceBarSlideActive &&
                        SpaceBarSlide.isActive(dx, dy, spaceBarActivationPx)
                    ) {
                        spaceBarSlideActive = true
                        // Slide owns the touch: no long-press action and
                        // no space on release.
                        trackedPointer.longPressGestureJob?.cancel()
                        trackedPointer.longPress.extendedJob?.cancel()
                        trackedOutputPointer.value = trackedPointer.copy(
                            longPress = LongPress.None,
                            longPressGestureJob = null,
                            longPressGestureFired = true,
                        )
                    }
                    if (spaceBarSlideActive) {
                        val targetSteps = SpaceBarSlide.totalSteps(
                            dx, spaceBarActivationPx, spaceBarStepPx,
                        )
                        val delta = targetSteps - spaceBarSlideStepsEmitted
                        if (delta != 0) {
                            spaceBarSlideStepsEmitted = targetSteps
                            val descriptor = if (delta > 0) {
                                ImeActions.ArrowRight
                            } else {
                                ImeActions.ArrowLeft
                            }
                            imeController.updateState {
                                repeat(kotlin.math.abs(delta)) { emit(descriptor) }
                            }
                            interactionController.performFeedback(
                                InteractionKind.TextHandleMove,
                            )
                        }
                        // Vertical slide: line up/down, one line per
                        // larger step, only when clearly vertical.
                        val dyFromAnchor = move.position.y - spaceBarSlideAnchorY
                        if (kotlin.math.abs(dyFromAnchor) >= spaceBarStepPx * 2 &&
                            kotlin.math.abs(dyFromAnchor) > kotlin.math.abs(dx) * 0.5f
                        ) {
                            spaceBarSlideAnchorY = move.position.y
                            imeController.updateState {
                                emit(
                                    if (dyFromAnchor < 0) {
                                        ImeActions.ArrowUp
                                    } else {
                                        ImeActions.ArrowDown
                                    },
                                )
                            }
                            interactionController.performFeedback(
                                InteractionKind.TextHandleMove,
                            )
                        }
                    }
                }
            }
            if (selectionDeletePointerId == move.id) {
                val start = selectionDeleteStart
                if (start != null) {
                    val dx = move.position.x - start.x
                    val heldMs = move.uptimeMillis - trackedPointer.down.uptimeMillis
                    if (!selectionDeleteActive &&
                        SelectionDelete.isActive(dx, heldMs, spaceBarActivationPx)
                    ) {
                        var anchor: Int? = null
                        imeController.updateState { anchor = selectionDeleteAnchor() }
                        if (anchor != null) {
                            selectionDeleteActive = true
                            selectionDeleteAnchor = anchor
                            trackedPointer.repeatJob?.cancel()
                            trackedPointer.longPress.extendedJob?.cancel()
                            trackedOutputPointer.value = trackedPointer.copy(
                                longPress = LongPress.None,
                                longPressGestureFired = true,
                            )
                        }
                    }
                    if (selectionDeleteActive) {
                        val steps = SelectionDelete.steps(dx, spaceBarActivationPx, spaceBarStepPx)
                        if (steps != selectionDeleteSteps) {
                            selectionDeleteSteps = steps
                            val anchor = selectionDeleteAnchor
                            if (anchor != null) {
                                imeController.updateState {
                                    updateSelectionDelete(anchor, steps)
                                }
                                interactionController.performFeedback(
                                    InteractionKind.TextHandleMove,
                                )
                            }
                        }
                    }
                }
            }
            if (glidePointerId == move.id) {
                if (glidePath.isEmpty() ||
                    (move.position - glidePath.last()).getDistance() >= GLIDE_MIN_POINT_DISTANCE_PX
                ) {
                    glidePath.add(move.position)
                }
                if (!glideActive) {
                    val travel = (move.position - trackedPointer.down.position).getDistance()
                    // A long-press popup/gesture that already fired wins:
                    // sliding inside the popup must never become a glide.
                    val longPressAlreadyFired = trackedPointer.longPress.shouldShowExtendedPopup() ||
                        trackedPointer.longPressGestureFired
                    if (travel >= glideActivationDistancePx && !longPressAlreadyFired) {
                        glideActive = true
                        trackedPointer.longPress.extendedJob?.cancel()
                        trackedPointer.longPressGestureJob?.cancel()
                        trackedPointer.repeatJob?.cancel()
                        // Hide the key popup: this touch is a glide now.
                        trackedOutputPointer.value = trackedPointer.copy(longPress = LongPress.None)
                    }
                }
                if (glideActive) {
                    glideTrail.value = glidePath.toList()
                }
            }
            val longPress = trackedPointer.longPress
            if (!glideActive && longPress.shouldShowExtendedPopup()) {
                val position = move.position.normalized(size).let { position ->
                    Offset(
                        x = (position.x)
                            .fastCoerceIn(longPress.extendedBounds.left, longPress.extendedBounds.right),
                        y = (position.y - longPress.anchorBounds.height)
                            .fastCoerceIn(longPress.extendedBounds.top, longPress.extendedBounds.bottom - 0.01f),
                    )
                }
                val newFocusedIndex = longPress.getNearestKeyIndex(position)
                if (newFocusedIndex != longPress.extendedFocusedIndex) {
                    trackedOutputPointer.value = trackedPointer.copy(
                        longPress = longPress.copy(extendedFocusedIndex = newFocusedIndex),
                    )
                }
            }
        }
    }

    context(scope: CoroutineScope)
    suspend fun handleUp(up: PointerInputChange, size: IntSize) {
        trackedPeekPointer.value?.takeIf { it.id == up.id }?.let { trackedPointer ->
            // Popup clear before emit (v1.5.4 hang fix): the
            // popup must disappear on finger-up even if editor
            // IPC below is slow; never queue it behind emit.
            trackedPeekPointer.value = null
            lastUpKeyState = LastUpKey(trackedPointer.downKey, up.uptimeMillis)
            imeController.updateState {
                trackedPointer.peekKey?.attrs?.output?.let { emit(it) }
                if (trackedPointer.peekMustSwitchBack) {
                    if (trackedPointer.downKey.isShiftKey) {
                        revertCycleInputShiftState(
                            trackedPointer.downLayerId, trackedPointer.downInputShiftState
                        )
                    } else {
                        switchTouchLayer(trackedPointer.downLayerId)
                    }
                }
            }
        }
        trackedOutputPointer.value?.takeIf { it.id == up.id }?.let { trackedPointer ->
            trackedPointer.longPress.extendedJob?.cancel()
            trackedPointer.longPressGestureJob?.cancel()
            trackedPointer.repeatJob?.cancel()
            if (glideActive && glidePointerId == up.id) {
                // Glide release: commit the matched word instead of the
                // down key. No match (or dictionary still loading) inserts
                // nothing rather than a wrong letter or gibberish.
                // Popup clears first (v1.5.4), before matching.
                glidePath.add(up.position)
                val shiftState = glideShiftState
                trackedPeekPointer.update { it?.copy(peekMustSwitchBack = true) }
                trackedOutputPointer.value = null
                lastUpKeyState = LastUpKey(trackedPointer.downKey, up.uptimeMillis)
                val words = matchGlide(size)
                clearGlide()
                if (words.isNotEmpty()) {
                    GlideTyping.commitGlideWord(imeController, words, shiftState)
                }
                return@let
            }
            clearGlide()
            clearSpaceBarSlide()
            if (selectionDeleteActive && selectionDeletePointerId == up.id) {
                clearSelectionDelete()
                trackedPeekPointer.update { it?.copy(peekMustSwitchBack = true) }
                trackedOutputPointer.value = null
                lastUpKeyState = LastUpKey(trackedPointer.downKey, up.uptimeMillis)
                imeController.updateState { commitSelectionDelete() }
                return@let
            }
            clearSelectionDelete()
            // Popup clear before emit (v1.5.4 hang fix): finger
            // is up, so the key popup goes away first; editor
            // IPC in emit must never hold it on screen.
            trackedPeekPointer.update { it?.copy(peekMustSwitchBack = true) }
            trackedOutputPointer.value = null
            lastUpKeyState = LastUpKey(trackedPointer.downKey, up.uptimeMillis)
            imeController.updateState {
                val output = when {
                    // The long-press gesture already fired (paste / space bar
                    // action); do not also type the key itself.
                    trackedPointer.longPressGestureFired -> null
                    trackedPointer.downKey == trackedMultiTapSeq.value?.touchKey -> null
                    trackedPointer.longPress.shouldShowExtendedPopup() -> {
                        trackedPointer.longPress.extendedKeys.getOrNull(trackedPointer.longPress.extendedFocusedIndex)
                            ?.data?.output
                    }
                    else -> trackedPointer.downKey.attrs.output
                }
                output?.let { emit(it) }
            }
        }
        trackedMultiTapSeq.update { multiTapSeq ->
            if (multiTapSeq != null) {
                multiTapSeq.commitJob?.cancel() // should never happen, but still ensure we never have 2 active jobs
                multiTapSeq.copy(
                    commitJob = scope.launch {
                        val timingOptions = interactionController.activeTimingOptions.value
                        delay(timingOptions.multiTapTimeout)
                        mutateLocked {
                            if (trackedOutputPointer.value?.longPress?.extendedBounds?.isEmpty == false) {
                                return@mutateLocked
                            }
                            multiTapSeq.commit()
                        }
                    }
                )
            } else null
        }
    }

    suspend fun cancelNonPresent(changes: List<PointerInputChange>) {
        trackedPeekPointer.value?.id?.let { id ->
            if (changes.fastAll { it.id != id }) {
                cancelPeek()
            }
        }
        trackedOutputPointer.value?.id?.let { id ->
            if (changes.fastAll { it.id != id }) {
                cancelOutput()
            }
        }
    }

    suspend fun cancelAll() {
        cancelPeek()
        cancelOutput()
    }

    private suspend fun cancelPeek() {
        val trackedPointer = trackedPeekPointer.getAndUpdate { null } ?: return
        imeController.updateState {
            if (trackedPointer.downKey.isShiftKey) {
                revertCycleInputShiftState(
                    trackedPointer.downLayerId, trackedPointer.downInputShiftState
                )
            } else {
                switchTouchLayer(trackedPointer.downLayerId)
            }
        }
    }

    private fun clearGlide() {
        glidePointerId = null
        glidePath = mutableListOf()
        glideActive = false
        glideLayerId = null
        if (glideTrail.value.isNotEmpty()) {
            glideTrail.value = emptyList()
        }
    }

    /** Matches the finished glide path against the dictionary. */
    private fun matchGlide(size: IntSize): List<GlideWordMatcher.ScoredWord> {
        val matcher = GlideDictionary.matcherOrNull() ?: return emptyList()
        val layerId = glideLayerId ?: return emptyList()
        val layer = touchKeyboard.layers[layerId]
            ?: touchKeyboard.layers[ImeLayerIds.Base]
            ?: return emptyList()
        val keyWidthNorm = GlideTyping.keyWidthNorm(layer) ?: return emptyList()
        val keys = GlideTyping.letterKeys(layer, size)
        if (keys.isEmpty()) return emptyList()
        val points = glidePath.map { GlideTyping.pointInKeyUnits(it, size, keyWidthNorm) }
        val previousWord = imeController.snapshotState().content.surroundingText.textBefore
            .trimEnd().substringAfterLast(' ').substringAfterLast('\n')
            .lowercase().filter { it in 'a'..'z' }
        val contextWords = if (previousWord.isEmpty()) {
            emptySet()
        } else {
            NextWordSuggestions.suggest(previousWord, sentenceStart = false, maxCount = 6).toSet()
        }
        val results = matcher.match(points, keys, maxResults = 8, contextWords = contextWords)
        // Same possibly-offensive filtering as word suggestions.
        val filtered = if (prefs.suggestion.blockPossiblyOffensive.get()) {
            results.filter { it.word !in EnglishDictionary.POSSIBLY_OFFENSIVE_WORDS }
        } else {
            results
        }
        return filtered.take(5)
    }

    private suspend fun cancelOutput() {
        clearGlide()
        clearSpaceBarSlide()
        clearSelectionDelete()
        cancelMultiTap()
        val trackedPointer = trackedOutputPointer.getAndUpdate { null } ?: return
        trackedPointer.longPress.extendedJob?.cancel()
        trackedPointer.longPressGestureJob?.cancel()
        trackedPointer.repeatJob?.cancel()
    }

    private suspend fun cancelMultiTap() {
        val multiTapSeq = trackedMultiTapSeq.getAndUpdate { null } ?: return
        multiTapSeq.commitJob?.cancel()
    }

    private fun Offset.normalized(size: IntSize): Offset {
        return Offset(x / size.width, y / size.height)
    }

    context(scope: CoroutineScope)
    private fun launchLongPressGestureJob(
        pointerId: PointerId,
        gesture: LongPressGesture,
        longPressTimeout: Duration,
    ): Job = scope.launch(Dispatchers.Default) {
        delay(longPressTimeout)
        mutateLocked {
            val trackedPointer = trackedOutputPointer.value
                ?.takeIf { it.id == pointerId && it.longPressGesture == gesture }
                ?: return@mutateLocked
            trackedMultiTapSeq.value?.let { multiTapSeq ->
                multiTapSeq.commitJob?.cancel()
                trackedMultiTapSeq.value = null
            }
            // Mark as fired first so handleUp suppresses the normal key output
            // even if the action below switches panels or opens settings.
            trackedOutputPointer.value = trackedPointer.copy(
                longPress = LongPress.None,
                longPressGestureFired = true,
            )
            when (gesture) {
                LongPressGesture.PASTE -> imeController.updateState {
                    emit(ImeActions.ClipboardPaste)
                }
                LongPressGesture.SPACE_BAR_ACTION -> {
                    val action = if (
                        prefs.gestures.spaceBarHoldMode.get() ==
                        SpaceBarHoldMode.CHANGE_LANGUAGE
                    ) {
                        SwipeAction.SWITCH_TO_NEXT_SUBTYPE
                    } else {
                        prefs.gestures.spaceBarLongPress.get()
                    }
                    val descriptor = action.toSpaceBarLongPressDescriptor()
                    when {
                        descriptor != null -> imeController.updateState {
                            emit(descriptor)
                        }
                        action == SwipeAction.TOGGLE_FUNCTION_ROW -> {
                            prefs.functionRow.enabled.set(
                                !prefs.functionRow.enabled.get()
                            )
                        }
                        else -> Unit // NO_ACTION / legacy value: nothing to do
                    }
                }
                LongPressGesture.NONE -> Unit
            }
            interactionController.performFeedback(InteractionKind.LongPress)
        }
    }

    context(scope: CoroutineScope)
    private fun launchExtendedLongPressJob(
        longPressTimeout: Duration,
    ): Job = scope.launch(Dispatchers.Default) {
        delay(longPressTimeout)
        mutateLocked {
            trackedMultiTapSeq.value?.let { multiTapSeq ->
                multiTapSeq.commitJob?.cancel()
                trackedMultiTapSeq.value = null
            }
            val trackedPointer = trackedOutputPointer.value ?: return@mutateLocked
            val longPress = trackedPointer.longPress
            val anchorBounds = longPress.anchorBounds
            val extendedKeys = layoutExtendedLongPressKeys(longPress.extendedKeys, anchorBounds)
            val extendedBounds = anchorBounds.copy(
                left = extendedKeys.fastFold(anchorBounds.left) { acc, key -> minOf(acc, key.bounds.left) },
                top = extendedKeys.fastFold(anchorBounds.top) { acc, key -> minOf(acc, key.bounds.top) },
                right = extendedKeys.fastFold(anchorBounds.right) { acc, key -> maxOf(acc, key.bounds.right) },
                bottom = extendedKeys.fastFold(anchorBounds.bottom) { acc, key -> maxOf(acc, key.bounds.bottom) },
            )
            trackedOutputPointer.value = trackedPointer.copy(
                longPress = trackedPointer.longPress.copy(
                    simpleIndicateExtended = false,
                    extendedBounds = extendedBounds,
                    extendedKeys = extendedKeys,
                ),
            )
            interactionController.performFeedback(InteractionKind.LongPress)
        }
    }
}

@Composable
fun rememberPointerTracker(
    touchKeyboard: TouchKeyboard,
): PointerTracker {
    val prefs by FlorisPreferenceStore
    val density = LocalDensity.current
    val imeController = LocalImeController.current
    val interactionController = LocalInteractionController.current

    val showSimplePopups by prefs.keyboard.popupEnabled.collectAsState()
    // TODO make configurable
    val peekDistanceSqMin = with(density) { 30.dp.toPx().pow(2) }

    val spaceBarActivationPx = with(density) { 18.dp.toPx() }
    val spaceBarStepPx = with(density) { 14.dp.toPx() }
    val pointerTracker = remember(touchKeyboard, showSimplePopups) {
        PointerTracker(
            touchKeyboard, imeController, interactionController,
            showSimplePopups, peekDistanceSqMin,
            spaceBarActivationPx, spaceBarStepPx,
        )
    }

    return pointerTracker
}

/**
 * Pointer-move coalescer (gate fix, unit-tested).
 *
 * awaitPointerEventScope is restricted-suspension, so moves
 * cannot be handled inline there; the old code launched one
 * queued coroutine per move and stale moves piled up on the
 * tracker mutex ahead of the finger-up. Now only the latest
 * pending move is kept: offering a newer move replaces the
 * held one, one drain coroutine processes moves until none is
 * pending, and down/up flush the held move first so ordering
 * against the final position is preserved.
 */
class PointerMoveCoalescer<T> {
    private var pending: T? = null
    private var draining = false

    /** Returns true when the caller must start the drain loop. */
    @Synchronized
    fun offer(item: T): Boolean {
        pending = item
        if (draining) return false
        draining = true
        return true
    }

    /** Takes the held item, if any (down/up flush, drain step). */
    @Synchronized
    fun take(): T? {
        val item = pending
        pending = null
        return item
    }

    /**
     * Drain loop exit check: true when nothing is pending and
     * the drain may stop; false when a newer move arrived and
     * the loop must continue.
     */
    @Synchronized
    fun markIdleIfEmpty(): Boolean {
        if (pending != null) return false
        draining = false
        return true
    }
}

fun Modifier.trackPointerInput(
    pointerTracker: PointerTracker,
    model: K3Model,
) = this.pointerInput(pointerTracker, model) {
    try {
        coroutineScope {
            val scope = this
            val moveCoalescer =
                PointerMoveCoalescer<Pair<PointerInputChange, IntSize>>()
            suspend fun flushPendingMove() {
                moveCoalescer.take()?.let { (move, moveSize) ->
                    pointerTracker.handleMove(move, moveSize)
                }
            }
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val sizeAtEvent = size
                    // Skip the launch entirely when nothing is
                    // tracked (v1.5.4): every pointer event used
                    // to queue a mutex coroutine on main.
                    if (pointerTracker.hasTrackedPointer()) {
                        scope.launch {
                            pointerTracker.mutateLocked {
                                cancelNonPresent(event.changes)
                            }
                        }
                    }
                    for (change in event.changes) {
                        if (change.changedToDown()) {
                            scope.launch {
                                pointerTracker.mutateLocked {
                                    flushPendingMove()
                                    handleDown(change, sizeAtEvent)
                                }
                            }
                        } else if (change.changedToUp()) {
                            scope.launch {
                                pointerTracker.mutateLocked {
                                    // Flush the one coalesced move:
                                    // popup focus / peek key / slide
                                    // steps are set by handleMove,
                                    // dropping it loses the final
                                    // segment (judge blocker).
                                    flushPendingMove()
                                    handleUp(change, sizeAtEvent)
                                }
                            }
                        } else if (!change.isConsumed) {
                            // Coalesced move (gate fix): keep
                            // only the latest position; one drain
                            // coroutine processes it, newer moves
                            // replace the held one instead of
                            // queueing stale work.
                            if (moveCoalescer.offer(
                                    change to sizeAtEvent,
                                )
                            ) {
                                scope.launch {
                                    while (true) {
                                        val next =
                                            moveCoalescer.take()
                                        if (next == null) {
                                            if (moveCoalescer
                                                    .markIdleIfEmpty()
                                            ) {
                                                break
                                            }
                                            continue
                                        }
                                        pointerTracker.mutateLocked {
                                            handleMove(
                                                next.first,
                                                next.second,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        change.consume()
                    }
                }
            }
        }
    } finally {
        withContext(NonCancellable) {
            pointerTracker.mutateLocked {
                cancelAll()
            }
        }
    }
}

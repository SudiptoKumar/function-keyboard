/*
 * Copyright (C) 2026 The Function Keyboard Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 */

package io.github.sudiptokumar.functionkeyboard.ime.voice

import io.github.sudiptokumar.functionkeyboard.ime.nlp.SuggestionRequestGate
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Job

/**
 * Gate round 10 regressions: watchdog recovery from a wedged
 * native session (H1), watchdog races against a newer session
 * (M1), yield only when caught up (M2, also in
 * VoiceDictationTest), and synchronous suggestion clear
 * ordering (M7).
 */
class VoiceGateRound10Test : FunSpec({

    test("watchdog covers every native call kind") {
        val kinds = VoiceNativeCallTracker.Kind.entries
        kinds.size shouldBe 7
        for (kind in kinds) {
            val tracker = VoiceNativeCallTracker()
            tracker.begin(generation = 3, kind = kind, nowMs = 1_000)
            val limit = VoiceNativeCallTracker.timeoutMs(kind)
            tracker.stalled(3, 1_000 + limit) shouldBe null
            tracker.stalled(3, 1_001 + limit)?.kind shouldBe kind
        }
    }

    test("watchdog never fires on another generation") {
        val tracker = VoiceNativeCallTracker()
        tracker.begin(
            generation = 4,
            kind = VoiceNativeCallTracker.Kind.PUSH,
            nowMs = 0,
        )
        // Old watchdog, new session's call: not a stall for gen 3.
        tracker.stalled(3, 10_000_000) shouldBe null
        tracker.stalled(4, 10_000_000)?.generation shouldBe 4
    }

    test("late return cannot clear a newer session entry") {
        val tracker = VoiceNativeCallTracker()
        val wedgedToken = tracker.begin(
            generation = 3,
            kind = VoiceNativeCallTracker.Kind.FINISH,
            nowMs = 0,
        )
        // Recovery happened; the next session registers its call.
        val nextToken = tracker.begin(
            generation = 5,
            kind = VoiceNativeCallTracker.Kind.LOAD,
            nowMs = 30_000,
        )
        // The wedged call finally returns: it must not clear
        // the recovered session's watchdog entry.
        tracker.end(wedgedToken)
        tracker.inFlight()?.token shouldBe nextToken
        tracker.stalled(5, 30_000 + 25_001)?.kind shouldBe
            VoiceNativeCallTracker.Kind.LOAD
    }

    test("wedged older session cannot overwrite newer entry") {
        val tracker = VoiceNativeCallTracker()
        tracker.begin(
            generation = 5,
            kind = VoiceNativeCallTracker.Kind.PUSH,
            nowMs = 1_000,
        )
        // The abandoned gen-3 thread wakes and makes another
        // native call (its finally frees): not installed.
        tracker.begin(
            generation = 3,
            kind = VoiceNativeCallTracker.Kind.FREE,
            nowMs = 2_000,
        )
        tracker.inFlight()?.generation shouldBe 5
    }

    test("recovery claimed once, error only with no newer session") {
        VoiceWatchdogRecovery.shouldRecover(
            finished = false, wedged = false,
        ) shouldBe true
        VoiceWatchdogRecovery.shouldRecover(
            finished = true, wedged = false,
        ) shouldBe false
        VoiceWatchdogRecovery.shouldRecover(
            finished = false, wedged = true,
        ) shouldBe false
        // Claim advanced generation 3 to dead generation 4.
        VoiceWatchdogRecovery.shouldDeliverError(
            currentGeneration = 4, recoveryGeneration = 4,
        ) shouldBe true
        // User already tapped mic again (generation 5): the
        // watchdog error must not overwrite the new session.
        VoiceWatchdogRecovery.shouldDeliverError(
            currentGeneration = 5, recoveryGeneration = 4,
        ) shouldBe false
    }

    test("wedged session leaves joins but stays counted") {
        val registry = VoiceSessionRegistry<String>()
        val wedgedJob = Job()
        val liveJob = Job()
        registry.installCurrent("wedged")
        registry.setCurrentJob("wedged", wedgedJob)
        registry.registerDetached("wedged", wedgedJob)
        registry.registerDetached("live", liveJob)
        // Watchdog retirement (round 11): the wedged control is
        // out of current and detached, so the next start never
        // joins it, but it stays active/counted for scoped
        // download/delete waits until its job completes.
        registry.retireWedged("wedged", wedgedJob)
        registry.current shouldBe null
        registry.detachedEntries().map { it.first } shouldBe
            listOf("live")
        registry.activeControls().contains("wedged") shouldBe true
        registry.controlsUsing(setOf("bn")) {
            if (it == "wedged") setOf("bn") else emptySet()
        } shouldBe listOf("wedged")
        // Job finally completes: completion cleanup removes it.
        wedgedJob.complete()
        registry.activeControls().contains("wedged") shouldBe false
        liveJob.cancel()
    }

    test("clear beats earlier suggest, later suggest wins again") {
        val gate = SuggestionRequestGate()
        val first = gate.beginRequest()
        gate.isLatest(first) shouldBe true
        gate.isCleared() shouldBe false
        // Password field: clear must beat the in-flight search
        // even when it finishes afterwards, same millisecond or
        // not (sequence, not wall clock).
        gate.clear()
        gate.isLatest(first) shouldBe false
        gate.isCleared() shouldBe true
        // Next field's suggest is latest at once, but the strip
        // stays cleared until its results actually apply
        // (round 11): beginning a request must not let
        // clipboard/prefs assembly refill the cleared strip.
        val second = gate.beginRequest()
        gate.isLatest(second) shouldBe true
        gate.isLatest(first) shouldBe false
        gate.isCleared() shouldBe true
        var published = false
        gate.publishIfLatest(second) { published = true } shouldBe
            true
        published shouldBe true
        gate.isCleared() shouldBe false
        // A clear sequence never applies as a request, and a
        // request begun before a clear stays refused.
        val clearSeq = gate.clear()
        gate.isLatest(clearSeq) shouldBe false
        gate.publishIfLatest(clearSeq) { } shouldBe false
        val third = gate.beginRequest()
        gate.clear()
        gate.publishIfLatest(third) { } shouldBe false
        gate.isCleared() shouldBe true
    }
})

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

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * Gate 3/6 round-3 regressions: detached tail vs repeat session,
 * quiet speech from the first chunk, detached suffix position,
 * exact-prefix revision, error salvage, queue drops, download
 * locks, cursor fallback, test-voice finalize, and the lows.
 * Wiring tests read the production sources so a pure-logic fix
 * that is not actually connected fails here.
 */
class VoiceGateRound3Test : FunSpec({

    fun source(path: String): String {
        val candidates = listOf(
            File("src/main/$path"),
            File("app/src/main/$path"),
        )
        return candidates.first { it.isFile }.readText()
    }

    test("H-A new session queues behind detached tail, never cancels it") {
        val manager = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/OfflineVoiceManager.kt",
        )
        // Start consults the detached registry, joins every
        // detached job, and only cancels a merely-listening
        // superseded session.
        manager.contains("detachedEntrySnapshot()") shouldBe true
        // Abandonable join (round 10 H1): queues behind every
        // detached tail, skipping only a watchdog-wedged one.
        manager.contains(
            "for ((joinControl, joinJob) in joinJobs)",
        ) shouldBe true
        manager.contains("!joinControl.wedged") shouldBe true
        manager.contains("registerDetached(previousControl") shouldBe true
        manager.contains("previousControl.stopRequested") shouldBe true
        // The old bug: cancelling the previous job whenever the
        // (already cleared) current control was not detached.
        manager.contains(
            "if (previousControl?.detachedFinalize != true)",
        ) shouldBe false
        // Mic start is gated: guards/cursor capture in onStarted,
        // invoked inside the session mutex after the joins.
        manager.contains("onStarted()") shouldBe true
        val controller = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/keyboard3/ImeController.kt",
        )
        controller.contains("val onStarted") shouldBe true
        controller.contains("voiceGuardSlot.set(guardHandler)") shouldBe
            true
        // Guard installation happens in onStarted, not at tap time:
        // it appears after the onStarted definition.
        (controller.indexOf("voiceGuardSlot.set(guardHandler)") >
            controller.indexOf("val onStarted")) shouldBe true
        // Identity-guarded error/cancel paths.
        manager.contains("fun showErrorIfCurrent") shouldBe true
        manager.contains("fun failCurrentSession") shouldBe true
        manager.contains("fun cancelSessionIfCurrent") shouldBe true
        controller.contains("failCurrentSession") shouldBe true
        controller.contains("showErrorIfCurrent") shouldBe true
    }

    test("H-B quiet speech from the first chunk is speech") {
        for (rms in listOf(90.0, 110.0, 150.0)) {
            val onset = VoiceSpeechOnset()
            // First chunk ever: speech, not its own noise floor.
            onset.feed(rms) shouldBe true
            onset.speechSeen shouldBe true
            onset.threshold shouldBe 60.0
            // Continued quiet speech stays speech.
            repeat(20) { onset.feed(rms) shouldBe true }
        }
        // Quiet intro then quiet speech.
        val quiet = VoiceSpeechOnset()
        repeat(10) { quiet.feed(30.0) shouldBe false }
        quiet.feed(95.0) shouldBe true
        // A breath-level pause after speech does not teach the
        // floor up against the next quiet word.
        val breath = VoiceSpeechOnset()
        breath.feed(120.0) shouldBe true
        // Gate round 4 M3: RMS 85 is quiet speech now.
        breath.feed(85.0) shouldBe true
        breath.feed(110.0) shouldBe true
        // Silence endpoint: loud first chunk is not the floor, so
        // quieter speech after it is not silence.
        val endpoint = VoiceSilenceEndpoint()
        endpoint.feed(4000.0, true, true, false) shouldBe false
        repeat(9) {
            endpoint.feed(200.0, true, false, false) shouldBe false
        }
        repeat(9) {
            endpoint.feed(40.0, true, false, false) shouldBe false
        }
        endpoint.feed(40.0, true, false, false) shouldBe true
    }

    test("H-B language ID attempts by elapsed, no stall or roll loss") {
        // Buffer capped by pre-roll roll, elapsed keeps growing:
        // the attempt still fires.
        VoiceLidBuffer.shouldDetect(
            bufferedSamples = 48000, speechSeen = true,
            silenceChunks = 0, stopRequested = false,
            elapsedSamples = 96000, nextDetectAtElapsed = 96000,
        ) shouldBe true
        VoiceLidBuffer.shouldDetect(
            bufferedSamples = 48000, speechSeen = true,
            silenceChunks = 0, stopRequested = false,
            elapsedSamples = 80000, nextDetectAtElapsed = 96000,
        ) shouldBe false
        // No speech seen: elapsed alone never detects silence.
        VoiceLidBuffer.shouldDetect(
            bufferedSamples = 48000, speechSeen = false,
            silenceChunks = 0, stopRequested = false,
            elapsedSamples = 960000, nextDetectAtElapsed = 96000,
        ) shouldBe false
        VoiceLidBuffer.nextAttemptAt(96000) shouldBe 112000L
        val manager = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/OfflineVoiceManager.kt",
        )
        manager.contains("nextDetectAtElapsed") shouldBe true
        manager.contains("FIRST_ATTEMPT_AFTER_ONSET_SAMPLES") shouldBe true
        // Speech-like audio is never rolled.
        manager.contains("while (!onset.speechSeen &&") shouldBe true
    }

    test("H-C same-field reopen preserves session, suffix at original place") {
        val service = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "FlorisImeService.kt",
        )
        service.contains("editorStartDecision") shouldBe true
        service.contains("VoiceEditorStartTracker") shouldBe true
        service.contains("isDetachedFinalizePending") shouldBe true
        // Anchor location: typing before shifts, typing after does not.
        VoiceDetachedInsert.locateAnchorEnd(
            textAround = "XXhello world",
            aroundStartOffset = 0,
            anchor = "hello",
            originalEnd = 5,
        ) shouldBe 7
        VoiceDetachedInsert.locateAnchorEnd(
            textAround = "helloXX world",
            aroundStartOffset = 0,
            anchor = "hello",
            originalEnd = 5,
        ) shouldBe 5
        // Anchor gone: no insert into a guessed place.
        VoiceDetachedInsert.locateAnchorEnd(
            textAround = "goodbye world",
            aroundStartOffset = 0,
            anchor = "hello",
            originalEnd = 5,
        ) shouldBe null
        // Cursor restore: after the insert shifts, before stays,
        // at the insert end follows the suffix.
        VoiceDetachedInsert.restoredCursor(10, 5, 6, false) shouldBe 16
        VoiceDetachedInsert.restoredCursor(2, 5, 6, false) shouldBe 2
        VoiceDetachedInsert.restoredCursor(5, 5, 6, true) shouldBe 11
        VoiceDetachedInsert.restoredCursor(5, 5, 6, false) shouldBe 5
        val controller = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/keyboard3/ImeController.kt",
        )
        controller.contains("commitDetachedRevision") shouldBe true
        controller.contains("locateAnchorEnd") shouldBe true
        controller.contains("restoredCursor") shouldBe true
        controller.contains("detachedAnchor") shouldBe true
    }

    test("medium exact-prefix revision, word diff, no fragment space") {
        // Fragment completion gains no space.
        VoiceDetachedTail.revision("hello worlds", "hello world") shouldBe
            VoiceDetachedTail.Revision(0, "s")
        VoiceDetachedTail.revision("hello world.", "hello world") shouldBe
            VoiceDetachedTail.Revision(0, ".")
        // New word keeps the final's own single space.
        VoiceDetachedTail.revision("hello world now", "hello world") shouldBe
            VoiceDetachedTail.Revision(0, " now")
        // Fragment completion is an exact prefix: no space added.
        VoiceDetachedTail.revision("hello world now", "hello wor") shouldBe
            VoiceDetachedTail.Revision(0, "ld now")
        // Last-word revision replaces the wrong word.
        VoiceDetachedTail.revision("hello world now", "hello wurld") shouldBe
            VoiceDetachedTail.Revision(5, "world now")
        // Shorter final removes the revised tail and its space.
        VoiceDetachedTail.revision("hello", "hello world") shouldBe
            VoiceDetachedTail.Revision(6, "")
        // Accumulated application (test voice) never duplicates.
        VoiceDetachedTail.applyToAccumulated(
            "first. hello wor", "hello wor", "hello world now",
        ) shouldBe "first. hello world now"
        VoiceDetachedTail.applyToAccumulated(
            "hello world", "hello world", "hello worlds",
        ) shouldBe "hello worlds"
    }

    test("medium error salvage, queue drop notice, reader join") {
        val manager = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/OfflineVoiceManager.kt",
        )
        // Queued audio decoded and partial committed on error.
        manager.contains("chunkQueue.poll(0)") shouldBe true
        manager.contains("finishSegment(deliver = false)") shouldBe true
        manager.contains("tracker.currentPartial") shouldBe true
        // Language-ID failure falls back instead of discarding.
        manager.contains("language detection unavailable") shouldBe true
        // Drops logged, noticed in the bar, and in the result.
        manager.contains("reportDroppedChunks()") shouldBe true
        manager.contains("DROP_NOTICE_TEXT") shouldBe true
        manager.contains("droppedChunksAtEnd") shouldBe true
        val queue = VoiceChunkQueue(capacityChunks = 2)
        queue.offer(shortArrayOf(1))
        queue.offer(shortArrayOf(2))
        queue.offer(shortArrayOf(3))
        queue.droppedChunks shouldBe 1
        // Reader joined before recorder release (round 4 M5;
        // round 11 release is reader-dead-only, never under a
        // live reader).
        manager.contains("reader.join(2_000)") shouldBe true
        (manager.indexOf("reader.join(2_000)") <
            manager.indexOf("owner?.releaseIfReaderDead()")) shouldBe
            true
        manager.contains("forceRelease") shouldBe false
    }

    test("medium download and delete wait for detached dictation") {
        val downloads = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/VoiceDownloadManager.kt",
        )
        downloads.contains("OfflineVoiceManager.awaitVoiceIdleFor(keys)") shouldBe
            true
        downloads.contains("isDetachedFinalizePending") shouldBe true
        // Dictation refuses packs being downloaded/deleted.
        val manager = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/OfflineVoiceManager.kt",
        )
        manager.contains("VoiceDownloadManager.isBusy") shouldBe true
        manager.contains("suspend fun awaitVoiceIdleFor") shouldBe true
    }

    test("medium cursor fallback, stale echo expiry and resync") {
        val service = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "FlorisImeService.kt",
        )
        service.contains("override fun onUpdateSelection") shouldBe true
        service.contains("shouldProcessSelection") shouldBe true
        val controller = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/keyboard3/ImeController.kt",
        )
        controller.contains("getExtractedSelection") shouldBe true
        controller.contains("isLatestExpected") shouldBe true
        // Expired echoes no longer read as self-induced.
        var now = 0L
        val guard = VoiceSelectionGuard(nowMs = { now })
        guard.expectCursor(10)
        now = 3_000L
        guard.decide(10, 10) shouldBe
            VoiceSelectionGuard.Decision.USER_MOVE
        // Duplicate anchor + selection report of one echo is one
        // self-induced update; later the same place is a move.
        val dup = VoiceSelectionGuard(nowMs = { now })
        dup.expectCursor(12)
        dup.decide(12, 12) shouldBe
            VoiceSelectionGuard.Decision.SELF_INDUCED
        dup.decide(12, 12) shouldBe
            VoiceSelectionGuard.Decision.SELF_INDUCED
        now += 1_000L
        dup.decide(12, 12) shouldBe
            VoiceSelectionGuard.Decision.USER_MOVE
    }

    test("medium test-voice finalize suffix, rotation preserved") {
        val screen = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "app/settings/voice/VoiceScreen.kt",
        )
        screen.contains("VoiceTestUiState") shouldBe true
        screen.contains("applyToAccumulated") shouldBe true
        screen.contains("testFinalized") shouldBe true
        screen.contains("Finishing previous voice test") shouldBe true
    }

    test("lows hardware editing only, cap partial, composing downgrade") {
        VoiceHardwareKeyInterrupt.shouldInterrupt(true, true) shouldBe true
        VoiceHardwareKeyInterrupt.shouldInterrupt(true, false) shouldBe false
        val controller = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/keyboard3/ImeController.kt",
        )
        controller.contains("isEditingHardwareKey") shouldBe true
        controller.contains("KEYCODE_VOLUME") shouldBe false
        // Composing downgrade clears stale composing text.
        controller.contains("newMode != composingMode") shouldBe true
        val manager = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/OfflineVoiceManager.kt",
        )
        // Cap/drop notices keep the partial in state.
        manager.contains("preservePartial = true") shouldBe true
        manager.contains("lastStatePartial") shouldBe true
    }
})

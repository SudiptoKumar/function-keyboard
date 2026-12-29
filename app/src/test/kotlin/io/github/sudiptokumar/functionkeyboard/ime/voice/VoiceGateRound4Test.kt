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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job

/**
 * Gate 3/5/6 round-4 regressions (3 high, 5 medium, lows).
 * Behavioral tests against the pure decision/state classes the
 * manager, IME service, controller and settings screen actually
 * run; no source-text assertions.
 */
class VoiceGateRound4Test : FunSpec({

    test("H1 stop during recorder startup drains then reader exits") {
        // Stop already requested when the first read returns
        // samples: samples are delivered, and after the bounded
        // drain the reader must exit instead of holding the mic.
        var drain = 0
        var outcome: VoiceMicRead.Outcome
        do {
            drain++
            outcome = VoiceMicRead.classify(
                read = 1600,
                stopRequested = true,
                cancelled = false,
                zeroReads = 0,
                maxZeroReads = 50,
                drainChunksAfterStop = drain,
            )
            outcome.kind shouldBe VoiceMicRead.Kind.SAMPLES
            outcome.samples shouldBe 1600
        } while (!outcome.exitAfter)
        drain shouldBe VoiceMicRead.MAX_DRAIN_CHUNKS_AFTER_STOP
        // Stopped recorder returning an error code exits at once.
        VoiceMicRead.classify(
            read = -3, stopRequested = true, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
        ).exitAfter shouldBe true
        // Cancel exits at once and delivers nothing.
        val cancelled = VoiceMicRead.classify(
            read = 1600, stopRequested = true, cancelled = true,
            zeroReads = 0, maxZeroReads = 50,
        )
        cancelled.kind shouldBe VoiceMicRead.Kind.CANCELLED
        cancelled.samples shouldBe 0
        cancelled.exitAfter shouldBe true
        // Normal listening never exits.
        VoiceMicRead.classify(
            read = 1600, stopRequested = false, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
        ).exitAfter shouldBe false
    }

    test("H2 next segment with no partial still delivers") {
        val tracker = VoiceSegmentTracker()
        tracker.beginSegment()
        tracker.onPartial("first") shouldBe "first"
        tracker.onEndpoint("first.") shouldBe "first."
        // Duplicate delivery inside the same segment is refused.
        tracker.onStop("first.") shouldBe null
        // Explicit boundary: next native segment produces no
        // partial at all (committed words only / empty partial).
        tracker.beginSegment()
        tracker.onPartial("") shouldBe null
        tracker.onEndpoint("second.") shouldBe "second."
        tracker.deliveredSegments shouldBe 2
        // And a third, identical, no-partial segment.
        tracker.beginSegment()
        tracker.onStop("second.") shouldBe "second."
        tracker.deliveredSegments shouldBe 3
    }

    test("H3 ambiguous fieldId 0 needs strong identity or proof") {
        val previous = VoiceEditorIdentity(
            packageName = "com.example",
            fieldId = 0,
            inputType = 1,
        )
        val sameLooking = previous.copy()
        // Same looks, no proof: refuse, restart or detached alike.
        VoiceEditorPreservation.shouldPreserve(
            previous, sameLooking, restarting = true,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe false
        VoiceEditorPreservation.shouldPreserve(
            previous, sameLooking, restarting = false,
            detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe false
        // Anchor proof preserves.
        VoiceEditorPreservation.shouldPreserve(
            previous, sameLooking, restarting = false,
            detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe true
        // Round 5/6: an empty field is not identity; the dead
        // EMPTY_FIELD proof is gone, no proof means refuse.
        VoiceEditorPreservation.shouldPreserve(
            previous, sameLooking, restarting = false,
            detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe false
        // Strong identity (view identity, or field name + hint).
        val withView = previous.copy(viewIdentity = "view-7")
        VoiceEditorPreservation.shouldPreserve(
            withView, withView.copy(), restarting = true,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe true
        val named = previous.copy(
            fieldName = "message", hintText = "Message",
        )
        VoiceEditorPreservation.shouldPreserve(
            named, named.copy(), restarting = true,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe true
        // Conflicting identity refuses even with proof.
        VoiceEditorPreservation.shouldPreserve(
            named, named.copy(hintText = "Search"),
            restarting = false, detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe false
        // Real field id: exact match preserves, mismatch refuses.
        val real = previous.copy(fieldId = 42)
        VoiceEditorPreservation.shouldPreserve(
            real, real.copy(), restarting = true,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe true
        VoiceEditorPreservation.shouldPreserve(
            real, real.copy(fieldId = 43), restarting = true,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe false
        VoiceEditorPreservation.shouldPreserve(
            real, real.copy(fieldId = 0), restarting = true,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe false
        // Normal reopen never preserves; other package never does.
        VoiceEditorPreservation.shouldPreserve(
            real, real.copy(), restarting = false,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe false
        VoiceEditorPreservation.shouldPreserve(
            real, real.copy(packageName = "com.other"),
            restarting = true, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe false
        // Token second line: field name change refuses commit.
        val token = VoiceEditorToken(
            packageName = "com.example", fieldId = 0, inputType = 1,
            isPassword = false, fieldName = "message", sessionId = 9,
        )
        token.canCommitInto(token.copy()) shouldBe true
        token.canCommitInto(token.copy(fieldName = "search")) shouldBe
            false
    }

    test("H3 anchor proof checks extracted text and empty field") {
        val anchor = "hello world, this is dictation"
        val proof = VoiceAnchorProof(anchor, anchor.length, false)
        VoiceAnchorProofCheck.proofFor(
            proof, anchor, 0, anchor.length, anchor.length,
        ) shouldBe VoiceAnchorProofCheck.Proof.ANCHOR_MATCH
        // Round 5: a short anchor is not identity, exact match
        // or not.
        VoiceAnchorProofCheck.proofFor(
            VoiceAnchorProof("hello world", 11, false),
            "hello world", 0, 11, 11,
        ) shouldBe VoiceAnchorProofCheck.Proof.NONE
        // Different field with different text: no proof.
        VoiceAnchorProofCheck.proofFor(
            proof, "search terms", 0, 0, 0,
        ) shouldBe VoiceAnchorProofCheck.Proof.NONE
        // No extracted text: no proof, never a guess.
        VoiceAnchorProofCheck.proofFor(
            proof, null, 0, 11, 11,
        ) shouldBe VoiceAnchorProofCheck.Proof.NONE
        // Round 5: empty anchor / empty field proves nothing.
        val emptyProof = VoiceAnchorProof("", 0, true)
        VoiceAnchorProofCheck.proofFor(
            emptyProof, "", 0, 0, 0,
        ) shouldBe VoiceAnchorProofCheck.Proof.NONE
        VoiceAnchorProofCheck.proofFor(
            emptyProof, "typed meanwhile", 0, 15, 15,
        ) shouldBe VoiceAnchorProofCheck.Proof.NONE
        VoiceAnchorProofCheck.proofFor(
            VoiceAnchorProof("", 0, false), "", 0, 0, 0,
        ) shouldBe VoiceAnchorProofCheck.Proof.NONE
    }

    test("M1 salvage plan decodes buffered and queued audio") {
        // No native session: buffered + queued decode with
        // detected, then LID best guess, then fallback.
        VoiceSalvagePlanner.plan(
            hasNativeSession = false,
            bufferedSamples = 16000,
            queuedSamples = 3200,
            detectedCode = "bn",
            fallbackCode = "en",
            lidBestGuess = "hi",
        ) shouldBe VoiceSalvagePlanner.Plan.Decode(
            19200, listOf("bn", "hi", "en"),
        )
        // Detection never ran: LID best guess before fallback.
        VoiceSalvagePlanner.plan(
            hasNativeSession = false,
            bufferedSamples = 0,
            queuedSamples = 8000,
            detectedCode = null,
            fallbackCode = "en",
            lidBestGuess = "bn",
        ) shouldBe VoiceSalvagePlanner.Plan.Decode(
            8000, listOf("bn", "en"),
        )
        // Nothing decodable: visible partial only.
        VoiceSalvagePlanner.plan(
            hasNativeSession = false,
            bufferedSamples = 0,
            queuedSamples = 0,
            detectedCode = null,
            fallbackCode = "en",
            lidBestGuess = null,
        ) shouldBe VoiceSalvagePlanner.Plan.PartialOnly
    }

    test("M2 anchor tracked from segment start, distance sanity") {
        val tracker = VoiceAnchorTracker()
        tracker.captureAtStart("Dear team, ", fieldEmpty = false)
        tracker.onCommitted("hello")
        tracker.anchor shouldBe "Dear team, hello"
        // Visible partial extends proof without mutating anchor.
        tracker.anchorWithPartial(" world") shouldBe
            "Dear team, hello world"
        tracker.anchor shouldBe "Dear team, hello"
        // A later cursor move cannot change the tracked anchor:
        // there is no finalize-time re-read in this state.
        tracker.onCommitted(" world.")
        tracker.anchor shouldBe "Dear team, hello world."
        // Empty field at start.
        val empty = VoiceAnchorTracker()
        empty.captureAtStart("", fieldEmpty = true)
        empty.anchor shouldBe ""
        empty.fieldWasEmpty shouldBe true
        empty.onCommitted("hi")
        empty.fieldWasEmpty shouldBe false

        // Distance sanity: far duplicate occurrence refuses,
        // near shifted occurrence matches.
        val farText = "hello" + "x".repeat(6000) + "hello"
        VoiceDetachedInsert.locateAnchorEnd(
            farText, 0, "hello", originalEnd = 5,
        ) shouldBe 5
        VoiceDetachedInsert.locateAnchorEnd(
            "x".repeat(6000) + "hello", 0, "hello",
            originalEnd = 5,
        ) shouldBe null
        VoiceDetachedInsert.locateAnchorEnd(
            "typed hello", 0, "hello", originalEnd = 5,
        ) shouldBe 11
        // Empty anchor requires still-empty field at position 0.
        VoiceDetachedInsert.locateAnchorEnd(
            "", 0, "", originalEnd = 0, fieldIsEmpty = true,
        ) shouldBe 0
        VoiceDetachedInsert.locateAnchorEnd(
            "typed", 0, "", originalEnd = 0, fieldIsEmpty = false,
        ) shouldBe null
        VoiceDetachedInsert.locateAnchorEnd(
            "", 0, "", originalEnd = 3, fieldIsEmpty = true,
        ) shouldBe null
    }

    test("M3 quiet RMS 70-89 speech, adaptive floor capped") {
        for (rms in listOf(70.0, 80.0, 89.0)) {
            val onset = VoiceSpeechOnset()
            repeat(10) { onset.feed(30.0) shouldBe false }
            onset.threshold shouldBe 60.0
            onset.feed(rms) shouldBe true
            onset.speechSeen shouldBe true
            // Speech-like chunks keep firing, never rolled.
            repeat(20) { onset.feed(rms) shouldBe true }
        }
        // First chunk quiet speech, no floor learned yet.
        VoiceSpeechOnset().feed(70.0) shouldBe true
        // Floor learns only at or below 50: RMS 55 room noise
        // does not teach, threshold stays at the absolute 60.
        val room = VoiceSpeechOnset()
        repeat(20) { room.feed(55.0) shouldBe false }
        room.threshold shouldBe 60.0
        room.feed(70.0) shouldBe true
        // Learned floor 50: threshold 75 (x1.5), cap 120.
        val noisy = VoiceSpeechOnset()
        repeat(20) { noisy.feed(50.0) shouldBe false }
        noisy.threshold shouldBe 75.0
        noisy.feed(80.0) shouldBe true
        VoiceSpeechOnset.MAX_THRESHOLD shouldBe 120.0
        VoiceSpeechOnset.MIN_THRESHOLD shouldBe 60.0
    }

    test("M4 scoped wait and cancel by claimed packs only") {
        val registry = VoiceSessionRegistry<String>()
        val jobA = Job()
        val jobB = Job()
        registry.installCurrent("bn-session")
        registry.setCurrentJob("bn-session", jobA)
        registry.installCurrent("en-session")
        registry.setCurrentJob("en-session", jobB)
        val packs = mapOf(
            "bn-session" to setOf("bn", "helpers"),
            "en-session" to setOf("en", "helpers"),
        )
        // Delete/download of bn waits only for the bn session.
        registry.jobsUsing(setOf("bn")) { packs[it].orEmpty() } shouldBe
            listOf(jobA)
        // Helpers claim waits for everyone using helpers.
        registry.jobsUsing(setOf("helpers")) {
            packs[it].orEmpty()
        }.toSet() shouldBe setOf(jobA, jobB)
        // Unrelated claim waits for nobody: no starvation.
        registry.jobsUsing(setOf("hi")) { packs[it].orEmpty() } shouldBe
            emptyList()
        // Installed controls count before/without a job (claim race).
        registry.controlsUsing(setOf("bn")) {
            packs[it].orEmpty()
        } shouldBe listOf("bn-session")
        jobA.cancel()
        jobB.cancel()
    }

    test("M5 wedged reader ownership blocks next recorder") {
        val ownership = VoiceRecorderOwnership()
        var readerAlive = true
        var releases = 0
        val wedged = VoiceRecorderOwnership.Owner(
            isReaderAlive = { readerAlive },
            releaseRecorder = { releases++ },
        )
        ownership.claim(wedged) shouldBe true
        val next = VoiceRecorderOwnership.Owner(
            isReaderAlive = { false },
            releaseRecorder = { },
        )
        // Next recorder cannot claim while wedged reader lives.
        ownership.claim(next) shouldBe false
        ownership.pendingOwner() shouldBe wedged
        // No release-while-read (round 11): refused while the
        // reader lives, nothing released.
        wedged.releaseIfReaderDead() shouldBe false
        releases shouldBe 0
        wedged.released shouldBe false
        // Still pending until the reader actually dies.
        ownership.pendingOwner() shouldBe wedged
        ownership.claim(next) shouldBe false
        readerAlive = false
        // Exactly once after the reader dies.
        wedged.releaseIfReaderDead() shouldBe true
        wedged.releaseIfReaderDead() shouldBe true
        releases shouldBe 1
        ownership.clearIfDone(wedged) shouldBe true
        ownership.pendingOwner() shouldBe null
        ownership.claim(next) shouldBe true
    }

    test("low rotation preserves partial, commit lands once") {
        // Rotation: restarting same field preserves when the
        // committed anchor alone proves it, even though
        // rotation dropped the composing partial (round 5).
        val identity = VoiceEditorIdentity(
            packageName = "com.example", fieldId = 0, inputType = 1,
        )
        val committed = "Dear team, the meeting moved"
        val proof = VoiceAnchorProof(
            anchor = committed + " hello wor",
            originalEnd = committed.length + 10,
            fieldWasEmpty = false,
            committedAnchor = committed,
            committedEnd = committed.length,
        )
        val check = VoiceAnchorProofCheck.proofFor(
            proof, committed, 0, committed.length, committed.length,
        )
        check shouldBe VoiceAnchorProofCheck.Proof.ANCHOR_MATCH
        VoiceEditorPreservation.shouldPreserve(
            identity, identity.copy(), restarting = true,
            detachedPending = false, proof = check,
        ) shouldBe true
        // Partial survives in the tracker and commits once; the
        // detached final then revises it without duplication.
        val tracker = VoiceSegmentTracker()
        tracker.beginSegment()
        tracker.onPartial("hello wor") shouldBe "hello wor"
        tracker.onStop("hello world") shouldBe "hello world"
        tracker.onStop("hello world") shouldBe null
        VoiceDetachedTail.revision("hello world", "hello wor") shouldBe
            VoiceDetachedTail.Revision(0, "ld")
        // Test-voice rotation decision preserves transcript.
        VoiceTestLeaveDecision.decide(true) shouldBe
            VoiceTestLeaveDecision.Action.PRESERVE_ROTATION
    }

    test("low selection guard expiry and session scope") {
        var now = 0L
        val guard = VoiceSelectionGuard(nowMs = { now })
        guard.expectCursor(10)
        guard.isLatestExpected(10, 10) shouldBe true
        now = 3_000L
        // Expired latest echo no longer reads as ours.
        guard.isLatestExpected(10, 10) shouldBe false
        guard.decide(10, 10) shouldBe
            VoiceSelectionGuard.Decision.USER_MOVE
        // Clear resets duplicate memory too (session scope).
        val scoped = VoiceSelectionGuard(nowMs = { now })
        scoped.expectCursor(5)
        scoped.decide(5, 5) shouldBe
            VoiceSelectionGuard.Decision.SELF_INDUCED
        scoped.clear()
        scoped.decide(5, 5) shouldBe
            VoiceSelectionGuard.Decision.USER_MOVE
        scoped.isLatestExpected(5, 5) shouldBe false
        // A fresh session guard inherits nothing.
        VoiceSelectionGuard(nowMs = { now }).decide(5, 5) shouldBe
            VoiceSelectionGuard.Decision.USER_MOVE
    }

    test("low start validation refuses before supersede") {
        VoiceStartValidation.validate(
            hasMicPermission = false, packBusy = false,
            installed = true,
        ) shouldBe VoiceStartValidation.Failure.NO_MIC_PERMISSION
        VoiceStartValidation.validate(
            hasMicPermission = true, packBusy = true,
            installed = true,
        ) shouldBe VoiceStartValidation.Failure.PACK_BUSY
        VoiceStartValidation.validate(
            hasMicPermission = true, packBusy = false,
            installed = false,
        ) shouldBe VoiceStartValidation.Failure.NOT_INSTALLED
        VoiceStartValidation.validate(
            hasMicPermission = true, packBusy = false,
            installed = true,
        ) shouldBe VoiceStartValidation.Failure.NONE
    }

    test("low generation and detached registry atomic under race") {
        val registry = VoiceSessionRegistry<Int>()
        val threads = 8
        val perThread = 250
        val pool = Executors.newFixedThreadPool(threads)
        val latch = CountDownLatch(threads)
        val generations = java.util.Collections.synchronizedSet(
            mutableSetOf<Int>(),
        )
        repeat(threads) { thread ->
            pool.execute {
                repeat(perThread) { index ->
                    val control = thread * perThread + index
                    registry.withLock {
                        val gen = registry.nextGeneration()
                        generations.add(gen)
                        registry.installCurrent(control)
                        registry.registerDetached(control, Job())
                    }
                }
                latch.countDown()
            }
        }
        latch.await(30, TimeUnit.SECONDS) shouldBe true
        pool.shutdown()
        // Every generation unique, none reused or lost.
        generations.size shouldBe threads * perThread
        registry.generation shouldBe threads * perThread
        // Detached registration never lost under the race.
        registry.detachedControls().size shouldBe threads * perThread
        // Finish is identity-guarded: finishing a stale control
        // never clears the current one.
        val current = registry.current
        registry.finish(-1, Job())
        registry.current shouldBe current
    }

    test("low transcript clears on leave, stale callbacks rejected") {
        VoiceTestLeaveDecision.decide(false) shouldBe
            VoiceTestLeaveDecision.Action.CLEAR_AND_CANCEL
        val gate = VoiceTranscriptGate()
        val captured = gate.capture()
        gate.isCurrent(captured) shouldBe true
        // Rotation: no clear, callbacks still current.
        VoiceTestLeaveDecision.decide(true) shouldBe
            VoiceTestLeaveDecision.Action.PRESERVE_ROTATION
        gate.isCurrent(captured) shouldBe true
        // Leave: clear rejects the left session's callbacks,
        // including a detached final arriving afterwards.
        gate.clear()
        gate.isCurrent(captured) shouldBe false
        // A new test captures the new generation.
        gate.isCurrent(gate.capture()) shouldBe true
    }
})

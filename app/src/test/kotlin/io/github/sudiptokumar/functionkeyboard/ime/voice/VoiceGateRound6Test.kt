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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Gate 3/6 round-6 regressions (1 high, 3 medium, lows).
 * Behavioral tests against the pure decision/state classes the
 * manager, IME service, controller, download manager and
 * settings screen actually run; no source-text assertions.
 */
class VoiceGateRound6Test : FunSpec({

    test("H1 detached reopen needs anchor proof only") {
        // Empty composer: same package, real fieldId, name and
        // hint in every conversation of the app.
        val composer = VoiceEditorIdentity(
            packageName = "com.chat", fieldId = 42, inputType = 1,
            imeOptions = 4, fieldName = "message",
            hintText = "Message",
        )
        fun detached(
            previous: VoiceEditorIdentity,
            current: VoiceEditorIdentity,
            proof: VoiceAnchorProofCheck.Proof,
        ) = VoiceEditorPreservation.shouldPreserve(
            previous, current, restarting = false,
            detachedPending = true, proof = proof,
        )
        // Different conversation, empty composer, no anchor:
        // refuse, so the tail drops with a plain notice instead
        // of landing in the wrong conversation.
        detached(
            composer, composer.copy(),
            VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe false
        // Strong unique anchor proof preserves the same field.
        detached(
            composer, composer.copy(),
            VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe true
        // Round 7: view identity is neither proof nor veto for
        // a detached reopen. A colliding view identity on an
        // empty composer (same autofill id in another
        // conversation) still refuses without an anchor...
        val withView = composer.copy(viewIdentity = "view-7")
        detached(
            withView, withView.copy(),
            VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe false
        // ...and a conflicting view identity never overrides a
        // strong anchor match (recreated view, same field).
        detached(
            withView, withView.copy(viewIdentity = "view-9"),
            VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe true
        // A different real field id refuses even with proof.
        detached(
            composer, composer.copy(fieldId = 43),
            VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe false
        // FieldId / name / hint still preserve a true restart.
        VoiceEditorPreservation.shouldPreserve(
            composer, composer.copy(), restarting = true,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe true
        val namedZero = composer.copy(fieldId = 0)
        VoiceEditorPreservation.shouldPreserve(
            namedZero, namedZero.copy(), restarting = true,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe true
        detached(
            namedZero, namedZero.copy(),
            VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe false
        // No detached tail: a normal reopen never preserves.
        VoiceEditorPreservation.shouldPreserve(
            withView, withView.copy(), restarting = false,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe false
    }

    test("M1 bundle completeness recheck, empty plan included") {
        val required = listOf("en", "bn", "hi")
        VoiceBundleCompleteness.isComplete(
            required, setOf("en", "bn", "hi"),
            helpersInstalled = true,
        ) shouldBe true
        // Pack deleted while the frozen job waited: incomplete,
        // plain notice, no selection, no false installed.
        VoiceBundleCompleteness.isComplete(
            required, setOf("en", "bn"),
            helpersInstalled = true,
        ) shouldBe false
        // Helpers deleted while waiting: incomplete.
        VoiceBundleCompleteness.isComplete(
            required, setOf("en", "bn", "hi"),
            helpersInstalled = false,
        ) shouldBe false
        // Empty plan whose packs vanished while waiting.
        VoiceBundleCompleteness.isComplete(
            required, emptySet(), helpersInstalled = true,
        ) shouldBe false
        // Empty required set is never complete.
        VoiceBundleCompleteness.isComplete(
            emptyList(), emptySet(), helpersInstalled = true,
        ) shouldBe false
        VoiceBundleCompleteness.INCOMPLETE_TEXT shouldBe
            "Voice download incomplete. Try again."
    }

    test("M2 restart refusal normalized, both callbacks, no overwrite") {
        val tracker = VoiceEditorStartTracker()
        val field = VoiceEditorIdentity(
            packageName = "com.chat", fieldId = 0, inputType = 1,
            imeOptions = 4, fieldName = "message",
            hintText = "Message",
        )
        // Establish the field.
        tracker.onStartInput(
            field, restarting = false, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ).preserveSession shouldBe false
        val established = tracker.onStartInputView(
            field, restarting = false, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        established.sessionId shouldBe 1L
        tracker.establishedIdentity shouldBe field.normalized()

        // Rotation to a same-looking field with no proof and a
        // volatile IME flag flipped plus blank-vs-null hint:
        // normalized identity, refusal recorded at onStartInput,
        // previous identity not overwritten until the final
        // callback, and the view callback records it too.
        val lookalike = field.copy(
            fieldName = null, hintText = "  ",
            imeOptions = 4 or 0x02000000,
        )
        val startDecision = tracker.onStartInput(
            lookalike, restarting = true, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        startDecision.preserveSession shouldBe false
        startDecision.refusedRestart shouldBe true
        tracker.establishedIdentity shouldBe field.normalized()
        tracker.currentSessionId shouldBe 1L
        val viewDecision = tracker.onStartInputView(
            lookalike.copy(imeOptions = 4 or 0x10000000),
            restarting = true, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        viewDecision.preserveSession shouldBe false
        viewDecision.refusedRestart shouldBe true
        viewDecision.sessionId shouldBe 2L
        tracker.currentSessionId shouldBe 2L

        // Repeat extracting update for the refused, finalized
        // session: same session id, no re-decide, no cancel.
        val repeat = tracker.onExtractingVisibility(
            lookalike, detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        repeat.preserveSession shouldBe true
        repeat.sessionId shouldBe 2L
        repeat.refusedRestart shouldBe true

        // A later genuine restart of the same field is judged
        // fresh: the stale refusal never blocks it.
        tracker.onFinish()
        val restartStart = tracker.onStartInput(
            lookalike.copy(fieldName = "message"),
            restarting = true, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        )
        restartStart.preserveSession shouldBe true
        restartStart.refusedRestart shouldBe false
        val restartView = tracker.onStartInputView(
            lookalike.copy(fieldName = "message"),
            restarting = true, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        )
        restartView.preserveSession shouldBe true
        restartView.sessionId shouldBe 2L
    }

    test("M2 view-only refusal recorded, identity change between callbacks") {
        val tracker = VoiceEditorStartTracker()
        val field = VoiceEditorIdentity(
            packageName = "com.chat", fieldId = 42, inputType = 1,
            imeOptions = 4,
        )
        tracker.onStartInputView(
            field, restarting = false, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ).sessionId shouldBe 1L
        // View-only restart to a different field: refused and
        // recorded at the final callback itself.
        val other = field.copy(fieldId = 43)
        val refused = tracker.onStartInputView(
            other, restarting = true, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        refused.preserveSession shouldBe false
        refused.refusedRestart shouldBe true
        refused.sessionId shouldBe 2L
        // Identity changes between onStartInput and the view:
        // the view decides against the established previous
        // field, never against the pending one.
        tracker.onStartInput(
            other, restarting = true, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ).preserveSession shouldBe true
        val changed = tracker.onStartInputView(
            field, restarting = true, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        changed.preserveSession shouldBe false
        changed.refusedRestart shouldBe true
        changed.sessionId shouldBe 3L
    }

    test("M3 delete wait short and plain, published job cancels") {
        VoiceDeleteWait.TIMEOUT_MS shouldBe 60_000L
        (VoiceDeleteWait.TIMEOUT_MS < 12 * 60_000L) shouldBe true
        VoiceDeleteWait.WAITING_TEXT shouldBe
            "Waiting for voice to finish"
        VoiceDeleteWait.TIMEOUT_TEXT shouldBe
            "Delete did not finish. Try again."
        // The delete job lives in the published registry under
        // its row key, so the row Cancel button reaches it while
        // it waits; cancelling cleans the registry exactly once.
        val scope = CoroutineScope(Dispatchers.Default + Job())
        val jobs = VoiceJobRegistry<String>()
        var cleanups = 0
        var bodyRan = false
        // Deterministic start (round 11 CI flake): cancel only
        // after the body is actually running, otherwise cancel
        // can win the race on the Default pool and the body
        // never runs.
        val bodyStarted =
            java.util.concurrent.CountDownLatch(1)
        val waiting = scope.launch(start = CoroutineStart.LAZY) {
            bodyRan = true
            bodyStarted.countDown()
            kotlinx.coroutines.delay(60_000)
        }
        jobs.publish("bn-pack", waiting) { cleanups++ }
        jobs.contains("bn-pack") shouldBe true
        waiting.start()
        bodyStarted.await(
            5, java.util.concurrent.TimeUnit.SECONDS,
        ) shouldBe true
        jobs.get("bn-pack")?.cancel()
        runBlocking { waiting.join() }
        jobs.contains("bn-pack") shouldBe false
        cleanups shouldBe 1
        bodyRan shouldBe true
    }

    test("low progress atomic StateFlow update loses no entry") {
        // The actual holder the download manager uses for its
        // entries and revision: concurrent writers keep every
        // key, where read-modify-write on .value could drop one.
        val entries = VoiceAtomicState<Map<String, Int>>(emptyMap())
        val revision = VoiceAtomicState(0)
        val scope = CoroutineScope(Dispatchers.Default + Job())
        val writers = (1..32).map { i ->
            scope.launch {
                entries.update { it + ("pack-$i" to i) }
                revision.update { it + 1 }
            }
        }
        runBlocking { writers.forEach { it.join() } }
        entries.value.size shouldBe 32
        entries.flow.value.size shouldBe 32
        revision.value shouldBe 32
        entries.update { it - "pack-1" }
        entries.value.size shouldBe 31
    }

    test("low anchor owners finished filter includes current") {
        data class Owner(val generation: Int, val finished: Boolean)
        val active = Owner(1, finished = false)
        val done = Owner(2, finished = true)
        // Finished current session owns no anchor proof.
        VoiceAnchorOwners.activeGenerations(
            controls = listOf(active, done),
            current = done,
            generationOf = { it.generation },
            finishedOf = { it.finished },
        ) shouldBe setOf(1)
        // Unfinished current session is an owner.
        VoiceAnchorOwners.activeGenerations(
            controls = listOf(done),
            current = active,
            generationOf = { it.generation },
            finishedOf = { it.finished },
        ) shouldBe setOf(1)
        VoiceAnchorOwners.activeGenerations(
            controls = emptyList<Owner>(),
            current = null,
            generationOf = { it.generation },
            finishedOf = { it.finished },
        ) shouldBe emptySet()
    }

    test("low drain timestamp sample-accurate trim") {
        // Chunk straddling the stop+grace cutoff (stop 1050,
        // grace 150, cutoff 1200, chunk starts 1150): only the
        // 50 ms before the cutoff is kept, 800 samples at 16 kHz,
        // and the reader exits after delivering them.
        val straddle = VoiceMicRead.classify(
            read = 1600, stopRequested = true, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
            drainChunksAfterStop = 1,
            chunkStartedAtMs = 1_150, stopRequestedAtMs = 1_050,
        )
        straddle.kind shouldBe VoiceMicRead.Kind.SAMPLES
        straddle.samples shouldBe 800
        straddle.exitAfter shouldBe true
        // Chunk fully before the cutoff: kept whole.
        VoiceMicRead.classify(
            read = 1600, stopRequested = true, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
            drainChunksAfterStop = 1,
            chunkStartedAtMs = 1_000, stopRequestedAtMs = 1_050,
        ).samples shouldBe 1600
        // Chunk starting exactly at the cutoff: nothing kept.
        val atCutoff = VoiceMicRead.classify(
            read = 1600, stopRequested = true, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
            drainChunksAfterStop = 1,
            chunkStartedAtMs = 1_200, stopRequestedAtMs = 1_050,
        )
        atCutoff.kind shouldBe VoiceMicRead.Kind.STOPPED
        atCutoff.samples shouldBe 0
        atCutoff.exitAfter shouldBe true
        // Partial read straddling the cutoff trims to the read.
        VoiceMicRead.classify(
            read = 400, stopRequested = true, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
            drainChunksAfterStop = 1,
            chunkStartedAtMs = 1_190, stopRequestedAtMs = 1_050,
        ).samples shouldBe 160
        // No stop timestamp: drain behaviour only, no trim.
        VoiceMicRead.classify(
            read = 1600, stopRequested = true, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
            drainChunksAfterStop = 1,
            chunkStartedAtMs = 2_000, stopRequestedAtMs = 0,
        ).samples shouldBe 1600
    }

    test("low single progress base when helpers installed") {
        // Helpers already installed: bar starts at zero and the
        // pack owns the whole span.
        VoiceSingleProgress.base(helpersNeeded = false) shouldBe 0f
        VoiceSingleProgress.span(helpersNeeded = false) shouldBe 1f
        // Helpers missing: helper slice reserved as before.
        VoiceSingleProgress.base(helpersNeeded = true) shouldBe 0.15f
        VoiceSingleProgress.span(helpersNeeded = true) shouldBe 0.85f
    }

    test("low salvage fallbackCode preserved after delivery") {
        val salvage = VoiceSalvageState()
        salvage.bufferedAudio = FloatArray(16000)
        salvage.detectedCode = "bn"
        salvage.fallbackCode = "hi"
        salvage.clearAfterDelivery()
        salvage.bufferedAudio shouldBe null
        salvage.detectedCode shouldBe null
        salvage.fallbackCode shouldBe "hi"
        salvage.hasAudio shouldBe false
    }

    test("low dead EMPTY_FIELD proof removed") {
        VoiceAnchorProofCheck.Proof.entries.map { it.name } shouldBe
            listOf("ANCHOR_MATCH", "NONE")
    }
})

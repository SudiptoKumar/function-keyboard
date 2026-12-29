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

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Gate 3/6 round-5 regressions (1 high, 6 medium, lows).
 * Behavioral tests against the pure decision/state classes the
 * manager, IME service, controller, download manager and
 * settings screen actually run; no source-text assertions.
 */
class VoiceGateRound5Test : FunSpec({

    test("H3 empty and short anchors are not identity") {
        val identity = VoiceEditorIdentity(
            packageName = "com.example", fieldId = 0, inputType = 1,
        )
        fun preserve(proof: VoiceAnchorProof, text: String): Boolean {
            val check = VoiceAnchorProofCheck.proofFor(
                proof, text, 0, text.length, text.length,
            )
            return VoiceEditorPreservation.shouldPreserve(
                identity, identity.copy(), restarting = false,
                detachedPending = true, proof = check,
            )
        }
        // Same-field reopen of an empty field: tail drops
        // rather than landing in a possibly wrong empty field.
        preserve(VoiceAnchorProof("", 0, true), "") shouldBe false
        // Short anchor exact match in another field: refuse.
        preserve(
            VoiceAnchorProof("hi there", 8, false), "hi there",
        ) shouldBe false
        // Long but not varied: refuse.
        preserve(
            VoiceAnchorProof("aaaaaaaaaaaaaaaaaaaa", 20, false),
            "aaaaaaaaaaaaaaaaaaaa",
        ) shouldBe false
        preserve(
            VoiceAnchorProof("ha ha ha ha ha ha ha", 20, false),
            "ha ha ha ha ha ha ha",
        ) shouldBe false
        // Long, varied, but repeated in the field: ambiguous.
        val repeated = "the meeting moved to Friday"
        preserve(
            VoiceAnchorProof(repeated, repeated.length, false),
            "$repeated and $repeated",
        ) shouldBe false
        // Long, varied, unique: preserve.
        val strong = "Dear team, the meeting moved"
        preserve(
            VoiceAnchorProof(strong, strong.length, false), strong,
        ) shouldBe true
        // Round 6 H1: name + hint looks no longer preserve a
        // detached reopen (every empty composer shares them);
        // they count only for a true restart.
        val named = identity.copy(
            fieldName = "message", hintText = "Message",
        )
        VoiceEditorPreservation.shouldPreserve(
            named, named.copy(), restarting = false,
            detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe false
        VoiceEditorPreservation.shouldPreserve(
            named, named.copy(), restarting = true,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe true
    }

    test("H3 rotation accepts committed anchor alone") {
        val committed = "Dear team, the meeting moved"
        val proof = VoiceAnchorProof(
            anchor = "$committed hello wor",
            originalEnd = committed.length + 10,
            fieldWasEmpty = false,
            committedAnchor = committed,
            committedEnd = committed.length,
        )
        // Composing partial dropped by rotation: committed
        // anchor alone proves the field.
        VoiceAnchorProofCheck.proofFor(
            proof, committed, 0, committed.length, committed.length,
        ) shouldBe VoiceAnchorProofCheck.Proof.ANCHOR_MATCH
        // Partial still showing: full anchor proves it too.
        val full = "$committed hello wor"
        VoiceAnchorProofCheck.proofFor(
            proof, full, 0, full.length, full.length,
        ) shouldBe VoiceAnchorProofCheck.Proof.ANCHOR_MATCH
        // Neither present: no proof, finalize-partial path.
        VoiceAnchorProofCheck.proofFor(
            proof, "a different field entirely", 0, 0, 0,
        ) shouldBe VoiceAnchorProofCheck.Proof.NONE
        // Short committed anchor alone never proves it.
        VoiceAnchorProofCheck.proofFor(
            VoiceAnchorProof(
                anchor = "hi hello world this is long",
                originalEnd = 27,
                fieldWasEmpty = false,
                committedAnchor = "hi",
                committedEnd = 2,
            ),
            "hi", 0, 2, 2,
        ) shouldBe VoiceAnchorProofCheck.Proof.NONE
    }

    test("H3 imeOptions compared in preservation and token") {
        val send = VoiceEditorIdentity(
            packageName = "com.example", fieldId = 0, inputType = 1,
            imeOptions = 4,
        )
        val next = send.copy(imeOptions = 5)
        VoiceEditorPreservation.shouldPreserve(
            send, next, restarting = true, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe false
        VoiceEditorPreservation.shouldPreserve(
            send, send.copy(), restarting = true,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe true
        // Real field id with different IME action also refuses.
        val realSend = send.copy(fieldId = 42)
        VoiceEditorPreservation.shouldPreserve(
            realSend, realSend.copy(imeOptions = 5),
            restarting = true, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe false
        // Orientation/extract flags may flip on rotation.
        val noFullscreen = send.copy(
            imeOptions = 4 or 0x02000000 or 0x10000000,
        )
        VoiceEditorPreservation.shouldPreserve(
            send, noFullscreen, restarting = true,
            detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe true

        val token = VoiceEditorToken(
            packageName = "com.example", fieldId = 0, inputType = 1,
            isPassword = false, imeOptions = 4, sessionId = 9,
        )
        token.canCommitInto(token.copy()) shouldBe true
        token.canCommitInto(token.copy(imeOptions = 5)) shouldBe false
        token.canCommitInto(
            token.copy(imeOptions = 4 or 0x02000000),
        ) shouldBe true
    }

    test("bundle claim freezes missing set, no expansion") {
        val models = VoiceCatalog.featuredBundleModels()
        models.size shouldBe 3
        val installedAtClaim = setOf(models[0].packId)
        val plan = VoiceBundleFreeze.freeze(
            models, installedAtClaim, helpersNeeded = true,
        )
        plan.models.map { it.packId } shouldBe
            models.drop(1).map { it.packId }
        // Round 7: download set frozen to the missing packs,
        // claim covers every bundle pack plus the helpers.
        plan.keys shouldBe models.map { it.packId }.toSet() +
            VoiceDownloadRegistry.HELPERS_KEY
        plan.installedBytesAtClaim shouldBe models[0].totalBytes
        // The installed pack cannot be deleted while the job
        // waits (it is claimed), and the frozen plan still
        // downloads only its missing set, never expanding.
        val refrozen = VoiceBundleFreeze.freeze(
            models, emptySet(), helpersNeeded = true,
        )
        refrozen.models.size shouldBe 3
        plan.models.size shouldBe 2
        plan.keys.contains(models[0].packId) shouldBe true
        // All installed at claim: empty download set, but the
        // claim still covers the whole bundle plus helpers.
        val done = VoiceBundleFreeze.freeze(
            models, models.map { it.packId }.toSet(),
            helpersNeeded = false,
        )
        done.models.isEmpty() shouldBe true
        done.keys shouldBe models.map { it.packId }.toSet() +
            VoiceDownloadRegistry.HELPERS_KEY
    }

    test("wedged recorder wait bounded, plain, recovers") {
        runBlocking {
            val ownership = VoiceRecorderOwnership()
            var readerAlive = true
            var releases = 0
            val wedged = VoiceRecorderOwnership.Owner(
                isReaderAlive = { readerAlive },
                releaseRecorder = { releases++ },
            )
            ownership.claim(wedged) shouldBe true
            // Stop-only watchdog (round 11): recorder stopped,
            // never released while the reader lives.
            wedged.releaseIfReaderDead() shouldBe false
            releases shouldBe 0
            // Bounded: times out instead of hanging forever.
            VoiceRecorderWait.await(
                ownership, isAborted = { false },
                timeoutMs = 120, pollMs = 10,
            ) shouldBe VoiceRecorderWait.Result.TIMED_OUT
            VoiceRecorderWait.WEDGED_TEXT.contains(
                "Microphone is still releasing",
            ) shouldBe true
            // Abort wins over the timeout.
            VoiceRecorderWait.await(
                ownership, isAborted = { true },
                timeoutMs = 5_000, pollMs = 10,
            ) shouldBe VoiceRecorderWait.Result.ABORTED
            // Reader finally dies: next wait recovers by itself.
            readerAlive = false
            VoiceRecorderWait.await(
                ownership, isAborted = { false },
                timeoutMs = 1_000, pollMs = 10,
            ) shouldBe VoiceRecorderWait.Result.READY
            ownership.pendingOwner() shouldBe null
            releases shouldBe 1
            val next = VoiceRecorderOwnership.Owner(
                isReaderAlive = { false }, releaseRecorder = { },
            )
            ownership.claim(next) shouldBe true
        }
    }

    test("lazy job cancelled before start cleans registry") {
        val scope = CoroutineScope(Dispatchers.Default + Job())
        val registry = VoiceSessionRegistry<String>()
        registry.installCurrent("session")
        var bodyRan = false
        val job = scope.launch(start = CoroutineStart.LAZY) {
            bodyRan = true
        }
        registry.setCurrentJob("session", job)
        registry.registerDetached("session", job)
        registry.activeControls() shouldBe listOf("session")
        // Cancelled before start: body and finally never run,
        // yet completion cleanup empties the registry.
        job.cancel()
        runBlocking { job.join() }
        bodyRan shouldBe false
        registry.activeControls().isEmpty() shouldBe true
        registry.detachedControls().isEmpty() shouldBe true
        registry.current shouldBe null
        registry.controlsUsing(setOf("bn")) { setOf("bn") }
            .isEmpty() shouldBe true

        // Published-job registry: same guarantee for downloads.
        val jobs = VoiceJobRegistry<String>()
        var cleanups = 0
        val download = scope.launch(start = CoroutineStart.LAZY) {
            bodyRan = true
        }
        jobs.publish("bn", download) { cleanups++ }
        jobs.contains("bn") shouldBe true
        download.cancel()
        runBlocking { download.join() }
        jobs.contains("bn") shouldBe false
        cleanups shouldBe 1
        // Completed before publication never lingers.
        val done = Job()
        done.complete()
        jobs.publish("en", done) { cleanups++ }
        jobs.contains("en") shouldBe false
        cleanups shouldBe 2
    }

    test("scoped await timeout safeguard, idle succeeds") {
        runBlocking {
            // Wedged session: plain timeout, never hangs.
            val wedged = Job()
            val error = shouldThrow<VoiceAwaitTimeoutException> {
                VoiceScopedAwait.awaitIdle(
                    timeoutMs = 150, pollMs = 10,
                    isIdle = { false },
                    jobs = { listOf(wedged) },
                )
            }
            error.message shouldBe VoiceScopedAwait.TIMEOUT_TEXT
            wedged.cancel()
            // Idle at once returns; idle after job ends returns.
            VoiceScopedAwait.awaitIdle(
                timeoutMs = 1_000, isIdle = { true },
                jobs = { emptyList() },
            )
            val finishing = Job()
            var idle = false
            val waiter = launch {
                VoiceScopedAwait.awaitIdle(
                    timeoutMs = 5_000, pollMs = 10,
                    isIdle = { idle },
                    jobs = { listOf(finishing) },
                )
            }
            idle = true
            finishing.complete()
            waiter.join()
            waiter.isCompleted shouldBe true
        }
    }

    test("low anchor proof slot lock and active recheck") {
        val slot = VoiceAnchorProofSlot()
        val proof = VoiceAnchorProof(
            "Dear team, the meeting moved", 28, false,
        )
        var active = setOf(7)
        slot.set(7, proof, 7 in active) shouldBe true
        slot.get(active) shouldBe proof
        // Session finished: proof no longer read back.
        active = emptySet()
        slot.get(active) shouldBe null
        // Stale registration after finish refused.
        slot.set(7, proof, 7 in active) shouldBe false
        slot.get(setOf(7, 8)) shouldBe null
        // Newer proof survives a stale clear.
        active = setOf(8)
        slot.set(8, proof, 8 in active) shouldBe true
        slot.clearIfOwned(7)
        slot.get(active) shouldBe proof
        slot.clearIfOwned(8)
        slot.get(active) shouldBe null
    }

    test("low salvage cleared after delivery, no duplicate") {
        val salvage = VoiceSalvageState()
        salvage.bufferedAudio = FloatArray(16000)
        salvage.detectedCode = "bn"
        salvage.fallbackCode = "en"
        salvage.hasAudio shouldBe true
        salvage.clearAfterDelivery()
        salvage.hasAudio shouldBe false
        salvage.bufferedAudio shouldBe null
        salvage.detectedCode shouldBe null
        // Round 6 low: fallback language is preserved, audio
        // and detected code are not.
        salvage.fallbackCode shouldBe "en"
        // A later error plans partial-only, never re-decode.
        VoiceSalvagePlanner.plan(
            hasNativeSession = false,
            bufferedSamples = salvage.bufferedAudio?.size ?: 0,
            queuedSamples = 0,
            detectedCode = salvage.detectedCode,
            fallbackCode = salvage.fallbackCode ?: "en",
            lidBestGuess = null,
        ) shouldBe VoiceSalvagePlanner.Plan.PartialOnly
    }

    test("low test-voice tail belongs to its session") {
        val guard = VoiceTestSessionGuard()
        guard.begin(11)
        guard.isCurrent(11) shouldBe true
        // Newer test starts: old detached tail dropped.
        guard.begin(12)
        guard.isCurrent(11) shouldBe false
        guard.isCurrent(12) shouldBe true
        // Synchronous start error has no id yet: allowed.
        guard.isCurrent(-1) shouldBe true
        // Refused start never steals the guard.
        guard.begin(-1)
        guard.isCurrent(12) shouldBe true
        guard.clear()
        guard.isCurrent(12) shouldBe false
    }

    test("low post-stop drain reduced, timestamp cutoff") {
        VoiceMicRead.MAX_DRAIN_CHUNKS_AFTER_STOP shouldBe 3
        // Chunk in flight at the stop tap: delivered.
        VoiceMicRead.classify(
            read = 1600, stopRequested = true, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
            drainChunksAfterStop = 1,
            chunkStartedAtMs = 1_000, stopRequestedAtMs = 1_050,
        ).samples shouldBe 1600
        // Within grace after stop: delivered, bounded drain.
        VoiceMicRead.classify(
            read = 1600, stopRequested = true, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
            drainChunksAfterStop = 3,
            chunkStartedAtMs = 1_100, stopRequestedAtMs = 1_050,
        ).exitAfter shouldBe true
        // New speech started well after stop: discarded, exit.
        val late = VoiceMicRead.classify(
            read = 1600, stopRequested = true, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
            drainChunksAfterStop = 1,
            chunkStartedAtMs = 2_000, stopRequestedAtMs = 1_050,
        )
        late.kind shouldBe VoiceMicRead.Kind.STOPPED
        late.samples shouldBe 0
        late.exitAfter shouldBe true
        // No stop timestamp recorded: old drain behavior only.
        VoiceMicRead.classify(
            read = 1600, stopRequested = true, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
            drainChunksAfterStop = 1,
            chunkStartedAtMs = 2_000, stopRequestedAtMs = 0,
        ).samples shouldBe 1600
    }
})

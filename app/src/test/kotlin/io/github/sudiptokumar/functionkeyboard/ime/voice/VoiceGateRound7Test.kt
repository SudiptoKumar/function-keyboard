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
 * Gate 4 round-7 regressions (Gate 3/5 view identity, bundle
 * claim race, lows). Behavioral tests against the pure
 * decision/state classes production actually runs, plus wiring
 * checks for the toast, delete-cancel and row-select lows.
 */
class VoiceGateRound7Test : FunSpec({

    fun source(path: String): String {
        val candidates = listOf(
            File("src/main/$path"),
            File("app/src/main/$path"),
        )
        return candidates.first { it.isFile }.readText()
    }

    test("detached reopen anchor only, view neither proof nor veto") {
        // Empty composer, same everything in every conversation,
        // including a colliding autofill/view identity.
        val composer = VoiceEditorIdentity(
            packageName = "com.chat", fieldId = 42, inputType = 1,
            imeOptions = 4, fieldName = "message",
            hintText = "Message", viewIdentity = "view-7",
        )
        fun detached(
            previous: VoiceEditorIdentity,
            current: VoiceEditorIdentity,
            proof: VoiceAnchorProofCheck.Proof,
        ) = VoiceEditorPreservation.shouldPreserve(
            previous, current, restarting = false,
            detachedPending = true, proof = proof,
        )
        // Colliding view identity, empty field, no anchor:
        // refuse, the tail drops with a plain notice.
        detached(
            composer, composer.copy(),
            VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe false
        // Anchor proof plus a conflicting view identity (view
        // recreated): preserve, view identity is no veto.
        detached(
            composer, composer.copy(viewIdentity = "view-9"),
            VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe true
        // Anchor proof with no view identity at all: preserve.
        detached(
            composer, composer.copy(viewIdentity = null),
            VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe true
        // FieldId-0 composer, colliding view, no anchor: refuse.
        val zero = composer.copy(fieldId = 0)
        detached(
            zero, zero.copy(),
            VoiceAnchorProofCheck.Proof.NONE,
        ) shouldBe false
        detached(
            zero, zero.copy(viewIdentity = "view-9"),
            VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        ) shouldBe true
    }

    test("bundle claim covers all packs and helpers, frozen download") {
        val models = VoiceCatalog.featuredBundleModels()
        models.size shouldBe 3
        // One pack and the helpers already installed: only the
        // missing two download, but the claim covers all three
        // packs plus the helpers.
        val plan = VoiceBundleFreeze.freeze(
            models, setOf(models[0].packId), helpersNeeded = false,
        )
        plan.models.map { it.packId } shouldBe
            models.drop(1).map { it.packId }
        plan.keys shouldBe models.map { it.packId }.toSet() +
            VoiceDownloadRegistry.HELPERS_KEY

        val registry = VoiceDownloadRegistry()
        registry.tryStartDownload(plan.keys) shouldBe true
        // A delete of the installed bundle pack starting now
        // refuses against the claim, so it cannot race the
        // completeness recheck; same for the helpers key and a
        // single-pack download of a claimed pack.
        registry.tryStartDelete(setOf(models[0].packId)) shouldBe
            false
        registry.tryStartDelete(
            setOf(VoiceDownloadRegistry.HELPERS_KEY),
        ) shouldBe false
        registry.tryStartDownload(setOf(models[0].packId)) shouldBe
            false
        // Completeness is read while the claims are held; only
        // after they settle can the delete proceed.
        VoiceBundleCompleteness.isComplete(
            models.map { it.packId },
            models.map { it.packId }.toSet(),
            helpersInstalled = true,
        ) shouldBe true
        registry.finishDownload(plan.keys)
        registry.tryStartDelete(setOf(models[0].packId)) shouldBe
            true
        registry.finishDelete(setOf(models[0].packId))

        // A delete already in flight refuses the bundle claim
        // instead of racing it.
        registry.tryStartDelete(setOf(models[0].packId)) shouldBe
            true
        registry.tryStartDownload(plan.keys) shouldBe false
        registry.finishDelete(setOf(models[0].packId))
        registry.tryStartDownload(plan.keys) shouldBe true
        registry.finishDownload(plan.keys)
    }

    test("low extracting repeat same field keeps detached tail") {
        val tracker = VoiceEditorStartTracker()
        // Ambiguous field: re-deciding it against itself with
        // no proof would refuse and drop the tail.
        val field = VoiceEditorIdentity(
            packageName = "com.chat", fieldId = 0, inputType = 1,
            imeOptions = 4,
        )
        tracker.onStartInput(
            field, restarting = false, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        val established = tracker.onStartInputView(
            field, restarting = false, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        established.sessionId shouldBe 1L
        // Repeat extracting update while a detached tail
        // decodes: same session, tail kept, no cancel.
        val repeat = tracker.onExtractingVisibility(
            field, detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        repeat.preserveSession shouldBe true
        repeat.sessionId shouldBe 1L
        repeat.refusedRestart shouldBe false
    }

    test("low proof arriving at second callback rechecks") {
        val composer = VoiceEditorIdentity(
            packageName = "com.chat", fieldId = 42, inputType = 1,
            imeOptions = 4, fieldName = "message",
            hintText = "Message",
        )
        val tracker = VoiceEditorStartTracker()
        tracker.onStartInput(
            composer, restarting = false, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        tracker.onStartInputView(
            composer, restarting = false, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ).sessionId shouldBe 1L
        // Detached reopen: extracted text unreadable at
        // onStartInput, anchor proof readable at the view
        // callback. The second callback rechecks and preserves.
        tracker.onStartInput(
            composer, restarting = false, detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ).preserveSession shouldBe false
        val upgraded = tracker.onStartInputView(
            composer, restarting = false, detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.ANCHOR_MATCH,
        )
        upgraded.preserveSession shouldBe true
        upgraded.sessionId shouldBe 1L
        // No proof at either callback: still refused, new
        // session, looks alone never preserve a detached reopen.
        tracker.onFinish()
        tracker.onStartInput(
            composer, restarting = false, detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ).preserveSession shouldBe false
        val refused = tracker.onStartInputView(
            composer, restarting = false, detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        refused.preserveSession shouldBe false
        refused.sessionId shouldBe 2L
        // An extracting final callback must not upgrade a
        // detached reopen by pretending it was a restart:
        // fieldId looks without an anchor still refuse.
        tracker.onFinish()
        tracker.onStartInput(
            composer, restarting = false, detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        ).preserveSession shouldBe false
        val extracting = tracker.onExtractingVisibility(
            composer, detachedPending = true,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        extracting.preserveSession shouldBe false
        extracting.sessionId shouldBe 3L
    }

    test("low drain timestamp is capture estimate, not drain clock") {
        // Buffered chunk captured at 1000, drained at 5000 after
        // stop: capture start stays 1000, so the pre-stop tail
        // is kept whole instead of trimmed by the drain clock.
        val captured = VoiceMicRead.captureStartEstimateMs(
            cumulativeStartMs = 1_000,
            readReturnedAtMs = 5_000,
            samplesRead = 1600,
        )
        captured shouldBe 1_000L
        VoiceMicRead.nextCaptureStartMs(captured, 1600) shouldBe
            1_100L
        VoiceMicRead.classify(
            read = 1600, stopRequested = true, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
            drainChunksAfterStop = 1,
            chunkStartedAtMs = captured, stopRequestedAtMs = 1_050,
        ).samples shouldBe 1600
        // No backlog: estimate clamped to when the samples
        // finished arriving (5000 - 100 ms of audio).
        VoiceMicRead.captureStartEstimateMs(
            cumulativeStartMs = 4_950,
            readReturnedAtMs = 5_000,
            samplesRead = 1600,
        ) shouldBe 4_900L
        // Zero/error reads never advance the estimate.
        VoiceMicRead.captureStartEstimateMs(1_000, 5_000, 0) shouldBe
            1_000L
        VoiceMicRead.nextCaptureStartMs(1_000, 0) shouldBe 1_000L
        VoiceMicRead.nextCaptureStartMs(1_000, -3) shouldBe 1_000L
    }

    test("low wiring detached toast, delete cancel, row select") {
        val controller = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/keyboard3/ImeController.kt",
        )
        // Detached/superseded error: toast when the bar is not
        // this session's, never a silent log-only drop.
        controller.contains("showErrorIfCurrent(") shouldBe true
        controller.substring(
            controller.indexOf("showErrorIfCurrent("),
        ).contains("Toast.makeText(") shouldBe true
        val manager = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/OfflineVoiceManager.kt",
        )
        manager.contains("captureStartEstimateMs(") shouldBe true
        val downloads = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/VoiceDownloadManager.kt",
        )
        // Cancel check immediately before the file delete.
        val deleteAt = downloads.indexOf(
            "VoiceModelStore.delete(appContext, model)",
        )
        (deleteAt > 0) shouldBe true
        downloads.substring(0, deleteAt)
            .contains("ensureActive()") shouldBe true
        // The nearest ensureActive sits in the delete loop,
        // directly above the file delete call.
        (deleteAt - downloads.lastIndexOf(
            "ensureActive()", deleteAt,
        ) < 400) shouldBe true
        val screen = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "app/settings/voice/VoiceScreen.kt",
        )
        // Row and bundle select disabled while deleting.
        screen.split("enabled = installed && !deleting")
            .size shouldBe 3
        screen.split("if (installed && !deleting) onSelect()")
            .size shouldBe 3
    }
})

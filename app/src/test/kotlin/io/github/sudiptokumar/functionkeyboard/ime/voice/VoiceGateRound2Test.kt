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
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Gate 3/5/6 round-2 regressions: cursor moves, selection-delete and
 * hardware keys while listening, stop-then-hide with buffered audio,
 * quiet speech, recorder buffering, composing fallback, download
 * races, wall-clock cap, editor identity, stale guards, backup rules.
 */
class VoiceGateRound2Test : FunSpec({

    test("H1 cursor tap while listening interrupts, own echoes ignored") {
        val guard = VoiceSelectionGuard()
        // Composing partial "hello" at segment start 5: echo at 10.
        guard.expectCursor(10)
        guard.decide(10, 10) shouldBe
            VoiceSelectionGuard.Decision.SELF_INDUCED
        // User taps at position 2: not an echo, must interrupt
        // (commit partial + cancel) before the move is processed.
        guard.expectCursor(12)
        guard.decide(2, 2) shouldBe VoiceSelectionGuard.Decision.USER_MOVE
        // A user selection range is a move too.
        guard.decide(3, 8) shouldBe VoiceSelectionGuard.Decision.USER_MOVE
        // Unknown selections from silent editors are not moves.
        guard.decide(-1, -1) shouldBe
            VoiceSelectionGuard.Decision.SELF_INDUCED
        // Intermediate echoes are consumed in order.
        val echoes = VoiceSelectionGuard()
        echoes.expectCursor(5)
        echoes.expectCursor(10)
        echoes.decide(10, 10) shouldBe
            VoiceSelectionGuard.Decision.SELF_INDUCED
        echoes.decide(5, 5) shouldBe VoiceSelectionGuard.Decision.USER_MOVE
    }

    test("H2 selection-delete and M6 hardware keys use the typing guard") {
        // Selection-delete anchor/update/commit all call
        // interruptVoiceForTyping; the decision it runs is:
        VoiceTypingInterrupt.decide(true, isMicOrHide = false) shouldBe
            VoiceTypingInterrupt.Action.COMMIT_PARTIAL_AND_CANCEL
        // Hardware: editing keys interrupt, non-editing do not.
        VoiceHardwareKeyInterrupt.shouldInterrupt(
            voiceActive = true, isEditingKey = true,
        ) shouldBe true
        VoiceHardwareKeyInterrupt.shouldInterrupt(
            voiceActive = true, isEditingKey = false,
        ) shouldBe false
        VoiceHardwareKeyInterrupt.shouldInterrupt(
            voiceActive = false, isEditingKey = true,
        ) shouldBe false
    }

    test("H3 stop-then-hide detached tail adds only the suffix") {
        // Short utterance, no visible partial: full final commits.
        VoiceDetachedTail.revision("হ্যাঁ", null) shouldBe
            VoiceDetachedTail.Revision(0, "হ্যাঁ")
        VoiceDetachedTail.revision("হ্যাঁ", "") shouldBe
            VoiceDetachedTail.Revision(0, "হ্যাঁ")
        // Visible partial committed at hide: only the rest lands,
        // with the final's own spacing.
        VoiceDetachedTail.revision(
            "কাজ হচ্ছে এখন", "কাজ হচ্ছে",
        ) shouldBe VoiceDetachedTail.Revision(0, " এখন")
        // Same text: nothing duplicated.
        VoiceDetachedTail.revision(
            "কাজ হচ্ছে", "কাজ হচ্ছে",
        ) shouldBe null
        // Revised final replaces the visible words it revises
        // instead of duplicating or dropping the sentence.
        VoiceDetachedTail.revision(
            "আসলে কাজ হচ্ছে", "কাজ হচ্ছে",
        ) shouldBe VoiceDetachedTail.Revision(
            "কাজ হচ্ছে".length, "আসলে কাজ হচ্ছে",
        )
        VoiceDetachedTail.revision("", "কাজ") shouldBe null
        // Cancel decision: stopped tail finalizes, plain cancel discards.
        VoiceCancelDecision.decide(true, false, false) shouldBe
            VoiceCancelDecision.Action.FINALIZE_TAIL
    }

    test("H4 quiet speech is speech, not rolled-away silence") {
        val onset = VoiceSpeechOnset()
        // Quiet room floor about RMS 30.
        repeat(20) { onset.feed(30.0) shouldBe false }
        onset.speechSeen shouldBe false
        // Gate round 4 M3: absolute bar 60.
        onset.threshold shouldBe 60.0
        // Quiet speech RMS 150 (below the old fixed 250) is speech.
        onset.feed(150.0) shouldBe true
        onset.speechSeen shouldBe true
        onset.maxRms shouldBe 150.0
        // Learned room floor raises the bar adaptively: only
        // chunks at or below 50 teach the floor, floor 50 needs
        // 75 (x1.5), so RMS 70 is room there, RMS 90 is speech.
        val noisy = VoiceSpeechOnset()
        repeat(20) { noisy.feed(50.0) shouldBe false }
        noisy.threshold shouldBe 75.0
        noisy.feed(70.0) shouldBe false
        noisy.feed(90.0) shouldBe true
        // Pre-roll is three seconds, not one.
        VoiceSpeechOnset.PRE_ROLL_SAMPLES shouldBe 48000
    }

    test("H5 recorder buffer and bounded reader queue") {
        VoiceRecorderBuffer.bytesFor(3200, 16000) shouldBe 16000 * 2 * 12
        VoiceRecorderBuffer.bytesFor(999999, 16000) shouldBe 999999
        val queue = VoiceChunkQueue(capacityChunks = 3)
        queue.offer(shortArrayOf(1))
        queue.offer(shortArrayOf(2))
        queue.offer(shortArrayOf(3))
        // Full: oldest dropped, reader never blocks, newest kept.
        queue.offer(shortArrayOf(4))
        queue.droppedChunks shouldBe 1
        queue.poll(0)?.first() shouldBe 2.toShort()
        queue.poll(0)?.first() shouldBe 3.toShort()
        queue.poll(0)?.first() shouldBe 4.toShort()
        queue.poll(10) shouldBe null
        queue.isEmpty() shouldBe true
    }

    test("M1 composing refused in web terminal non-rich, fallback sticks") {
        VoiceComposingPolicy.initialMode(
            composingEnabled = true, richInputEditor = true,
            terminalEditor = false, passwordEditor = false,
        ) shouldBe VoiceComposingPolicy.Mode.COMPOSING
        // Web editor: composing disabled by flags.
        VoiceComposingPolicy.initialMode(
            composingEnabled = false, richInputEditor = true,
            terminalEditor = false, passwordEditor = false,
        ) shouldBe VoiceComposingPolicy.Mode.COMMIT_ONLY
        // Terminal and raw editors.
        VoiceComposingPolicy.initialMode(
            composingEnabled = true, richInputEditor = true,
            terminalEditor = true, passwordEditor = false,
        ) shouldBe VoiceComposingPolicy.Mode.COMMIT_ONLY
        VoiceComposingPolicy.initialMode(
            composingEnabled = true, richInputEditor = false,
            terminalEditor = false, passwordEditor = false,
        ) shouldBe VoiceComposingPolicy.Mode.COMMIT_ONLY
        // A refused composing write downgrades for the session.
        VoiceComposingPolicy.afterComposingWrite(
            VoiceComposingPolicy.Mode.COMPOSING, accepted = false,
        ) shouldBe VoiceComposingPolicy.Mode.COMMIT_ONLY
        VoiceComposingPolicy.afterComposingWrite(
            VoiceComposingPolicy.Mode.COMPOSING, accepted = true,
        ) shouldBe VoiceComposingPolicy.Mode.COMPOSING
    }

    test("M3 bundle single delete races refuse on unified pack keys") {
        val registry = VoiceDownloadRegistry()
        val bundleKeys = VoiceDownloadRegistry.keysForBundle(
            VoiceCatalog.featuredBundlePackIds, helpersNeeded = true,
        )
        registry.tryStartDownload(bundleKeys) shouldBe true
        // Single download of a bundle pack overlaps: refused.
        registry.tryStartDownload(
            VoiceDownloadRegistry.keysForSingle("bn", helpersNeeded = false),
        ) shouldBe false
        // Delete during download: refused. Other pack: allowed.
        registry.tryStartDelete(setOf("bn")) shouldBe false
        registry.tryStartDownload(
            VoiceDownloadRegistry.keysForSingle("ar", helpersNeeded = false),
        ) shouldBe true
        registry.finishDownload(setOf("ar"))
        registry.finishDownload(bundleKeys)
        // Delete now claims the pack; download during delete refused.
        registry.tryStartDelete(setOf("bn")) shouldBe true
        registry.tryStartDownload(
            VoiceDownloadRegistry.keysForSingle("bn", helpersNeeded = false),
        ) shouldBe false
        registry.finishDelete(setOf("bn"))
        registry.tryStartDownload(
            VoiceDownloadRegistry.keysForSingle("bn", helpersNeeded = false),
        ) shouldBe true
        // Helpers are a shared key: two first downloads cannot race.
        val helpers = VoiceDownloadRegistry()
        helpers.tryStartDownload(
            VoiceDownloadRegistry.keysForSingle("ar", helpersNeeded = true),
        ) shouldBe true
        helpers.tryStartDownload(
            VoiceDownloadRegistry.keysForSingle("fr", helpersNeeded = true),
        ) shouldBe false
        // Selection changed during download is never overwritten.
        VoiceDownloadSelection.shouldApply("bn", "bn") shouldBe true
        VoiceDownloadSelection.shouldApply("bn", "en-es-it-pt") shouldBe false
    }

    test("M5 wall-clock cap warns at nine stops at ten regardless of samples") {
        VoiceSessionLimit.shouldWarnElapsed(539_999, false) shouldBe false
        VoiceSessionLimit.shouldWarnElapsed(540_000, false) shouldBe true
        VoiceSessionLimit.shouldWarnElapsed(540_000, true) shouldBe false
        VoiceSessionLimit.shouldStopElapsed(599_999) shouldBe false
        VoiceSessionLimit.shouldStopElapsed(600_000) shouldBe true
        // Wall-clock only: a stalled reader cannot stretch it.
        VoiceSessionLimit.shouldStopElapsed(600_000) shouldBe true
    }

    test("M7 editor token session identity beats field id collision") {
        val start = VoiceEditorToken(
            "com.example", 7, 1, isPassword = false, sessionId = 41,
        )
        start.canCommitInto(start.copy()) shouldBe true
        // Same package, same field id, same type, new session: refuse.
        start.canCommitInto(start.copy(sessionId = 42)) shouldBe false
        // No real editor session: refuse.
        start.copy(sessionId = 0).canCommitInto(start.copy(sessionId = 0)) shouldBe
            false
        start.canCommitInto(start.copy(isPassword = true)) shouldBe false
    }

    test("M8 error keeps visible partial via commit-once suffix logic") {
        // Error path commits the visible partial; if the decoded
        // final still arrives, only its suffix may be added.
        val visible = "কাজ হচ্ছে"
        VoiceDetachedTail.revision(visible, visible) shouldBe null
        VoiceDetachedTail.revision(
            "কাজ হচ্ছে এখন", visible,
        ) shouldBe VoiceDetachedTail.Revision(0, " এখন")
    }

    test("Gate6 stale guard cannot clear the new session guard") {
        val slot = VoiceSessionGuardSlot<String>()
        slot.set("session-1")
        // Session 1 finishes; session 2 installs its guard.
        slot.clearIfSame("session-1") shouldBe true
        slot.set("session-2")
        // Late finish/error/cancel from session 1 must not wipe it:
        // typing now still interrupts session 2.
        slot.clearIfSame("session-1") shouldBe false
        slot.current shouldBe "session-2"
        slot.clearIfSame("session-2") shouldBe true
        slot.current shouldBe null
    }

    test("Gate5 backup rules exclude cloud and device transfer") {
        fun readXml(path: String): org.w3c.dom.Document {
            val candidates = listOf(
                File("src/main/$path"),
                File("app/src/main/$path"),
            )
            val file = candidates.first { it.isFile }
            return DocumentBuilderFactory.newInstance()
                .newDocumentBuilder().parse(file)
        }
        // v1.5.4: nothing backs up or transfers automatically.
        // Legacy empty rules meant back-up-everything, so every
        // domain is excluded explicitly in both formats.
        val legacy = readXml("res/xml/backup_rules.xml")
        legacy.documentElement.tagName shouldBe "full-backup-content"
        legacy.documentElement.getElementsByTagName("include").length shouldBe 0
        val legacyExcludes = legacy.documentElement
            .getElementsByTagName("exclude")
        (0 until legacyExcludes.length).map {
            (legacyExcludes.item(it) as org.w3c.dom.Element)
                .getAttribute("domain")
        }.toSet() shouldBe
            setOf("root", "file", "database", "sharedpref", "external")

        val rules = readXml("res/xml/data_extraction_rules.xml")
        rules.documentElement.tagName shouldBe "data-extraction-rules"
        for (section in listOf("cloud-backup", "device-transfer")) {
            val node = rules.getElementsByTagName(section).item(0)
            val excludes = (node as org.w3c.dom.Element)
                .getElementsByTagName("exclude")
            (0 until excludes.length).map {
                (excludes.item(it) as org.w3c.dom.Element)
                    .getAttribute("domain")
            }.toSet() shouldBe
                setOf("root", "file", "database", "sharedpref", "external")
            node.getElementsByTagName("include").length shouldBe 0
        }

        val manifest = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        ).first { it.isFile }.readText()
        manifest.contains(
            "android:allowBackup=\"false\"",
        ) shouldBe true
        manifest.contains(
            "android:dataExtractionRules=\"@xml/data_extraction_rules\"",
        ) shouldBe true
        manifest.contains(
            "android:fullBackupContent=\"@xml/backup_rules\"",
        ) shouldBe true
    }

    test("lows userinfo redirect refused, search accents multiword, spacing") {
        VoiceModelDownloader.isAllowedUrl(
            "https://huggingface.co/model.gz",
        ) shouldBe true
        VoiceModelDownloader.isAllowedUrl(
            "https://huggingface.co@evil.example/model.gz",
        ) shouldBe false
        VoiceModelDownloader.isAllowedUrl(
            "https://user:pass@huggingface.co/model.gz",
        ) shouldBe false
        // Accent-insensitive + multi-word search.
        VoiceCatalog.normalizeSearch("Español") shouldBe "espanol"
        VoiceCatalog.searchMatches(
            "espanol", listOf("Spanish", "español"),
        ) shouldBe true
        VoiceCatalog.searchMatches(
            "hindi urdu", listOf("Hindi", "Marathi", "Urdu"),
        ) shouldBe true
        VoiceCatalog.featuredBundleMatches("bangla hindi") shouldBe true
        VoiceCatalog.featuredBundleMatches("espanol") shouldBe true
        VoiceCatalog.displayOrder(emptySet(), "portugues")
            .any { it.id == "en-es-it-pt" } shouldBe true
        // Arabic punctuation attaches; Arabic words keep spacing.
        VoiceText.prepare(listOf("،"), 'م') shouldBe "،"
        VoiceText.prepare(listOf("مرحبا"), 'م') shouldBe " مرحبا"
        // CJK segments join without a space; CJK punctuation attaches.
        VoiceText.prepare(listOf("世界"), '好') shouldBe "世界"
        VoiceText.prepare(listOf("。"), '好') shouldBe "。"
        VoiceText.prepare(listOf("hello"), '好') shouldBe " hello"
        // Bundle listening label is the bundle title.
        VoiceCatalog.FEATURED_BUNDLE_TITLE shouldBe
            "English + Bangla + Hindi"
    }
})

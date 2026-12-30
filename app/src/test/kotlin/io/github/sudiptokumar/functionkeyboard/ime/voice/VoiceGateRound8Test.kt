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
 * Gate 4 round-8 regressions (Gate 3/6 bundle claim scope
 * split, Gate 5 system-voice password/cross-field, lows).
 * Behavioral tests against the pure decision/state classes
 * production actually runs, plus wiring checks for the mic
 * action, recognizer activity, deferred restart finalize,
 * cross-row select and docs wording.
 */
class VoiceGateRound8Test : FunSpec({

    fun source(path: String): String {
        val candidates = listOf(
            File("src/main/$path"),
            File("app/src/main/$path"),
        )
        return candidates.first { it.isFile }.readText()
    }

    fun doc(path: String): String {
        val candidates = listOf(
            File("../docs/$path"),
            File("docs/$path"),
        )
        return candidates.first { it.isFile }.readText()
    }

    test("bundle claim split installed English not blocked or waited") {
        val models = VoiceCatalog.featuredBundleModels()
        val english = models.first { it.packId == "en-es-it-pt" }
        // English + helpers installed, Bangla/Hindi missing:
        // only those two download.
        val plan = VoiceBundleFreeze.freeze(
            models, setOf(english.packId), helpersNeeded = false,
        )
        // Exclusion scope: all bundle packs plus helpers.
        plan.keys shouldBe models.map { it.packId }.toSet() +
            VoiceDownloadRegistry.HELPERS_KEY
        // Busy/wait scope: downloading packs only, no helpers.
        plan.busyKeys shouldBe
            models.drop(1).map { it.packId }.toSet()

        val registry = VoiceDownloadRegistry()
        registry.tryStartDownload(plan.keys, plan.busyKeys) shouldBe
            true
        // Regression: installed English dictation is not busy,
        // and neither are the installed helpers.
        registry.isBusy(setOf(english.packId)) shouldBe false
        registry.isBusy(
            setOf(VoiceDownloadRegistry.HELPERS_KEY),
        ) shouldBe false
        // Downloading packs are busy; a bundle dictation start
        // (all three packs) is still refused.
        registry.isBusy(plan.busyKeys) shouldBe true
        registry.isBusy(models.map { it.packId }.toSet()) shouldBe
            true
        // Delete exclusion still covers the whole bundle and
        // the helpers, installed or not.
        registry.isClaimed(setOf(english.packId)) shouldBe true
        registry.tryStartDelete(setOf(english.packId)) shouldBe
            false
        registry.tryStartDelete(
            setOf(VoiceDownloadRegistry.HELPERS_KEY),
        ) shouldBe false
        registry.tryStartDownload(setOf(english.packId)) shouldBe
            false

        // Voice wait scope: an English session (pack + helpers)
        // is not waited for; a Bangla session is.
        val sessions = VoiceSessionRegistry<Set<String>>()
        val englishSession = setOf(
            english.packId, VoiceDownloadRegistry.HELPERS_KEY,
        )
        sessions.installCurrent(englishSession)
        sessions.controlsUsing(plan.busyKeys) { it } shouldBe
            emptyList()
        val banglaSession = setOf(
            models[1].packId, VoiceDownloadRegistry.HELPERS_KEY,
        )
        sessions.installCurrent(banglaSession)
        sessions.controlsUsing(plan.busyKeys) { it } shouldBe
            listOf(banglaSession)

        registry.finishDownload(plan.keys, plan.busyKeys)
        registry.isBusy(plan.busyKeys) shouldBe false
        registry.tryStartDelete(setOf(english.packId)) shouldBe
            true
        // A deleting pack refuses dictation.
        registry.isBusy(setOf(english.packId)) shouldBe true
        registry.finishDelete(setOf(english.packId))
    }

    test("bundle busy scope helpers only while downloading") {
        val models = VoiceCatalog.featuredBundleModels()
        val english = models.first { it.packId == "en-es-it-pt" }
        // Helpers missing: they join the busy scope, English
        // itself still does not.
        val plan = VoiceBundleFreeze.freeze(
            models, setOf(english.packId), helpersNeeded = true,
        )
        plan.busyKeys shouldBe models.drop(1).map { it.packId }
            .toSet() + VoiceDownloadRegistry.HELPERS_KEY
        val registry = VoiceDownloadRegistry()
        registry.tryStartDownload(plan.keys, plan.busyKeys) shouldBe
            true
        registry.isBusy(setOf(english.packId)) shouldBe false
        registry.isBusy(
            setOf(VoiceDownloadRegistry.HELPERS_KEY),
        ) shouldBe true
        registry.finishDownload(plan.keys, plan.busyKeys)

        // Empty plan (all installed): nothing busy or waited
        // for, exclusion claim still held for the recheck.
        val empty = VoiceBundleFreeze.freeze(
            models, models.map { it.packId }.toSet(),
            helpersNeeded = false,
        )
        empty.busyKeys shouldBe emptySet()
        registry.tryStartDownload(empty.keys, empty.busyKeys) shouldBe
            true
        registry.isBusy(empty.keys) shouldBe false
        registry.tryStartDelete(setOf(english.packId)) shouldBe
            false
        registry.finishDownload(empty.keys, empty.busyKeys)
    }

    test("password refusal before mode branch both modes") {
        VoicePasswordGate.shouldRefuse(
            isPasswordEditor = true, voiceActive = false,
            offlineMode = false,
        ) shouldBe true
        VoicePasswordGate.shouldRefuse(
            isPasswordEditor = true, voiceActive = false,
            offlineMode = true,
        ) shouldBe true
        VoicePasswordGate.shouldRefuse(
            isPasswordEditor = false, voiceActive = false,
            offlineMode = false,
        ) shouldBe false
        // Stopping a live session is never refused in
        // Offline mode; the exception is offline-only
        // (round 9 covers System mode).
        VoicePasswordGate.shouldRefuse(
            isPasswordEditor = true, voiceActive = true,
            offlineMode = true,
        ) shouldBe false

        val controller = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/keyboard3/ImeController.kt",
        )
        val micAction = controller.substring(
            controller.indexOf("ImeActions.ExternalVoiceInput ->"),
        )
        val refusalAt = micAction.indexOf(
            "VoicePasswordGate.shouldRefuse(",
        )
        val offlineAt = micAction.indexOf("toggleOfflineVoice()")
        val systemAt = micAction.indexOf(
            "switchToVoiceInputMethod()",
        )
        (refusalAt >= 0) shouldBe true
        // Refusal sits before both mode branches: System
        // (default) and Offline alike.
        (refusalAt < offlineAt) shouldBe true
        (refusalAt < systemAt) shouldBe true
    }

    test("system voice recheck identity and password before commit") {
        val started = VoiceEditorToken(
            packageName = "com.chat", fieldId = 42,
            inputType = 1, isPassword = false,
            fieldName = "message", imeOptions = 4,
            sessionId = 7L,
        )
        // Same field: commit may land.
        VoiceSystemVoiceCommit.refusalText(
            started, started.copy(),
        ) shouldBe null
        // Cross-field: new session, plain refusal.
        VoiceSystemVoiceCommit.refusalText(
            started, started.copy(sessionId = 8L),
        ) shouldBe VoiceSystemVoiceCommit.FIELD_CHANGED_TEXT
        VoiceSystemVoiceCommit.refusalText(
            started, started.copy(fieldId = 43),
        ) shouldBe VoiceSystemVoiceCommit.FIELD_CHANGED_TEXT
        // Switched into a password field: password refusal.
        VoiceSystemVoiceCommit.refusalText(
            started, started.copy(isPassword = true),
        ) shouldBe VoicePasswordGate.REFUSAL_TEXT
        // Launched from a password field: refused outright.
        VoiceSystemVoiceCommit.refusalText(
            started.copy(isPassword = true), started.copy(),
        ) shouldBe VoicePasswordGate.REFUSAL_TEXT
        // No captured/current editor: never guess.
        VoiceSystemVoiceCommit.refusalText(
            null, started.copy(),
        ) shouldBe VoiceSystemVoiceCommit.FIELD_CHANGED_TEXT
        VoiceSystemVoiceCommit.refusalText(
            started, null,
        ) shouldBe VoiceSystemVoiceCommit.FIELD_CHANGED_TEXT

        val activity = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/VoiceInputActivity.kt",
        )
        val recheckAt = activity.indexOf(
            "VoiceSystemVoiceCommit.refusalText(",
        )
        (recheckAt >= 0) shouldBe true
        // Recheck runs before reading the field or committing.
        (recheckAt < activity.indexOf("getTextBeforeCursor")) shouldBe
            true
        (recheckAt < activity.indexOf("commitText(")) shouldBe true
        activity.contains("startedInToken()") shouldBe true
        val service = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "FlorisImeService.kt",
        )
        service.contains("putEditorToken(") shouldBe true
        service.contains("currentVoiceEditorToken()") shouldBe true
        // Stale permission comments are gone.
        activity.contains("needs neither RECORD_AUDIO") shouldBe
            false
        service.contains(
            "no RECORD_AUDIO\n         * or INTERNET permission",
        ) shouldBe false
    }

    test("low cross-row select deleting disables bundle and member") {
        val bundleId = VoiceCatalog.FEATURED_BUNDLE_ID
        val packIds = VoiceCatalog.featuredBundlePackIds
        val member = packIds.first()
        // Bundle deleting: bundle and member rows blocked,
        // an unrelated pack row is not.
        VoiceSelectGate.bundleSelectBlocked(
            setOf(bundleId), bundleId, packIds,
        ) shouldBe true
        VoiceSelectGate.memberSelectBlocked(
            setOf(bundleId), member, bundleId, packIds,
        ) shouldBe true
        VoiceSelectGate.memberSelectBlocked(
            setOf(bundleId), "fr", bundleId, packIds,
        ) shouldBe false
        // Member deleting: member and bundle rows blocked.
        VoiceSelectGate.memberSelectBlocked(
            setOf(member), member, bundleId, packIds,
        ) shouldBe true
        VoiceSelectGate.bundleSelectBlocked(
            setOf(member), bundleId, packIds,
        ) shouldBe true
        // Nothing deleting: nothing blocked.
        VoiceSelectGate.bundleSelectBlocked(
            emptySet(), bundleId, packIds,
        ) shouldBe false
        VoiceSelectGate.memberSelectBlocked(
            emptySet(), member, bundleId, packIds,
        ) shouldBe false

        val screen = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "app/settings/voice/VoiceScreen.kt",
        )
        screen.contains("bundleSelectBlocked(") shouldBe true
        screen.contains("memberSelectBlocked(") shouldBe true
    }

    test("low proof upgrade defer restart finalize until view callback") {
        // Restart, proof not yet readable at onStartInput:
        // defer, never finalize before the view callback.
        VoiceEditorChangeAction.decide(
            sameField = false, restarting = true,
            finalCallback = false,
        ) shouldBe VoiceEditorChangeAction.Action.DEFER
        // Still unproven at the view callback: finalize.
        VoiceEditorChangeAction.decide(
            sameField = false, restarting = true,
            finalCallback = true,
        ) shouldBe VoiceEditorChangeAction.Action.FINALIZE
        // Proven same field (proof upgraded): keep dictation.
        VoiceEditorChangeAction.decide(
            sameField = true, restarting = true,
            finalCallback = true,
        ) shouldBe VoiceEditorChangeAction.Action.NONE
        // Genuine field switch cancels at once.
        VoiceEditorChangeAction.decide(
            sameField = false, restarting = false,
            finalCallback = false,
        ) shouldBe VoiceEditorChangeAction.Action.CANCEL

        val service = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "FlorisImeService.kt",
        )
        val startInput = service.substring(
            service.indexOf("override fun onStartInput("),
            service.indexOf("override fun onStartInputView("),
        )
        startInput.contains("finalCallback = false") shouldBe true
        val startView = service.substring(
            service.indexOf("override fun onStartInputView("),
        )
        startView.contains("finalCallback = true") shouldBe true
    }

    test("low capture resync after recorder overrun") {
        // Backlog inside the recorder buffer: cumulative
        // estimate kept, buffered tail never trimmed away.
        VoiceMicRead.captureStartEstimateMs(
            cumulativeStartMs = 1_000,
            readReturnedAtMs = 5_000,
            samplesRead = 1600,
        ) shouldBe 1_000L
        // Overrun: lag far beyond the 12 s buffer cannot be
        // buffered audio, so the estimate resyncs forward to
        // the buffer bound instead of stamping new speech as
        // old audio forever.
        val resynced = VoiceMicRead.captureStartEstimateMs(
            cumulativeStartMs = 0,
            readReturnedAtMs = 30_000,
            samplesRead = 1600,
        )
        resynced shouldBe 30_000L - 100L -
            VoiceMicRead.MAX_CAPTURE_BACKLOG_MS
        VoiceMicRead.nextCaptureStartMs(resynced, 1600) shouldBe
            resynced + 100L
        // A chunk resynced past the stop cutoff contributes
        // nothing: post-stop speech is not kept as tail.
        VoiceMicRead.classify(
            read = 1600, stopRequested = true, cancelled = false,
            zeroReads = 0, maxZeroReads = 50,
            drainChunksAfterStop = 1,
            chunkStartedAtMs = resynced,
            stopRequestedAtMs = resynced - 1_000L,
        ).samples shouldBe 0
    }

    test("low docs backup filename and transfer wording") {
        val privacy = doc("privacy-policy.md")
        privacy.contains(
            "backup_io.github.sudiptokumar.functionkeyboard_" +
                "<version-code>_<timestamp>.zip",
        ) shouldBe true
        privacy.contains(
            "settings including macros, extensions",
        ) shouldBe true
        // v1.5.4: no automatic cloud backup or device transfer.
        privacy.contains(
            "device-to-device transfer copy nothing",
        ) shouldBe true
        privacy.contains(
            "move settings, extensions and your personal dictionary",
        ) shouldBe false
        val play = doc("google-play-listing-and-data-safety.md")
        play.contains(
            "backup_io.github.sudiptokumar.functionkeyboard_",
        ) shouldBe true
        play.contains("settings/extensions/personal dictionary") shouldBe
            false
    }
})

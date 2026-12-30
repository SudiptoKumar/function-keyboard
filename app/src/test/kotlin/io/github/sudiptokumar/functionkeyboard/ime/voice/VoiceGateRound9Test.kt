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
 * Gate 4 round-9 regressions (pending system-voice token,
 * stop live offline before the system branch, recognizer
 * recreation guard, finishDownload busy intersection,
 * password live-session exception offline-only, docs
 * date/filename/macros). Behavioral tests against the pure
 * decision/state classes production actually runs, plus
 * wiring checks for the mic action, service token, activity
 * and docs wording.
 */
class VoiceGateRound9Test : FunSpec({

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

    fun repoFile(path: String): String {
        val candidates = listOf(
            File("../$path"),
            File(path),
        )
        return candidates.first { it.isFile }.readText()
    }

    test("pending editor start issues no system voice token") {
        val composer = VoiceEditorIdentity(
            packageName = "com.chat", fieldId = 42, inputType = 1,
            imeOptions = 4, fieldName = "message",
        )
        val tracker = VoiceEditorStartTracker()
        tracker.hasPendingStart shouldBe false
        tracker.onStartInput(
            composer, restarting = false, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        // Between onStartInput and the final callback the
        // EditorInfo is the new field but the session id is
        // still the established one: pending, no token.
        tracker.hasPendingStart shouldBe true
        tracker.onStartInputView(
            composer, restarting = false, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        tracker.hasPendingStart shouldBe false
        // A switch to a same-looking field is pending again
        // until its final callback, and a finish clears it.
        tracker.onStartInput(
            composer, restarting = false, detachedPending = false,
            proof = VoiceAnchorProofCheck.Proof.NONE,
        )
        tracker.hasPendingStart shouldBe true
        tracker.onFinish()
        tracker.hasPendingStart shouldBe false

        // A null current token refuses the commit plainly.
        val started = VoiceEditorToken(
            packageName = "com.chat", fieldId = 42,
            inputType = 1, isPassword = false,
            fieldName = "message", imeOptions = 4,
            sessionId = 7L,
        )
        VoiceSystemVoiceCommit.refusalText(
            started, null,
        ) shouldBe VoiceSystemVoiceCommit.FIELD_CHANGED_TEXT

        val service = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "FlorisImeService.kt",
        )
        val tokenFn = service.substring(
            service.indexOf("fun currentVoiceEditorToken()"),
            service.indexOf("fun launchVoiceRecognizer()"),
        )
        // Pending start returns null before any token is
        // built from the mixed editor/session pair.
        tokenFn.contains("hasPendingStart") shouldBe true
        (tokenFn.indexOf("hasPendingStart") <
            tokenFn.indexOf("voiceEditorToken")) shouldBe true
        val launchFn = service.substring(
            service.indexOf("fun launchVoiceRecognizer()"),
            service.indexOf("fun showImePicker()"),
        )
        // Null or password token refuses before launching,
        // with a plain notice, never a recognizer whose text
        // could not land safely.
        launchFn.contains("token == null || token.isPassword") shouldBe
            true
        (launchFn.indexOf("token == null") <
            launchFn.indexOf("launchActivity")) shouldBe true
        launchFn.contains("showError(") shouldBe true
        launchFn.contains("putEditorToken(it, token)") shouldBe true
    }

    test("stop live offline before system branch password offline only") {
        // Live-session exception is offline-only: System mode
        // in a password field refuses even while offline
        // voice is live; Offline mode tap-to-stop never does.
        VoicePasswordGate.shouldRefuse(
            isPasswordEditor = true, voiceActive = true,
            offlineMode = false,
        ) shouldBe true
        VoicePasswordGate.shouldRefuse(
            isPasswordEditor = true, voiceActive = true,
            offlineMode = true,
        ) shouldBe false
        VoicePasswordGate.shouldRefuse(
            isPasswordEditor = false, voiceActive = true,
            offlineMode = false,
        ) shouldBe false

        val controller = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/keyboard3/ImeController.kt",
        )
        val micAction = controller.substring(
            controller.indexOf("ImeActions.ExternalVoiceInput ->"),
            controller.indexOf("ImeActions.ToggleAutocorrect"),
        )
        val stopAt = micAction.indexOf("OfflineVoiceManager.stop()")
        val refusalAt = micAction.indexOf(
            "VoicePasswordGate.shouldRefuse(",
        )
        val offlineAt = micAction.indexOf("toggleOfflineVoice()")
        val systemAt = micAction.indexOf(
            "switchToVoiceInputMethod()",
        )
        val recognizerAt = micAction.indexOf(
            "launchVoiceRecognizer()",
        )
        (stopAt >= 0) shouldBe true
        // Live offline in System mode stops first, before
        // the password refusal, the offline toggle and both
        // system-voice paths: no recognizer opens over a
        // live offline session, password field or not.
        micAction.contains("voiceActive && !offlineMode") shouldBe
            true
        (stopAt < refusalAt) shouldBe true
        (stopAt < offlineAt) shouldBe true
        (stopAt < systemAt) shouldBe true
        (stopAt < recognizerAt) shouldBe true
        // Password refusal still sits before both branches.
        (refusalAt < offlineAt) shouldBe true
        (refusalAt < systemAt) shouldBe true
        // Pending/password token refusal sits before the
        // system voice IME switch, which has no token
        // recheck of its own.
        val tokenAt = micAction.indexOf(
            "currentVoiceEditorToken()",
        )
        (tokenAt >= 0) shouldBe true
        (tokenAt < systemAt) shouldBe true
        micAction.contains(
            "token == null || token.isPassword",
        ) shouldBe true
    }

    test("recognizer recreation guard waits for result") {
        // Fresh activity launches.
        VoiceRecognizerLaunch.decide(
            isRecreation = false, recognizerLaunched = false,
            guideShown = false,
        ) shouldBe VoiceRecognizerLaunch.Action.LAUNCH
        // Recreated while the recognizer is open: wait for
        // the pending result, never stack a second one.
        VoiceRecognizerLaunch.decide(
            isRecreation = true, recognizerLaunched = true,
            guideShown = false,
        ) shouldBe VoiceRecognizerLaunch.Action.WAIT_FOR_RESULT
        // Recreated while the guide was showing: show it
        // again instead of stranding a blank activity.
        VoiceRecognizerLaunch.decide(
            isRecreation = true, recognizerLaunched = false,
            guideShown = true,
        ) shouldBe VoiceRecognizerLaunch.Action.SHOW_GUIDE
        // Recreated before either happened: launch normally.
        VoiceRecognizerLaunch.decide(
            isRecreation = true, recognizerLaunched = false,
            guideShown = false,
        ) shouldBe VoiceRecognizerLaunch.Action.LAUNCH

        val activity = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/VoiceInputActivity.kt",
        )
        activity.contains("VoiceRecognizerLaunch.decide(") shouldBe
            true
        activity.contains("savedInstanceState != null") shouldBe true
        activity.contains("onSaveInstanceState") shouldBe true
        // The guard runs before the recognizer is launched.
        (activity.indexOf("VoiceRecognizerLaunch.decide(") <
            activity.indexOf("startActivityForResult")) shouldBe true
    }

    test("finishDownload clears only busy inside its claim") {
        val registry = VoiceDownloadRegistry()
        registry.tryStartDownload(setOf("en")) shouldBe true
        // A second download whose busy set names a pack
        // outside its own claim: only its own pack goes busy.
        registry.tryStartDownload(
            setOf("bn"), busyKeys = setOf("bn", "en"),
        ) shouldBe true
        registry.isBusy(setOf("en")) shouldBe true
        registry.isBusy(setOf("bn")) shouldBe true
        // Finishing it must not un-busy English, whose own
        // download is still running.
        registry.finishDownload(
            setOf("bn"), busyKeys = setOf("bn", "en"),
        )
        registry.isBusy(setOf("bn")) shouldBe false
        registry.isBusy(setOf("en")) shouldBe true
        registry.isClaimed(setOf("en")) shouldBe true
        registry.finishDownload(setOf("en"))
        registry.isBusy(setOf("en")) shouldBe false
    }

    test("docs date filename and macros wording") {
        val privacy = doc("privacy-policy.md")
        privacy.contains("Last updated: 2026-12-30.") shouldBe true
        privacy.contains(
            "backup_io.github.sudiptokumar.functionkeyboard_" +
                "<version-code>_<timestamp>.zip",
        ) shouldBe true
        privacy.contains("<version code>") shouldBe false
        privacy.contains(
            "timestamp is milliseconds since the epoch",
        ) shouldBe true
        // Macros live in settings: named wherever settings
        // move or are backed up.
        privacy.contains(
            "settings (including macros) and personal dictionary",
        ) shouldBe true
        privacy.contains(
            "settings including macros, extensions",
        ) shouldBe true
        // v1.5.4: no automatic backup/transfer wording left.
        privacy.contains(
            "device-to-device transfer copy nothing",
        ) shouldBe true

        val play = doc("google-play-listing-and-data-safety.md")
        play.contains(
            "backup_io.github.sudiptokumar.functionkeyboard_" +
                "<version-code>_<timestamp>.zip",
        ) shouldBe true
        play.contains("<version code>") shouldBe false
        play.contains("allowBackup=false") shouldBe true
        play.contains("settings including macros") shouldBe true

        val readme = repoFile("README.md")
        readme.contains("settings (including") shouldBe true
        readme.contains("macros) and personal dictionary") shouldBe
            true
    }
})

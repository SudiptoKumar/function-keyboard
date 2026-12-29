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

/**
 * v1.5.1 regression: Karn dictated Bangla, the sentence showed in
 * the listening bar, and nothing reached the field until he tapped
 * stop. Segments must auto-commit on silence while listening
 * continues, exactly once, with stop/cancel keeping their meaning.
 */
class VoiceDictationTest : FunSpec({
    test("silence endpoint fires after about one second of quiet") {
        val endpoint = VoiceSilenceEndpoint()
        // Speech chunks with arriving text never endpoint.
        repeat(20) {
            endpoint.feed(
                rms = 4000.0, hasText = true,
                textChanged = true, endOfTurn = false,
            ) shouldBe false
        }
        // 0.1 s quiet chunks: endpoint on the tenth (1.0 s).
        repeat(9) {
            endpoint.feed(
                rms = 40.0, hasText = true,
                textChanged = false, endOfTurn = false,
            ) shouldBe false
        }
        endpoint.feed(
            rms = 40.0, hasText = true,
            textChanged = false, endOfTurn = false,
        ) shouldBe true
    }

    test("model end-of-turn endpoints sooner, still needs quiet") {
        val endpoint = VoiceSilenceEndpoint()
        endpoint.feed(4000.0, true, true, endOfTurn = true) shouldBe false
        endpoint.feed(40.0, true, false, endOfTurn = true) shouldBe false
        endpoint.feed(40.0, true, false, endOfTurn = true) shouldBe false
        endpoint.feed(40.0, true, false, endOfTurn = true) shouldBe true
    }

    test("no text, no endpoint however long the silence") {
        val endpoint = VoiceSilenceEndpoint()
        repeat(50) {
            endpoint.feed(40.0, false, false, endOfTurn = true) shouldBe false
        }
    }

    test("quiet speech with arriving words is never cut off") {
        val endpoint = VoiceSilenceEndpoint()
        // Below the energy threshold, but text keeps changing.
        repeat(30) {
            endpoint.feed(120.0, true, true, endOfTurn = false) shouldBe false
        }
        // Words stop arriving: now the pause endpoints.
        repeat(9) {
            endpoint.feed(120.0, true, false, endOfTurn = false) shouldBe false
        }
        endpoint.feed(120.0, true, false, endOfTurn = false) shouldBe true
    }

    test("speech resuming resets the silence count") {
        val endpoint = VoiceSilenceEndpoint()
        repeat(9) { endpoint.feed(40.0, true, false, false) }
        endpoint.feed(4000.0, true, false, false) shouldBe false
        repeat(9) {
            endpoint.feed(40.0, true, false, false) shouldBe false
        }
        endpoint.feed(40.0, true, false, false) shouldBe true
    }

    test("rms energy of a chunk") {
        VoiceSilenceEndpoint.rms(shortArrayOf(0, 0, 0), 3) shouldBe 0.0
        VoiceSilenceEndpoint.rms(shortArrayOf(1000, -1000), 2) shouldBe 1000.0
        VoiceSilenceEndpoint.rms(shortArrayOf(1000), 0) shouldBe 0.0
    }

    test("segment auto-commits once, listening continues, no duplicate") {
        val tracker = VoiceSegmentTracker()
        tracker.onPartial("কাজ") shouldBe "কাজ"
        tracker.onPartial("কাজ হচ্ছে") shouldBe "কাজ হচ্ছে"
        tracker.onPartial("কাজ হচ্ছে") shouldBe null
        // Silence endpoint delivers the finished segment.
        tracker.onEndpoint("কাজ হচ্ছে।") shouldBe "কাজ হচ্ছে।"
        tracker.deliveredSegments shouldBe 1
        // Stop right after must not deliver it again.
        tracker.onStop("কাজ হচ্ছে।") shouldBe null
        tracker.onStop("") shouldBe null
        // Next sentence in the same session delivers normally.
        tracker.onPartial("আবার বলছি") shouldBe "আবার বলছি"
        tracker.onEndpoint("আবার বলছি।") shouldBe "আবার বলছি।"
        tracker.deliveredSegments shouldBe 2
    }

    test("stop commits the pending tail, tail never lost") {
        val tracker = VoiceSegmentTracker()
        tracker.onPartial("hello world")
        // Finish pass returns nothing new: partial is the tail.
        tracker.onStop("") shouldBe "hello world"
        tracker.onStop("hello world") shouldBe null
    }

    test("identical consecutive sentences both deliver") {
        val tracker = VoiceSegmentTracker()
        tracker.onPartial("হ্যাঁ।")
        tracker.onEndpoint("হ্যাঁ।") shouldBe "হ্যাঁ।"
        tracker.onPartial("হ্যাঁ।")
        tracker.onEndpoint("হ্যাঁ।") shouldBe "হ্যাঁ।"
        tracker.deliveredSegments shouldBe 2
    }

    test("cancel discards composing only, delivered segments stay") {
        val tracker = VoiceSegmentTracker()
        tracker.onPartial("first sentence.")
        tracker.onEndpoint("first sentence.") shouldBe "first sentence."
        tracker.onPartial("second partial")
        tracker.onCancel() shouldBe true
        tracker.currentPartial shouldBe ""
        tracker.deliveredSegments shouldBe 1
        // Nothing composing: cancel discards nothing.
        tracker.onCancel() shouldBe false
    }

    test("fake segment journey: field text grows while still listening") {
        // Deterministic stand-in for the emulator audio journey:
        // partials compose in the field, segment one auto-commits on
        // the endpoint, segment two appends after it, stop commits
        // the tail. Field assembly uses the same spacing rule as
        // the IME controller.
        val tracker = VoiceSegmentTracker()
        val endpoint = VoiceSilenceEndpoint()
        var field = ""
        var composing = ""
        fun fieldNow() = field + composing
        fun commit(segment: String?) {
            if (segment == null) return
            val prepared = VoiceText.prepare(
                listOf(segment), field.lastOrNull(),
            ) ?: return
            field += prepared
            composing = ""
        }
        fun partial(text: String) {
            val shown = tracker.onPartial(text) ?: return
            composing = VoiceText.prepare(
                listOf(shown), field.lastOrNull(),
            ) ?: ""
        }
        fun quietChunks(count: Int, endOfTurn: Boolean = false): Boolean {
            var hit = false
            repeat(count) {
                if (endpoint.feed(40.0, true, false, endOfTurn)) hit = true
            }
            return hit
        }

        partial("কাজ")
        fieldNow() shouldBe "কাজ"
        partial("কাজ হচ্ছে।")
        fieldNow() shouldBe "কাজ হচ্ছে।"
        // One second of quiet: auto-commit, still listening.
        quietChunks(10) shouldBe true
        commit(tracker.onEndpoint("কাজ হচ্ছে।"))
        endpoint.reset()
        field shouldBe "কাজ হচ্ছে।"
        // Second sentence appends with correct Bangla spacing.
        partial("এখন ঠিক আছে।")
        fieldNow() shouldBe "কাজ হচ্ছে। এখন ঠিক আছে।"
        quietChunks(10) shouldBe true
        commit(tracker.onEndpoint("এখন ঠিক আছে।"))
        endpoint.reset()
        field shouldBe "কাজ হচ্ছে। এখন ঠিক আছে।"
        // English tail committed by stop tap.
        partial("It works now.")
        commit(tracker.onStop("It works now."))
        field shouldBe "কাজ হচ্ছে। এখন ঠিক আছে। It works now."
        tracker.deliveredSegments shouldBe 3
    }

    test("gate4: typing while listening commits partial, mic and hide keep meaning") {
        VoiceTypingInterrupt.decide(true, isMicOrHide = false) shouldBe
            VoiceTypingInterrupt.Action.COMMIT_PARTIAL_AND_CANCEL
        VoiceTypingInterrupt.decide(true, isMicOrHide = true) shouldBe
            VoiceTypingInterrupt.Action.ALLOW
        VoiceTypingInterrupt.decide(false, isMicOrHide = false) shouldBe
            VoiceTypingInterrupt.Action.ALLOW
        // Field assembly: partial committed once, typed key after it,
        // a late dictation tail can never replace the typed text.
        val tracker = VoiceSegmentTracker()
        tracker.onPartial("কাজ হচ্ছে")
        val committed = tracker.onStop("কাজ হচ্ছে")
        committed shouldBe "কাজ হচ্ছে"
        tracker.onStop("কাজ হচ্ছে আরো") shouldBe null
        (committed + "x") shouldBe "কাজ হচ্ছেx"
    }

    test("gate4: stop-then-hide finalizes tail, plain cancel discards") {
        VoiceCancelDecision.decide(
            stopRequested = true, cancelled = false,
            alreadyNotified = false,
        ) shouldBe VoiceCancelDecision.Action.FINALIZE_TAIL
        VoiceCancelDecision.decide(
            stopRequested = false, cancelled = false,
            alreadyNotified = false,
        ) shouldBe VoiceCancelDecision.Action.DISCARD_PARTIAL
        VoiceCancelDecision.decide(
            stopRequested = true, cancelled = true,
            alreadyNotified = false,
        ) shouldBe VoiceCancelDecision.Action.DISCARD_PARTIAL
        VoiceCancelDecision.decide(
            stopRequested = true, cancelled = false,
            alreadyNotified = true,
        ) shouldBe VoiceCancelDecision.Action.NONE
    }

    test("gate4: short utterance detects on silence or stop, not 3 seconds") {
        // One second spoken, one second quiet: detect now.
        VoiceLidBuffer.shouldDetect(
            bufferedSamples = 32000, speechSeen = true,
            silenceChunks = 10, stopRequested = false,
            elapsedSamples = 32000, nextDetectAtElapsed = 48000,
        ) shouldBe true
        VoiceLidBuffer.isFinalAttempt(32000, true, 10, false) shouldBe true
        // Stop after half a second: detect on what was spoken.
        VoiceLidBuffer.shouldDetect(
            bufferedSamples = 8000, speechSeen = true,
            silenceChunks = 0, stopRequested = true,
            elapsedSamples = 32000, nextDetectAtElapsed = 48000,
        ) shouldBe true
        // Still speaking at one second: keep buffering.
        VoiceLidBuffer.shouldDetect(
            bufferedSamples = 16000, speechSeen = true,
            silenceChunks = 0, stopRequested = false,
            elapsedSamples = 16000, nextDetectAtElapsed = 48000,
        ) shouldBe false
        // Nothing buffered: nothing to detect.
        VoiceLidBuffer.shouldDetect(
            bufferedSamples = 0, speechSeen = false,
            silenceChunks = 0, stopRequested = true,
            elapsedSamples = 32000, nextDetectAtElapsed = 48000,
        ) shouldBe false
        // Best guess above chance saves the short utterance.
        val candidates = VoiceCatalog.featuredBundleAllLanguages
        LidResult.bestForShortUtterance(
            LidResult("bn", 0.40f), candidates,
        ) shouldBe "bn"
        LidResult.bestForShortUtterance(
            LidResult("bn", 0.10f), candidates,
        ) shouldBe null
        LidResult.bestForShortUtterance(
            LidResult("fr", 0.90f), candidates,
        ) shouldBe null
    }

    test("v152 ANR: bundle one pack by keyboard/last spoken, no LID") {
        val candidates = VoiceCatalog.featuredBundleAllLanguages
        // English US keyboard -> English pack directly, first and
        // later utterances (last spoken), never Detect.
        VoiceUtterancePlanner.bundlePlan(0, "en", candidates) shouldBe
            VoiceUtterancePlanner.Plan.Direct("en")
        VoiceUtterancePlanner.bundlePlan(1, "en", candidates, "en") shouldBe
            VoiceUtterancePlanner.Plan.Direct("en")
        VoiceUtterancePlanner.bundlePlan(0, "bn", candidates) shouldBe
            VoiceUtterancePlanner.Plan.Direct("bn")
        // Last spoken wins over keyboard language later on.
        VoiceUtterancePlanner.bundlePlan(2, "en", candidates, "hi") shouldBe
            VoiceUtterancePlanner.Plan.Direct("hi")
        // Unknown keyboard language and nothing spoken: Detect.
        VoiceUtterancePlanner.bundlePlan(0, null, candidates) shouldBe
            VoiceUtterancePlanner.Plan.Detect(candidates)
        VoiceUtterancePlanner.bundlePlan(0, "fr", candidates) shouldBe
            VoiceUtterancePlanner.Plan.Detect(candidates)
        // Featured single rows decode directly; other multi
        // packs still detect; single pack is direct.
        VoiceUtterancePlanner.singlePlan(
            listOf("en", "es", "it", "pt"), "en-es-it-pt",
        ) shouldBe VoiceUtterancePlanner.Plan.Direct("en")
        VoiceUtterancePlanner.singlePlan(
            listOf("hi", "mr", "ur"), "hi-mr-ur",
        ) shouldBe VoiceUtterancePlanner.Plan.Direct("hi")
        VoiceUtterancePlanner.singlePlan(listOf("tr", "az"), "tr-az") shouldBe
            VoiceUtterancePlanner.Plan.Detect(listOf("tr", "az"))
        VoiceUtterancePlanner.singlePlan(listOf("bn"), "bn") shouldBe
            VoiceUtterancePlanner.Plan.Direct("bn")
    }

    test("gate4: ten minute limit warns at nine and stops at ten") {
        val nine = VoiceSessionLimit.WARN_AFTER_MS
        val ten = VoiceSessionLimit.MAX_MS
        VoiceSessionLimit.shouldWarnElapsed(nine - 1, false) shouldBe false
        VoiceSessionLimit.shouldWarnElapsed(nine, false) shouldBe true
        VoiceSessionLimit.shouldWarnElapsed(nine, true) shouldBe false
        VoiceSessionLimit.shouldWarnElapsed(ten, false) shouldBe false
        VoiceSessionLimit.shouldStopElapsed(ten - 1) shouldBe false
        VoiceSessionLimit.shouldStopElapsed(ten) shouldBe true
        VoiceSessionLimit.WARNING_TEXT.contains("1 minute") shouldBe true
        VoiceSessionLimit.STOPPED_TEXT.contains("10 minutes") shouldBe true
    }

    test("v1.5.3 pacing: one native thread, throttled partials") {
        VoiceInferencePacing.NATIVE_THREADS shouldBe 1
        VoiceInferencePacing.shouldPublishPartial(1000, 0, false) shouldBe true
        VoiceInferencePacing.shouldPublishPartial(1100, 1000, false) shouldBe false
        VoiceInferencePacing.shouldPublishPartial(1300, 1000, false) shouldBe true
        VoiceInferencePacing.shouldPublishPartial(1100, 1000, true) shouldBe true
        VoiceInferencePacing.yieldAfterPushMs(10, true) shouldBe 0
        VoiceInferencePacing.yieldAfterPushMs(50, true) shouldBe 10
        VoiceInferencePacing.yieldAfterPushMs(200, true) shouldBe 20
        // Backlog: never yield, decoding must catch up (M2).
        VoiceInferencePacing.yieldAfterPushMs(50, false) shouldBe 0
        VoiceInferencePacing.yieldAfterPushMs(200, false) shouldBe 0
        VoiceInferencePacing.pushSliceSizes(0) shouldBe emptyList()
        VoiceInferencePacing.pushSliceSizes(1600) shouldBe listOf(1600)
        VoiceInferencePacing.pushSliceSizes(20000) shouldBe
            listOf(8000, 8000, 4000)
    }
})

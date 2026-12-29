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
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gate round 11 regressions (reviewer mediums on PR 31):
 * typing after stop keeps the detached tail, suggestion
 * publication is atomic with clear and the strip stays cleared
 * until new results apply, the watchdog stops (never releases)
 * the recorder after recovery, and a wedged session still
 * counts for scoped download/delete waits.
 */
class VoiceGateRound11Test : FunSpec({

    fun source(path: String): String {
        val candidates = listOf(
            File("src/main/$path"),
            File("app/src/main/$path"),
        )
        return candidates.first { it.isFile }.readText()
    }

    test("typing after stop runs finalize bookkeeping in scope") {
        val controller = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/keyboard3/ImeController.kt",
        )
        // The guard ports finalizeStoppedTail bookkeeping into
        // its own scope instead of only committing the visible
        // partial: detached flag, insert end, char-before and
        // anchor are recorded before the typed key proceeds.
        controller.contains(
            "fun UpdateImeStateScope.finalizeStoppedTailInScope()",
        ) shouldBe true
        controller.contains("fun recordDetachedTail()") shouldBe true
        val guardStart = controller.indexOf("guardHandler = {")
        val guard = controller.substring(
            guardStart,
            controller.indexOf("val onStarted", guardStart),
        )
        guard.contains("finalizeStoppedTailInScope()") shouldBe true
        // Only the synchronous end callback is suppressed; the
        // stopped session itself still decodes detached.
        guard.contains("notifyEnd = false") shouldBe true
        // Both finalize paths share the same bookkeeping.
        controller.split("recordDetachedTail()").size shouldBe 4
    }

    test("cleared until new results apply, stale publish refused") {
        val gate = SuggestionRequestGate()
        val first = gate.beginRequest()
        gate.publishIfLatest(first) { } shouldBe true
        // Password field clear, then a new request begins: the
        // strip stays cleared while it searches.
        gate.clear()
        val second = gate.beginRequest()
        gate.isCleared() shouldBe true
        // Assembly from before the clear cannot refill it.
        gate.publishIfCurrentAndNotCleared(first) { } shouldBe false
        gate.publishIfCurrentAndNotCleared(second) { } shouldBe
            false
        // Applying the new results reopens the strip.
        var applied = false
        gate.publishIfLatest(second) { applied = true } shouldBe true
        applied shouldBe true
        gate.isCleared() shouldBe false
        gate.publishIfCurrentAndNotCleared(second) { } shouldBe true
        // A clear after that refuses both the applied request
        // and any assembly snapshot from before it.
        gate.clear()
        gate.publishIfLatest(second) { } shouldBe false
        gate.publishIfCurrentAndNotCleared(second) { } shouldBe
            false
    }

    test("publication atomic with clear under concurrency") {
        val gate = SuggestionRequestGate()
        val request = gate.beginRequest()
        val publishEntered = CountDownLatch(1)
        val releasePublish = CountDownLatch(1)
        val clearDone = AtomicBoolean(false)
        val publisher = Thread {
            gate.publishIfLatest(request) {
                publishEntered.countDown()
                releasePublish.await(5, TimeUnit.SECONDS)
            }
        }
        publisher.start()
        publishEntered.await(5, TimeUnit.SECONDS) shouldBe true
        val clearer = Thread {
            gate.clear { clearDone.set(true) }
        }
        clearer.start()
        // The clear cannot interleave inside the publication:
        // it waits for the gate lock, then wins afterwards.
        Thread.sleep(150)
        clearDone.get() shouldBe false
        releasePublish.countDown()
        publisher.join(5_000)
        clearer.join(5_000)
        clearDone.get() shouldBe true
        gate.isCleared() shouldBe true
        gate.publishIfLatest(request) { } shouldBe false
    }

    test("watchdog recovery before stop, stop-only recorder") {
        val manager = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/OfflineVoiceManager.kt",
        )
        val recoverStart = manager.indexOf(
            "private suspend fun recoverWedgedSession(",
        )
        val recover = manager.substring(
            recoverStart,
            manager.indexOf("private suspend fun awaitRecorderOwnership"),
        )
        // No recorder release anywhere in watchdog recovery.
        recover.contains("releaseIfReaderDead") shouldBe false
        recover.contains("forceRelease") shouldBe false
        // Recovery bookkeeping and error delivery complete
        // before the recorder is stopped.
        val stopAt = recover.indexOf("control.recorder?.stop()")
        (stopAt > recover.indexOf("engine = VoiceEngine()")) shouldBe
            true
        (stopAt > recover.indexOf("onError(message)")) shouldBe true
        recover.contains("requestCancel(stopRecorder = false)") shouldBe
            true
        // Gate 4 final: post-claim recovery is try-finally with
        // the recorder stop in finally, and the error callback
        // is runCatching-guarded, so a throwing onError can
        // never leave the mic recording indefinitely.
        val tryAt = recover.indexOf("try {")
        val finallyAt = recover.indexOf("} finally {")
        (tryAt > recover.indexOf("if (!claimed) return")) shouldBe
            true
        (finallyAt > recover.indexOf("onError(message)")) shouldBe
            true
        (stopAt > finallyAt) shouldBe true
        recover.contains("runCatching { onError(message) }") shouldBe
            true
        recover.contains(
            "runCatching { control.recorder?.stop() }",
        ) shouldBe true
        // Wedged session retires from joins but stays counted.
        recover.contains("sessions.retireWedged(control, job)") shouldBe
            true
    }

    test("recorder release refused while reader alive") {
        var readerAlive = true
        var releases = 0
        val owner = VoiceRecorderOwnership.Owner(
            isReaderAlive = { readerAlive },
            releaseRecorder = { releases++ },
        )
        owner.releaseIfReaderDead() shouldBe false
        releases shouldBe 0
        readerAlive = false
        owner.releaseIfReaderDead() shouldBe true
        owner.releaseIfReaderDead() shouldBe true
        releases shouldBe 1
    }

    test("wedged session counted for download delete idle") {
        val registry = VoiceSessionRegistry<String>()
        val wedgedJob = Job()
        registry.installCurrent("wedged")
        registry.setCurrentJob("wedged", wedgedJob)
        registry.retireWedged("wedged", wedgedJob)
        // Out of current/joins, still in the scoped wait set.
        registry.current shouldBe null
        registry.detachedEntries() shouldBe emptyList()
        registry.controlsUsing(setOf("bn")) {
            setOf("bn")
        } shouldBe listOf("wedged")
        registry.jobsUsing(setOf("bn")) {
            setOf("bn")
        } shouldBe listOf(wedgedJob)
        // The manager predicate counts wedged despite finished.
        val manager = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/OfflineVoiceManager.kt",
        )
        manager.contains(
            ".none { !it.finished || it.wedged }",
        ) shouldBe true
        // Once the job actually completes it leaves the wait set.
        wedgedJob.complete()
        registry.controlsUsing(setOf("bn")) {
            setOf("bn")
        } shouldBe emptyList()
    }
})

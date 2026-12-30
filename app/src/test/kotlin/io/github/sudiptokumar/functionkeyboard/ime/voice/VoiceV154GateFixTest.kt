/*
 * Copyright (C) 2026 The Function Keyboard Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package io.github.sudiptokumar.functionkeyboard.ime.voice

import io.github.sudiptokumar.functionkeyboard.app.settings.advanced.ShareWorkspaceSweeper
import io.github.sudiptokumar.functionkeyboard.ime.keyboard.IncognitoResolver
import io.github.sudiptokumar.functionkeyboard.ime.keyboard.toggle
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.file.Files

/**
 * Gate 3/5/6 fix regressions for PR #32: share sweep without a
 * timer, Obtainium metadata, legacy marker migration in place,
 * incognito toggle not persisting from a no-learning field,
 * unused tinypar not verified, verified-hash session cache,
 * selected language in top 10, pointer-move coalescing wiring.
 */
class VoiceV154GateFixTest : FunSpec({

    fun source(path: String): String {
        val candidates = listOf(
            File("src/main/$path"),
            File("app/src/main/$path"),
        )
        return candidates.first { it.isFile }.readText()
    }

    fun repoFile(path: String): String {
        val candidates = listOf(File("../$path"), File(path))
        return candidates.first { it.isFile }.readText()
    }

    test("share sweep keeps current, removes stale, no timer") {
        val root = Files.createTempDirectory("share-sweep").toFile()
        try {
            val stale = File(root, "stale").apply { mkdirs() }
            File(stale, "backup.zip").writeText("old")
            val current = File(root, "current").apply { mkdirs() }
            File(current, "backup.zip").writeText("new")
            ShareWorkspaceSweeper.markCurrent(current)
            ShareWorkspaceSweeper.sweep(root) shouldBe 1
            stale.exists() shouldBe false
            File(current, "backup.zip").exists() shouldBe true
            // Chooser result unmarks; next sweep reclaims it.
            ShareWorkspaceSweeper.clearCurrent()
            ShareWorkspaceSweeper.sweep(root) shouldBe 1
            current.exists() shouldBe false
        } finally {
            ShareWorkspaceSweeper.clearCurrent()
            root.deleteRecursively()
        }
        val backup = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "app/settings/advanced/BackupScreen.kt",
        )
        backup.contains("120_000") shouldBe false
        backup.contains("delay(") shouldBe false
        backup.contains("ShareWorkspaceSweeper.sweep(") shouldBe true
        backup.contains("ShareWorkspaceSweeper.markCurrent(") shouldBe
            true
        backup.contains("shareChooserLauncher.launch(") shouldBe true
        val app = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "FlorisApplication.kt",
        )
        app.contains("ShareWorkspaceSweeper.sweep(") shouldBe true
    }

    test("obtainium stable prereleases, no debug asset, no preview") {
        val stable = repoFile("fastlane/obtainium/stable.json")
        // Releases are prereleases: stable must include them.
        stable.contains("includePrereleases\\\":true") shouldBe true
        // Anchored version-only regex excludes -debug-signed.
        val regex = Regex(
            "^function-keyboard-v[0-9]+\\.[0-9]+\\.[0-9]+\\.apk$",
        )
        regex.matches("function-keyboard-v1.5.4.apk") shouldBe true
        regex.matches(
            "function-keyboard-v1.5.4-debug-signed.apk",
        ) shouldBe false
        stable.contains("debug-signed") shouldBe false
        // Preview track removed: no .beta asset is ever published.
        File("../fastlane/obtainium/preview.json").exists() shouldBe
            false
        File("fastlane/obtainium/preview.json").exists() shouldBe
            false
    }

    test("legacy marker migrates in place, no re-download") {
        val dir = Files.createTempDirectory("legacy-marker").toFile()
        try {
            val file = VoiceModelFile(
                name = "xx.tzf.gz",
                url = "https://huggingface.co/xx",
                sizeBytes = 10,
                sha256 = "b".repeat(64),
            )
            val installed = File(dir, file.installedName)
            installed.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
            File(dir, file.markerName).writeText("${file.sha256}\n")
            VoiceModelStore.isLegacyFile(dir, file) shouldBe true
            VoiceModelStore.isFileInstalled(dir, file) shouldBe false
            VoiceModelStore.hasOrphanFiles(dir, file) shouldBe true
            // In place: same bytes, marker upgraded to v2.
            VoiceModelStore.migrateLegacyMarker(dir, file) shouldBe
                true
            installed.readBytes().toList() shouldBe
                listOf<Byte>(1, 2, 3, 4, 5)
            VoiceModelStore.isFileInstalled(dir, file) shouldBe true
            VoiceModelStore.verifyInstalledFile(dir, file) shouldBe
                true
            VoiceModelStore.hasOrphanFiles(dir, file) shouldBe false
            // Wrong pinned hash never migrates.
            val bad = file.copy(sha256 = "c".repeat(64))
            File(dir, bad.markerName).writeText("${file.sha256}\n")
            VoiceModelStore.migrateLegacyMarker(dir, bad) shouldBe
                false
        } finally {
            dir.deleteRecursively()
        }
        val screen = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "app/settings/voice/VoiceScreen.kt",
        )
        screen.contains("migrateAllLegacyMarkers") shouldBe true
        screen.contains("could not be upgraded") shouldBe true
        screen.contains("hasOrphanPackFiles") shouldBe true
        screen.contains("deleteLegacyHelpers") shouldBe true
        screen.contains("Old voice file found") shouldBe true
    }

    test("incognito toggle in no-learning field never persists") {
        val inNoLearn = IncognitoResolver.toggle(
            editorNoPersonalizedLearning = true,
            currentlyIncognito = true,
        )
        inNoLearn.nowIncognito shouldBe true
        inNoLearn.persist shouldBe false
        val normalOff = IncognitoResolver.toggle(
            editorNoPersonalizedLearning = false,
            currentlyIncognito = false,
        )
        normalOff.nowIncognito shouldBe true
        normalOff.persist shouldBe true
        val normalOn = IncognitoResolver.toggle(
            editorNoPersonalizedLearning = false,
            currentlyIncognito = true,
        )
        normalOn.nowIncognito shouldBe false
        normalOn.persist shouldBe true
        val controller = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/keyboard3/ImeController.kt",
        )
        controller.contains("if (toggle.persist) scope.launch") shouldBe
            true
    }

    test("tinypar unused not verified, verify before free, cache") {
        VoiceCatalog.usedHelperFiles.map { it.name } shouldBe
            listOf("silero_vad.onnx.gz", "tinylid.bin.gz")
        val catalog = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/VoiceCatalog.kt",
        )
        catalog.contains("VoiceCatalog.usedHelperFiles") shouldBe true
        val manager = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/OfflineVoiceManager.kt",
        )
        val verifyAt = manager.indexOf("verifyPackOrThrow(")
        val freeAt = manager.indexOf("TinyAsrNative.freeModels")
        (verifyAt in 0 until freeAt) shouldBe true
        manager.contains("VoiceVerifiedCache()") shouldBe true
        // Cache: same file+marker hits, changed mtime misses.
        val dir = Files.createTempDirectory("verified-cache").toFile()
        try {
            val file = VoiceModelFile(
                name = "yy.tzf.gz",
                url = "https://huggingface.co/yy",
                sizeBytes = 10,
                sha256 = "d".repeat(64),
            )
            val installed = File(dir, file.installedName)
            installed.writeBytes(byteArrayOf(7, 7, 7))
            File(dir, file.markerName).writeText(
                VoiceModelStore.markerContent(file, installed),
            )
            val cache = VoiceVerifiedCache()
            VoiceModelStore.verifyInstalledFile(
                dir, file, cache,
            ) shouldBe true
            val hash = File(dir, file.markerName)
                .readLines()[2].trim()
            cache.isVerified(cache.keyFor(installed, hash)) shouldBe
                true
            installed.setLastModified(
                installed.lastModified() + 10_000,
            )
            cache.isVerified(cache.keyFor(installed, hash)) shouldBe
                false
        } finally {
            dir.deleteRecursively()
        }
    }

    test("selected language always in top 10, saveable, collapse") {
        val top = VoiceCatalog.topLanguageOptions(
            installedIds = emptySet(),
            selectedCode = "ja",
        )
        top.size shouldBe 10
        top.map { it.code }.contains("ja") shouldBe true
        top.take(3).map { it.code } shouldBe listOf("en", "bn", "hi")
        // Installed priority preserved after selected.
        val withInstalled = VoiceCatalog.topLanguageOptions(
            installedIds = setOf("ko"),
            selectedCode = "ja",
        )
        withInstalled.map { it.code }.containsAll(
            listOf("ja", "ko"),
        ) shouldBe true
        val screen = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "app/settings/voice/VoiceScreen.kt",
        )
        screen.contains("rememberSaveable") shouldBe true
        screen.contains("animateScrollToItem(") shouldBe true
        screen.contains("selectedCode = selectedCode") shouldBe true
    }

    test("progress flush and verifying clear wiring") {
        val manager = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/VoiceDownloadManager.kt",
        )
        manager.contains("pendingProgress") shouldBe true
        manager.contains("scheduleFlush") shouldBe true
        manager.contains("publishFinal") shouldBe true
        manager.contains("current.verifying") shouldBe true
    }

    test("pointer moves coalesced sequentially, no launch per move") {
        val tracker = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/keyboard3/interaction/PointerTracker.kt",
        )
        val inputAt = tracker.indexOf("fun Modifier.trackPointerInput")
        val input = tracker.substring(inputAt)
        input.contains("PointerMoveCoalescer") shouldBe true
        input.contains("flushPendingMove()") shouldBe true
        // Coalescer keeps only the latest move.
        val coalescer =
            io.github.sudiptokumar.functionkeyboard.ime.keyboard3
                .interaction.PointerMoveCoalescer<Int>()
        coalescer.offer(1) shouldBe true
        coalescer.offer(2) shouldBe false
        coalescer.offer(3) shouldBe false
        coalescer.take() shouldBe 3
        coalescer.markIdleIfEmpty() shouldBe true
        coalescer.offer(4) shouldBe true
        coalescer.take() shouldBe 4
    }

    test("play doc system voice audio sentence is truthful") {
        val doc = repoFile(
            "docs/google-play-listing-and-data-safety.md",
        )
        doc.contains("System\n  voice is different") shouldBe true
        doc.contains("under its own privacy policy") shouldBe true
        doc.contains(
            "Audio is processed on-device and never",
        ) shouldBe false
    }
})

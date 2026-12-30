/*
 * Copyright (C) 2026 The Function Keyboard Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package io.github.sudiptokumar.functionkeyboard.ime.voice

import io.github.sudiptokumar.functionkeyboard.app.settings.advanced.BackupExportSafety
import io.github.sudiptokumar.functionkeyboard.ime.keyboard.IncognitoMode
import io.github.sudiptokumar.functionkeyboard.ime.keyboard.IncognitoResolver
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.file.Files

/**
 * v1.5.4 fix-all regressions: safety audit fixes, hang fixes
 * and the top-10 voice list. Behavioral tests against the pure
 * decision classes production runs, plus wiring checks that
 * the fixes stay connected in the real screens/manager.
 */
class VoiceV154FixAllTest : FunSpec({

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

    test("backup off everywhere, export kept") {
        val manifest = source("AndroidManifest.xml")
        manifest.contains("android:allowBackup=\"false\"") shouldBe true
        val legacy = source("res/xml/backup_rules.xml")
        // Empty rules meant back-up-everything; now explicit.
        legacy.contains("<include") shouldBe false
        for (domain in listOf(
            "root", "file", "database", "sharedpref", "external",
        )) {
            legacy.contains(
                "<exclude domain=\"$domain\" path=\".\" />",
            ) shouldBe true
        }
        val rules = source("res/xml/data_extraction_rules.xml")
        rules.contains("<include") shouldBe false
        // Both cloud and transfer exclude all five domains.
        rules.split("<exclude").size - 1 shouldBe 10
        // In-app export screen still exists and warns plainly.
        val backup = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "app/settings/advanced/BackupScreen.kt",
        )
        backup.contains("BackupExportSafety.UNENCRYPTED_WARNING") shouldBe
            true
    }

    test("editor no-learning wins over FORCE_OFF") {
        IncognitoResolver.isIncognito(
            IncognitoMode.FORCE_OFF,
            editorNoPersonalizedLearning = true,
            dynamicForced = false,
        ) shouldBe true
        IncognitoResolver.isIncognito(
            IncognitoMode.FORCE_OFF,
            editorNoPersonalizedLearning = false,
            dynamicForced = false,
        ) shouldBe false
        IncognitoResolver.isIncognito(
            IncognitoMode.FORCE_ON,
            editorNoPersonalizedLearning = false,
            dynamicForced = false,
        ) shouldBe true
        IncognitoResolver.isIncognito(
            IncognitoMode.DYNAMIC_ON_OFF,
            editorNoPersonalizedLearning = false,
            dynamicForced = true,
        ) shouldBe true
        val controller = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/keyboard3/ImeController.kt",
        )
        controller.contains("IncognitoResolver.isIncognito(") shouldBe true
        controller.contains("IncognitoResolver.toggle(") shouldBe true
    }

    test("system voice password guard and field recheck stay wired") {
        VoicePasswordGate.shouldRefuse(
            isPasswordEditor = true,
            voiceActive = false,
            offlineMode = false,
        ) shouldBe true
        val activity = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/VoiceInputActivity.kt",
        )
        activity.contains("startedIn.isPassword") shouldBe true
        activity.contains(
            "VoiceSystemVoiceCommit.refusalText(",
        ) shouldBe true
    }

    test("backup export drops sensitive clips, share copy deleted") {
        val items = listOf("a" to false, "secret" to true, "b" to false)
        BackupExportSafety.excludeSensitive(items) { it.second }
            .map { it.first } shouldBe listOf("a", "b")
        val backup = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "app/settings/advanced/BackupScreen.kt",
        )
        backup.contains("excludeSensitive(") shouldBe true
        backup.contains("ShareWorkspaceSweeper.markCurrent(") shouldBe true
    }

    test("model marker v2 verify on load, legacy refused") {
        val dir = Files.createTempDirectory("voice-marker").toFile()
        try {
            val file = VoiceModelFile(
                name = "xx.tzf.gz",
                url = "https://huggingface.co/xx",
                sizeBytes = 10,
                sha256 = "a".repeat(64),
            )
            val installed = File(dir, file.installedName)
            installed.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
            // Legacy marker (hash only): not v2-installed until the
            // in-place migration runs (gate fix test covers it).
            File(dir, file.markerName).writeText("${file.sha256}\n")
            VoiceModelStore.isFileInstalled(dir, file) shouldBe false
            VoiceModelStore.verifyInstalledFile(dir, file) shouldBe false
            // Marker v2 from the verified install: verifies.
            File(dir, file.markerName).writeText(
                VoiceModelStore.markerContent(file, installed),
            )
            VoiceModelStore.isFileInstalled(dir, file) shouldBe true
            VoiceModelStore.verifyInstalledFile(dir, file) shouldBe true
            // Same-size tamper: size check passes, hash refuses.
            installed.writeBytes(byteArrayOf(9, 9, 9, 9, 9))
            VoiceModelStore.isFileInstalled(dir, file) shouldBe true
            VoiceModelStore.verifyInstalledFile(dir, file) shouldBe false
            // Truncation: both refuse.
            installed.writeBytes(byteArrayOf(1, 2))
            VoiceModelStore.isFileInstalled(dir, file) shouldBe false
            VoiceModelStore.verifyInstalledFile(dir, file) shouldBe false
        } finally {
            dir.deleteRecursively()
        }
        val manager = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/OfflineVoiceManager.kt",
        )
        val verifyAt = manager.indexOf("verifyPackOrThrow")
        val loadAt = manager.indexOf("TinyAsrNative.loadModels")
        (verifyAt in 0 until loadAt) shouldBe true
        manager.contains("verifyHelpersOrThrow") shouldBe true
    }

    test("sensitive screens have no browsable deep link") {
        val routes = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "app/Routes.kt",
        )
        for (path in listOf(
            "settings/other/backup",
            "settings/other/restore",
            "settings/clipboard",
            "settings/dictionary",
            "settings/function-row/custom-macros",
            "ext/import",
            "ext/edit",
        )) {
            routes.contains("@Deeplink(\"$path\")") shouldBe false
        }
        routes.contains("composable<Settings.Backup>") shouldBe true
        routes.contains("composable<Ext.Import>") shouldBe true
    }

    test("progress throttle and download scope off main") {
        VoiceProgressThrottle.shouldPublish(
            null, 0L, 0.1f, 1_000L,
        ) shouldBe true
        // Tiny move, too soon: held back.
        VoiceProgressThrottle.shouldPublish(
            0.100f, 1_000L, 0.105f, 1_050L,
        ) shouldBe false
        // One percent move: publish.
        VoiceProgressThrottle.shouldPublish(
            0.100f, 1_000L, 0.111f, 1_050L,
        ) shouldBe true
        // Interval elapsed: publish.
        VoiceProgressThrottle.shouldPublish(
            0.100f, 1_000L, 0.101f, 1_250L,
        ) shouldBe true
        // Completion always publishes.
        VoiceProgressThrottle.shouldPublish(
            0.999f, 1_000L, 1f, 1_010L,
        ) shouldBe true
        val manager = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "ime/voice/VoiceDownloadManager.kt",
        )
        manager.contains("Dispatchers.Default") shouldBe true
        manager.contains("Dispatchers.Main") shouldBe false
    }

    test("popup clears before emit, cancel launch skipped when idle") {
        val tracker = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/ime/" +
                "keyboard3/interaction/PointerTracker.kt",
        )
        val clearAt = tracker.indexOf(
            "Popup clear before emit (v1.5.4 hang fix): finger",
        )
        val emitAt = tracker.indexOf(
            "output?.let { emit(it) }", clearAt,
        )
        (clearAt >= 0 && emitAt > clearAt) shouldBe true
        tracker.contains(
            "if (pointerTracker.hasTrackedPointer())",
        ) shouldBe true
    }

    test("top 10 voice list order and search bypass wiring") {
        val top = VoiceCatalog.topLanguageOptions(emptySet())
        top.size shouldBe 10
        top.take(3).map { it.code } shouldBe listOf("en", "bn", "hi")
        top.map { it.code }.toSet().size shouldBe 10
        // Installed language jumps into the top 10.
        val japanese = VoiceCatalog.singleLanguageOptions
            .first { it.code == "ja" }
        val withInstalled = VoiceCatalog.topLanguageOptions(
            setOf(japanese.packId),
        )
        withInstalled.size shouldBe 10
        withInstalled[3].code shouldBe "ja"
        // All 73 still exist for Show all and search.
        VoiceCatalog.singleLanguageOptions.size shouldBe 73
        val screen = source(
            "kotlin/io/github/sudiptokumar/functionkeyboard/" +
                "app/settings/voice/VoiceScreen.kt",
        )
        screen.contains("LazyColumn(") shouldBe true
        screen.contains("itemsIndexed(") shouldBe true
        screen.contains("ScrollableScreenColumn") shouldBe false
        screen.contains("Show all ") shouldBe true
        screen.contains("LucideChevronDown") shouldBe true
        screen.contains("LucideChevronUp") shouldBe true
        screen.contains("topLanguageOptions(") shouldBe true
        // Search filters all options, never the top-10 subset.
        screen.contains(
            "VoiceCatalog.singleLanguageMatches(it, searchQuery)",
        ) shouldBe true
    }

    test("build hardening pins stay in place") {
        val settings = repoFile("settings.gradle.kts")
        settings.contains("maven-snapshots") shouldBe false
        val versions = repoFile("gradle/libs.versions.toml")
        versions.contains("SNAPSHOT") shouldBe false
        versions.contains("k3lp = \"0.1.0\"") shouldBe true
        val dockerfile = repoFile("utils/repr_build/Dockerfile")
        dockerfile.contains("sh.rustup.rs") shouldBe false
        dockerfile.contains("RUSTUP_INIT_SHA256") shouldBe true
        dockerfile.contains("sha256sum -c") shouldBe true
        val release = repoFile(".github/workflows/release.yml")
        // Inputs reach the shell through env, never interpolation.
        release.contains("INPUT_TAG:") shouldBe true
        // Script lines of every run: | block (10-space indent,
        // ending at the next step) carry no interpolation.
        var inRun = false
        val scriptLines = mutableListOf<String>()
        for (line in release.lines()) {
            if (line.contains("run: |")) {
                inRun = true
            } else if (inRun) {
                if (line.isNotBlank() &&
                    !line.startsWith("          ")
                ) {
                    inRun = false
                } else {
                    scriptLines.add(line)
                }
            }
        }
        scriptLines.isNotEmpty() shouldBe true
        scriptLines.none { it.contains("\${{") } shouldBe true
        for (workflow in listOf(
            ".github/workflows/ci.yml",
            ".github/workflows/release.yml",
            ".github/workflows/screenshots.yml",
        )) {
            val text = repoFile(workflow)
            // Every action pinned by full commit SHA.
            val uses = text.lines()
                .filter { it.contains("uses:") }
            uses.isNotEmpty() shouldBe true
            uses.all {
                Regex("@[0-9a-f]{40}").containsMatchIn(it)
            } shouldBe true
        }
        // Gate7 workflow (signing secrets beside old-tree build)
        // is removed; no workflow checks out an old tag.
        File("../.github/workflows/gate7-emulator.yml")
            .exists() shouldBe false
        File(".github/workflows/gate7-emulator.yml")
            .exists() shouldBe false
        val obtainium = repoFile("fastlane/obtainium/stable.json")
        obtainium.contains(
            "github.com/SudiptoKumar/function-keyboard",
        ) shouldBe true
        obtainium.contains("functionkeyboard/functionkeyboard") shouldBe
            false
    }
})

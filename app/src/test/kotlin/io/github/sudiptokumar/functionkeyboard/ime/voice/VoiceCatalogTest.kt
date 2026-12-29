/*
 * Copyright (C) 2026 The Function Keyboard Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package io.github.sudiptokumar.functionkeyboard.ime.voice

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

/** v1.5.0 TinyASR voice: catalog, migration, downloader, events. */
class VoiceCatalogTest : FunSpec({
    test("catalog has all 38 TinyASR packs plus 3 helpers") {
        VoiceCatalog.models.size shouldBe 38
        VoiceCatalog.helperFiles.size shouldBe 3
        VoiceCatalog.helperFiles.map { it.name } shouldBe
            listOf("silero_vad.onnx.gz", "tinylid.bin.gz", "tinypar.tpar.gz")
        // 78 language slots, 73 unique languages (en/bn/fa repeat).
        // App copy must say 73, not upstream's 75 variants.
        VoiceCatalog.models.sumOf { it.languageCodes.size } shouldBe 78
        VoiceCatalog.models.flatMap { it.languageCodes }.toSet().size shouldBe 73
    }

    test("pack ids unique, Bangla and English packs first") {
        val ids = VoiceCatalog.models.map { it.id }
        ids.toSet().size shouldBe ids.size
        val ordered = VoiceCatalog.displayOrder(emptySet())
        ordered.take(2).map { it.id } shouldBe listOf("bn", "en-es-it-pt")
    }

    test("every file pinned to the HF revision, sized, checksummed, allowlisted") {
        val all = VoiceCatalog.models.map { it.file } + VoiceCatalog.helperFiles
        for (file in all) {
            VoiceModelDownloader.isAllowedUrl(file.url) shouldBe true
            file.url.contains("/resolve/${VoiceCatalog.HF_REVISION}/models/") shouldBe true
            file.url.startsWith(
                "https://huggingface.co/TelegramMessenger/TinyASR/",
            ) shouldBe true
            (file.sizeBytes in 100_000..50_000_000) shouldBe true
            file.sha256.length shouldBe 64
            file.sha256.all { it in '0'..'9' || it in 'a'..'f' } shouldBe true
            file.name.contains("/") shouldBe false
            file.installedName.endsWith(".gz") shouldBe false
        }
        // Checksums are unique per file.
        all.map { it.sha256 }.toSet().size shouldBe all.size
    }

    test("Bangla pack exact size and checksum") {
        val bn = VoiceCatalog.byId("bn")!!
        bn.totalBytes shouldBe 35_834_382L
        bn.sizeLabel shouldBe "35.8 MB"
        bn.file.sha256 shouldBe
            "acf676cdf33b97072f83224a5af7af105f1a4d86d7e448b6a4afc5d387cba791"
        bn.languageCodes shouldBe listOf("bn")
        bn.isMultiLanguage shouldBe false
    }

    test("display order: installed first, then Bangla/English, then A-Z") {
        val withInstalled = VoiceCatalog.displayOrder(setOf("hi-mr-ur", "ar"))
        withInstalled.take(2).map { it.id } shouldBe listOf("ar", "hi-mr-ur")
        withInstalled[2].id shouldBe "bn"
        withInstalled[3].id shouldBe "en-es-it-pt"
    }

    test("search matches English name, native name and any pack code") {
        VoiceCatalog.displayOrder(emptySet(), "Hindi").map { it.id } shouldBe
            listOf("hi-mr-ur")
        VoiceCatalog.displayOrder(emptySet(), "বাংলা").map { it.id }.contains("bn") shouldBe true
        VoiceCatalog.displayOrder(emptySet(), "pt").map { it.id } shouldBe
            listOf("en-es-it-pt")
        VoiceCatalog.displayOrder(emptySet(), "zzz").isEmpty() shouldBe true
    }

    test("migration maps old selected languages to TinyASR packs") {
        VoiceCatalog.migrateSelectedId("bn") shouldBe "bn"
        VoiceCatalog.migrateSelectedId("en") shouldBe "en-es-it-pt"
        VoiceCatalog.migrateSelectedId("hi") shouldBe "hi-mr-ur"
        VoiceCatalog.migrateSelectedId("ur") shouldBe "hi-mr-ur"
        VoiceCatalog.migrateSelectedId("tr") shouldBe "tr-az"
        VoiceCatalog.migrateSelectedId("zh") shouldBe "zh"
        // Persian prefers the single-language fa pack, not en-fa.
        VoiceCatalog.migrateSelectedId("fa") shouldBe "fa"
        VoiceCatalog.migrateSelectedId("hi-mr-ur") shouldBe "hi-mr-ur"
        // No TinyASR pack covers Filipino/Nepali: prompt, do not guess.
        VoiceCatalog.migrateSelectedId("fil") shouldBe null
        VoiceCatalog.migrateSelectedId("ne") shouldBe null
    }

    test("legacy cleanup removes old model folders, keeps TinyASR") {
        val root = Files.createTempDirectory("voice-migration").toFile()
        try {
            File(root, "bn").mkdirs()
            File(root, "bn/encoder.int8.onnx").writeText("old")
            File(root, "dolphin-base").mkdirs()
            File(root, "stray.txt").writeText("old")
            File(root, "tinyasr/bn").mkdirs()
            File(root, "tinyasr/bn/bn.tzf").writeText("new")
            File(root, "tinyasr-helpers").mkdirs()
            VoiceModelStore.cleanupLegacyModels(root) shouldBe 3
            // One-time only: a later unknown folder is never wiped.
            File(root, "future-pack").mkdirs()
            VoiceModelStore.cleanupLegacyModels(root) shouldBe 0
            File(root, "future-pack").exists() shouldBe true
            File(root, "bn").exists() shouldBe false
            File(root, "dolphin-base").exists() shouldBe false
            File(root, "tinyasr/bn/bn.tzf").exists() shouldBe true
            File(root, "tinyasr-helpers").exists() shouldBe true
        } finally {
            root.deleteRecursively()
        }
    }

    test("allowlist is Hugging Face HTTPS only") {
        VoiceModelDownloader.isAllowedUrl("https://huggingface.co/a/b") shouldBe true
        VoiceModelDownloader.isAllowedUrl("https://us.aws.cdn.hf.co/a") shouldBe true
        VoiceModelDownloader.isAllowedUrl("http://huggingface.co/a/b") shouldBe false
        VoiceModelDownloader.isAllowedUrl("https://github.com/a/b") shouldBe false
        VoiceModelDownloader.isAllowedUrl("https://evil.example.com/a") shouldBe false
        VoiceModelDownloader.isAllowedUrl("https://huggingface.co.evil.com/a") shouldBe false
        VoiceModelDownloader.isAllowedUrl("not a url") shouldBe false
        VoiceModelDownloader.isAllowedUrl("https://huggingface.co:8443/a") shouldBe false
        VoiceModelDownloader.isAllowedUrl("https://huggingface.co:443/a") shouldBe true
    }

    test("sha256 of known content") {
        val tmp = File.createTempFile("voice-test", ".bin")
        try {
            tmp.writeText("abc")
            VoiceModelDownloader.sha256Hex(tmp) shouldBe
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        } finally {
            tmp.delete()
        }
    }

    test("safe decompression round-trips and caps output size") {
        val dir = Files.createTempDirectory("voice-gz").toFile()
        try {
            val gz = File(dir, "model.tzf.gz")
            GZIPOutputStream(gz.outputStream()).use { it.write("hello model".toByteArray()) }
            val dest = File(dir, "model.tzf")
            VoiceModelDownloader.decompressModel(gz, dest)
            dest.readText() shouldBe "hello model"
            shouldThrow<IllegalStateException> {
                VoiceModelDownloader.decompressModel(gz, File(dir, "big.tzf"), maxBytes = 4)
            }
            File(dir, "big.tzf").exists() shouldBe false
        } finally {
            dir.deleteRecursively()
        }
    }

    test("TinyASR events: commit, partial, replace, end of turn") {
        val json = """[{"type":"commit","words":[{"text":"Hello,","start":0.1,"end":0.4}]},""" +
            """{"type":"partial","open":[{"text":"wor"}],"tail":[{"text":"ld..."}]}]"""
        val parsed = TinyAsrEvents.apply(json, emptyList())
        parsed.committed shouldBe listOf(TinyAsrEvents.Word("Hello,"))
        parsed.partial shouldBe listOf(
            TinyAsrEvents.Word("wor"),
            TinyAsrEvents.Word("ld..."),
        )
        parsed.endOfTurn shouldBe false

        val eou = TinyAsrEvents.apply(
            """[{"type":"eou","at":3.1,"p":0.93}]""", parsed.committed,
        )
        eou.endOfTurn shouldBe true

        val replaced = TinyAsrEvents.apply(
            """[{"type":"replace","words":[{"text":"Hello,"},{"text":"world."}]}]""",
            listOf(TinyAsrEvents.Word("old")),
        )
        replaced.committed shouldBe listOf(
            TinyAsrEvents.Word("Hello,"),
            TinyAsrEvents.Word("world."),
        )
    }

    test("first sentence auto-ends: eou before commit in same array") {
        val parsed = TinyAsrEvents.apply(
            """[{"type":"eou","at":2.0,"p":0.93},""" +
                """{"type":"commit","words":[{"text":"Hello."}]}]""",
            emptyList(),
        )
        parsed.committed shouldBe listOf(TinyAsrEvents.Word("Hello."))
        parsed.endOfTurn shouldBe true
        // Low-probability eou never ends the turn.
        TinyAsrEvents.apply(
            """[{"type":"eou","at":2.0,"p":0.2},""" +
                """{"type":"commit","words":[{"text":"Hello."}]}]""",
            emptyList(),
        ).endOfTurn shouldBe false
    }

    test("join=true words get no space (Chinese, Khmer, paragraphs)") {
        val zh = TinyAsrEvents.apply(
            """[{"type":"commit","words":[{"text":"你"},""" +
                """{"text":"好","join":true},{"text":"吗","join":true}]}]""",
            emptyList(),
        )
        TinyAsrEvents.joinWords(zh.committed) shouldBe "你好吗"
        val km = listOf(
            TinyAsrEvents.Word("ខ្ញុំ"),
            TinyAsrEvents.Word("ស្រលាញ់", join = true),
        )
        TinyAsrEvents.joinWords(km) shouldBe "ខ្ញុំស្រលាញ់"
        TinyAsrEvents.joinWords(
            listOf(
                TinyAsrEvents.Word("One."),
                TinyAsrEvents.Word("\n\n", join = true),
                TinyAsrEvents.Word("Two.", join = true),
            ),
        ) shouldBe "One.\n\nTwo."
    }

    test("dictated JSON-looking text cannot invent events") {
        val json = """[{"type":"commit","words":[{"text":"say \"type\":\"eou\" now"}]}]"""
        val parsed = TinyAsrEvents.apply(json, emptyList())
        parsed.committed.size shouldBe 1
        parsed.endOfTurn shouldBe false
    }

    test("word joining keeps punctuation and Bangla intact") {
        fun w(text: String) = TinyAsrEvents.Word(text)
        TinyAsrEvents.joinWords(listOf(w("Hello,"), w("world."))) shouldBe "Hello, world."
        TinyAsrEvents.joinWords(listOf(w("আমি"), w("ভালো"), w("আছি।"))) shouldBe "আমি ভালো আছি।"
        // A legitimate dictated ellipsis is kept.
        TinyAsrEvents.joinWords(listOf(w("wait..."))) shouldBe "wait..."
        OfflineVoiceManager.normalize("  Hello, world.  ") shouldBe "Hello, world."
        OfflineVoiceManager.normalize("") shouldBe ""
    }

    test("LID probability gates trust; no silent first-language fallback") {
        val candidates = listOf("en", "es", "it", "pt")
        LidResult.parse("es:0.9300") shouldBe LidResult("es", 0.93f)
        LidResult.parse("") shouldBe null
        LidResult.parse("garbage") shouldBe null
        LidResult.trusted(LidResult("es", 0.93f), candidates) shouldBe "es"
        LidResult.trusted(LidResult("es", 0.30f), candidates) shouldBe null
        LidResult.trusted(LidResult("fr", 0.99f), candidates) shouldBe null
        LidResult.trusted(null, candidates) shouldBe null
    }

    test("catalog code resolves to model script variant explicitly") {
        val langs = listOf("ku-Kurmanji", "ku-Sorani")
        VoiceLanguageResolver.resolve("ku", langs) shouldBe "ku-Kurmanji"
        VoiceLanguageResolver.resolve("ku-Sorani", langs) shouldBe "ku-Sorani"
        VoiceLanguageResolver.resolve("fr", langs) shouldBe null
        VoiceLanguageResolver.resolve("bn", listOf("bn")) shouldBe "bn"
    }

    test("script variant choice is by name, never by model order") {
        // Each list is in the opposite order to the explicit mapping,
        // so a first-variant-wins resolver would fail every line.
        // ku pack lists Sorani first (vendored tinylid notes); the
        // chosen variant is still Kurmanji.
        VoiceLanguageResolver.resolve(
            "ku", listOf("ku-Sorani", "ku-Kurmanji"),
        ) shouldBe "ku-Kurmanji"
        VoiceLanguageResolver.resolve(
            "uz", listOf("uz-Cyrl", "uz-Latn"),
        ) shouldBe "uz-Latn"
        VoiceLanguageResolver.resolve(
            "zh", listOf("zh-Hant", "zh-Hans"),
        ) shouldBe "zh-Hans"
        // sr: exact "sr" (Cyrillic) beats the Latin variant, and
        // with only variants present Cyrillic is preferred.
        VoiceLanguageResolver.resolve(
            "sr", listOf("bg", "sr_latn", "sr"),
        ) shouldBe "sr"
        VoiceLanguageResolver.resolve(
            "sr", listOf("sr_latn", "sr-Cyrl"),
        ) shouldBe "sr-Cyrl"
        VoiceLanguageResolver.resolve(
            "no", listOf("nl", "no-Nynorsk", "no-Bokmål"),
        ) shouldBe "no-Bokmål"
        // "_" and case are spelling only, as upstream one_lang treats
        // them; the model's own spelling is returned unchanged.
        VoiceLanguageResolver.resolve(
            "zh", listOf("zh_HANT", "zh_hans"),
        ) shouldBe "zh_hans"
        VoiceLanguageResolver.resolve(
            "sr-Latn", listOf("bg", "sr", "sr_latn"),
        ) shouldBe "sr_latn"
        // No preferred variant present: first variant of the code.
        VoiceLanguageResolver.resolve(
            "ar", listOf("ar-EG", "ar-SA"),
        ) shouldBe "ar-EG"
        // A different language sharing a prefix is not a variant.
        VoiceLanguageResolver.resolve("ku", listOf("kum")) shouldBe null
    }

    test("one catalog mismatch skips that language, pack still works") {
        // Multi-language pack where the model names one code
        // differently: the other languages resolve, the mismatch is
        // reported as skipped instead of killing the whole pack.
        val resolution = VoiceLanguageResolver.resolveAll(
            listOf("bg", "sr", "hr", "xx"),
            listOf("bg", "sr_latn", "sr", "hr"),
        )
        resolution.codes shouldBe listOf("bg", "sr", "hr")
        resolution.skipped shouldBe listOf("xx")
        // Variant resolution still applies inside resolveAll.
        VoiceLanguageResolver.resolveAll(
            listOf("ku"), listOf("ku-Sorani", "ku-Kurmanji"),
        ).codes shouldBe listOf("ku-Kurmanji")
        // Nothing resolving is reported as empty + all skipped; the
        // caller turns only that case into a user-facing error.
        val none = VoiceLanguageResolver.resolveAll(
            listOf("bn"), listOf("en"),
        )
        none.codes shouldBe emptyList()
        none.skipped shouldBe listOf("bn")
    }

    test("stop/cancel exempt mic read errors; real errors still fail") {
        fun classify(
            read: Int,
            stop: Boolean = false,
            cancel: Boolean = false,
            zeros: Int = 0,
        ) = VoiceMicRead.classify(read, stop, cancel, zeros, maxZeroReads = 50)

        // Normal audio, including audio that arrived as stop was tapped.
        classify(1600).kind shouldBe VoiceMicRead.Kind.SAMPLES
        classify(1600, stop = true).samples shouldBe 1600
        // Stop stops the recorder from another thread; a negative
        // read after that is the stop working, not a mic failure,
        // so final text delivery is not lost to an error.
        val stopped = classify(-3, stop = true)
        stopped.kind shouldBe VoiceMicRead.Kind.STOPPED
        stopped.samples shouldBe 0
        stopped.errorMessage shouldBe null
        // Cancel is distinct from stop: never swallowed as success,
        // caller still throws CancellationException and delivers nil.
        classify(-3, stop = true, cancel = true).kind shouldBe
            VoiceMicRead.Kind.CANCELLED
        classify(1600, cancel = true).kind shouldBe
            VoiceMicRead.Kind.CANCELLED
        // No stop/cancel: negative reads are real errors.
        val failed = classify(-3)
        failed.kind shouldBe VoiceMicRead.Kind.ERROR
        failed.errorMessage shouldBe "Microphone read failed (code -3)"
        // Zero reads are bounded, but not when stopping.
        classify(0, zeros = 49).kind shouldBe VoiceMicRead.Kind.SAMPLES
        classify(0, zeros = 50).kind shouldBe VoiceMicRead.Kind.ERROR
        classify(0, stop = true, zeros = 500).kind shouldBe
            VoiceMicRead.Kind.STOPPED
    }

    test("editor token refuses password and switched fields") {
        val start = VoiceEditorToken(
            "com.example", 7, 1, isPassword = false, sessionId = 1,
        )
        start.canCommitInto(start.copy()) shouldBe true
        start.canCommitInto(start.copy(fieldId = 8)) shouldBe false
        start.canCommitInto(start.copy(packageName = "com.other")) shouldBe false
        start.canCommitInto(start.copy(isPassword = true)) shouldBe false
        start.copy(isPassword = true).canCommitInto(start) shouldBe false
    }

    test("content-range resume validation") {
        VoiceModelDownloader.isValidContentRange(
            "bytes 100-999/1000", existing = 100, sizeBytes = 1000,
        ) shouldBe true
        VoiceModelDownloader.isValidContentRange(
            "bytes 0-999/1000", existing = 100, sizeBytes = 1000,
        ) shouldBe false
        VoiceModelDownloader.isValidContentRange(
            "bytes 100-999/2000", existing = 100, sizeBytes = 1000,
        ) shouldBe false
        VoiceModelDownloader.isValidContentRange(
            null, existing = 100, sizeBytes = 1000,
        ) shouldBe false
    }

    test("JSON string unescape") {
        MiniJson.unescape("a\\nb") shouldBe "a\nb"
        MiniJson.unescape("\\u09ac\\u09be") shouldBe "বা"
        MiniJson.unescape("say \\\"hi\\\"") shouldBe "say \"hi\""
    }

    test("featured bundle is English + Bangla + Hindi packs together") {
        VoiceCatalog.FEATURED_BUNDLE_ID shouldBe "en-bn-hi"
        VoiceCatalog.featuredBundleLanguages shouldBe listOf("en", "bn", "hi")
        VoiceCatalog.featuredBundleModels().map { it.id } shouldBe
            listOf("en-es-it-pt", "bn", "hi-mr-ur")
        VoiceCatalog.featuredBundlePackFor("en")?.id shouldBe "en-es-it-pt"
        VoiceCatalog.featuredBundlePackFor("bn")?.id shouldBe "bn"
        VoiceCatalog.featuredBundlePackFor("hi")?.id shouldBe "hi-mr-ur"
        VoiceCatalog.featuredBundlePackFor("ar") shouldBe null
        // Every bundle language is really covered by its pack.
        for (code in VoiceCatalog.featuredBundleLanguages) {
            (code in VoiceCatalog.featuredBundlePackFor(code)!!
                .languageCodes) shouldBe true
        }
    }

    test("featured bundle total size, helpers counted once") {
        val packs = VoiceCatalog.featuredBundleModels()
            .sumOf { it.totalBytes }
        packs shouldBe 32_201_841L + 35_834_382L + 31_845_582L
        VoiceCatalog.featuredBundleTotalBytes(helpersInstalled = true) shouldBe
            packs
        val helpers = VoiceCatalog.helperFiles.sumOf { it.sizeBytes }
        VoiceCatalog.featuredBundleTotalBytes(helpersInstalled = false) shouldBe
            packs + helpers
        VoiceCatalog.featuredBundleSizeLabel(helpersInstalled = true) shouldBe
            "99.9 MB"
    }

    test("featured bundle missing, installed and delete together") {
        val all = setOf("en-es-it-pt", "bn", "hi-mr-ur")
        VoiceCatalog.featuredBundleInstalled(all) shouldBe true
        VoiceCatalog.featuredBundleInstalled(setOf("bn")) shouldBe false
        VoiceCatalog.featuredBundleMissing(setOf("bn")).map { it.id } shouldBe
            listOf("en-es-it-pt", "hi-mr-ur")
        VoiceCatalog.featuredBundleMissing(all).isEmpty() shouldBe true
        // Delete removes exactly the installed bundle packs, together.
        VoiceCatalog.featuredBundleDeleteModels(all).map { it.id } shouldBe
            listOf("en-es-it-pt", "bn", "hi-mr-ur")
        VoiceCatalog.featuredBundleDeleteModels(setOf("bn", "ar"))
            .map { it.id } shouldBe listOf("bn")
        VoiceCatalog.featuredBundleDeleteModels(emptySet()).isEmpty() shouldBe
            true
    }

    test("featured bundle overall progress is size weighted") {
        VoiceCatalog.featuredBundleProgress(emptySet(), emptyMap()) shouldBe 0f
        val all = setOf("en-es-it-pt", "bn", "hi-mr-ur")
        VoiceCatalog.featuredBundleProgress(all, emptyMap()) shouldBe 1f
        // Bangla installed, English half downloaded, Hindi waiting.
        val progress = VoiceCatalog.featuredBundleProgress(
            setOf("bn"), mapOf("en-es-it-pt" to 0.5f),
        )
        val expected = (35_834_382.0 + 32_201_841.0 * 0.5) /
            (32_201_841.0 + 35_834_382.0 + 31_845_582.0)
        (kotlin.math.abs(progress - expected) < 0.001) shouldBe true
        // Out-of-range fractions are clamped.
        val expectedBnOnly = 35_834_382.0 /
            (32_201_841.0 + 35_834_382.0 + 31_845_582.0)
        val clamped = VoiceCatalog.featuredBundleProgress(
            emptySet(), mapOf("bn" to 2f),
        )
        (kotlin.math.abs(clamped - expectedBnOnly) < 0.001) shouldBe true
    }

    test("featured bundle answers search for its three languages") {
        VoiceCatalog.featuredBundleMatches("") shouldBe true
        VoiceCatalog.featuredBundleMatches("English") shouldBe true
        VoiceCatalog.featuredBundleMatches("bangla") shouldBe true
        VoiceCatalog.featuredBundleMatches("Hindi") shouldBe true
        VoiceCatalog.featuredBundleMatches("বাংলা") shouldBe true
        VoiceCatalog.featuredBundleMatches("bn") shouldBe true
        VoiceCatalog.featuredBundleMatches("Arabic") shouldBe false
        VoiceCatalog.featuredBundleMatches("zzz") shouldBe false
    }

    test("gate4: extra bundle languages are never hidden") {
        VoiceCatalog.featuredBundleExtraLanguages shouldBe
            listOf("es", "it", "pt", "mr", "ur")
        VoiceCatalog.featuredBundleAllLanguages shouldBe
            listOf("en", "es", "it", "pt", "bn", "hi", "mr", "ur")
        // Every bundle language maps to a pack that really speaks it.
        for (code in VoiceCatalog.featuredBundleAllLanguages) {
            (code in VoiceCatalog.featuredBundlePackFor(code)!!
                .languageCodes) shouldBe true
        }
        VoiceCatalog.featuredBundlePackFor("es")?.id shouldBe "en-es-it-pt"
        VoiceCatalog.featuredBundlePackFor("ur")?.id shouldBe "hi-mr-ur"
        // Featured section answers extra-language searches.
        for (query in listOf(
            "Spanish", "Italian", "Portuguese", "Marathi", "Urdu",
            "es", "it", "pt", "mr", "ur", "اردو", "मराठी",
        )) {
            VoiceCatalog.featuredBundleMatches(query) shouldBe true
        }
        // Plain list stays clean: no bundle pack rows.
        val plain = VoiceCatalog.visibleModels(emptySet()).map { it.id }
        plain.contains("en-es-it-pt") shouldBe false
        plain.contains("bn") shouldBe false
        plain.contains("hi-mr-ur") shouldBe false
        // Extra-language search shows that pack row, selectable alone.
        VoiceCatalog.visibleModels(emptySet(), "Spanish")
            .map { it.id } shouldBe listOf("en-es-it-pt")
        VoiceCatalog.visibleModels(emptySet(), "Urdu")
            .map { it.id } shouldBe listOf("hi-mr-ur")
        // Code search also matches names containing "ur"
        // (Burmese, Turkish...), but the Urdu pack must be there.
        VoiceCatalog.visibleModels(emptySet(), "ur")
            .map { it.id }.contains("hi-mr-ur") shouldBe true
        // Main-language search is answered by the featured section.
        VoiceCatalog.visibleModels(emptySet(), "Hindi")
            .map { it.id } shouldBe emptyList()
        VoiceCatalog.FEATURED_BUNDLE_ALSO_TEXT
            .contains("Urdu") shouldBe true
    }

    test("v152: every language individual, shared pack dedupe") {
        val options = VoiceCatalog.singleLanguageOptions
        // All 73 languages, each its own row, en/bn/hi first.
        options.size shouldBe 73
        options.map { it.code }.distinct().size shouldBe 73
        options.take(3).map { it.code } shouldBe listOf("en", "bn", "hi")
        // Same pack files as bundle: installed via bundle means
        // Installed as single, no duplicate download.
        for (option in options.take(3)) {
            val model = VoiceCatalog.singleLanguageModel(option)
            model?.id shouldBe option.packId
            (option.code in (model?.languageCodes ?: emptyList())) shouldBe true
        }
        VoiceCatalog.singleLanguageModel(options[0])?.sizeLabel shouldBe "32.2 MB"
        VoiceCatalog.singleLanguageModel(options[1])?.sizeLabel shouldBe "35.8 MB"
        VoiceCatalog.singleLanguageModel(options[2])?.sizeLabel shouldBe "31.8 MB"
        options[0].alsoText?.contains("Spanish") shouldBe true
        options[1].alsoText shouldBe null
        options[2].alsoText?.contains("Urdu") shouldBe true
        // Shared pack: Spanish/Italian/Portuguese share English
        // pack; Urdu shares Hindi pack; Persian prefers own pack.
        val byCode = options.associateBy { it.code }
        byCode["es"]?.packId shouldBe "en-es-it-pt"
        byCode["ur"]?.packId shouldBe "hi-mr-ur"
        byCode["fa"]?.packId shouldBe "fa"
        byCode["bn"]?.packId shouldBe "bn"
        // Every option maps to a real pack covering its code,
        // with native + English names present.
        for (option in options) {
            val model = VoiceCatalog.singleLanguageModel(option)
            (option.code in (model?.languageCodes ?: emptyList())) shouldBe true
            option.englishName.isNotBlank() shouldBe true
            option.nativeName.isNotBlank() shouldBe true
        }
        // Selection round-trip.
        VoiceCatalog.individualOptionForSelection(
            VoiceCatalog.selectionIdFor("ur"),
        )?.code shouldBe "ur"
        VoiceCatalog.modelForSelection("lang:ur")?.id shouldBe "hi-mr-ur"
        VoiceCatalog.migrateSelectedId("lang:bn") shouldBe "lang:bn"
        // Search: own language only.
        VoiceCatalog.singleLanguageMatches(byCode["bn"]!!, "bangla") shouldBe true
        VoiceCatalog.singleLanguageMatches(byCode["bn"]!!, "বাংলা") shouldBe true
        VoiceCatalog.singleLanguageMatches(byCode["bn"]!!, "hindi") shouldBe false
        VoiceCatalog.singleLanguageMatches(byCode["en"]!!, "") shouldBe true
        VoiceCatalog.singleLanguageMatches(byCode["hi"]!!, "arabic") shouldBe false
    }

    test("gate4: joinWords attaches vowel sign and danda words") {
        fun w(text: String) = TinyAsrEvents.Word(text)
        TinyAsrEvents.joinWords(listOf(w("কাজ"), w("ে"))) shouldBe "কাজে"
        TinyAsrEvents.joinWords(
            listOf(w("কাজ"), w("হচ্ছে"), w("।")),
        ) shouldBe "কাজ হচ্ছে।"
        TinyAsrEvents.joinWords(listOf(w("काम"), w("े"))) shouldBe "कामे"
    }
})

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

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/** One downloadable model file, pinned by size and SHA-256. */
data class VoiceModelFile(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
) {
    /** Name after safe decompression (models are data, never code). */
    val installedName: String get() = name.removeSuffix(".gz")
    val markerName: String get() = "$name.sha256"
}

/**
 * One downloadable TinyASR voice pack (TelegramMessenger/TinyASR on
 * Hugging Face, GPL-3.0-or-later). A pack covers one or more languages;
 * multi-language packs pick the spoken language on-device with tinylid.
 * Models are never bundled in the APK; the user downloads only the packs
 * they choose, and every file is verified against its pinned SHA-256.
 */
data class VoiceLanguageModel(
    val id: String,
    val languageCodes: List<String>,
    val englishName: String,
    val nativeName: String,
    val qualityLabel: String,
    val packId: String,
    val file: VoiceModelFile,
) {
    val languageCode: String get() = languageCodes.first()
    val files: List<VoiceModelFile> get() = listOf(file)
    val totalBytes: Long get() = file.sizeBytes
    val sizeLabel: String
        get() = String.format(Locale.US, "%.1f MB", totalBytes / 1_000_000.0)
    val modeLabel: String get() = "Streaming"
    val isMultiLanguage: Boolean get() = languageCodes.size > 1
}

/**
 * Per-session verified-hash cache (gate fix, unit-tested).
 * Keyed by canonical path + length + mtime + recorded marker
 * hash, so any rewrite of the model or its marker misses the
 * cache and re-hashes. One instance per dictation session;
 * never persisted across sessions.
 */
class VoiceVerifiedCache {
    private val verified = mutableSetOf<String>()

    @Synchronized
    fun keyFor(installed: File, recordedHash: String): String =
        installed.canonicalPath + "|" + installed.length() + "|" +
            installed.lastModified() + "|" +
            recordedHash.lowercase()

    @Synchronized
    fun isVerified(key: String): Boolean = key in verified

    @Synchronized
    fun markVerified(key: String) {
        verified.add(key)
    }
}

/** Where downloaded voice models live (app-private storage). */
object VoiceModelStore {
    fun rootDir(context: Context): File = File(context.filesDir, "voice-models")

    fun modelDir(context: Context, model: VoiceLanguageModel): File =
        File(File(rootDir(context), "tinyasr"), model.packId)

    fun helpersDir(context: Context): File = File(rootDir(context), "tinyasr-helpers")

    fun isFileInstalled(dir: File, file: VoiceModelFile): Boolean {
        val installed = File(dir, file.installedName)
        val marker = File(dir, file.markerName)
        if (!installed.isFile || installed.length() <= 0 || !marker.isFile) return false
        val lines = runCatching { marker.readLines() }.getOrNull() ?: return false
        if (!lines.firstOrNull()?.trim().equals(file.sha256, ignoreCase = true)) return false
        // Marker v2 (v1.5.4): line 2 is the decompressed length and
        // line 3 the decompressed SHA-256. Legacy v1 markers (line 1
        // only, the pinned .gz hash verified at download time) are
        // upgraded in place by [migrateLegacyMarker], which hashes
        // the decompressed file already on disk: same assurance as
        // a fresh v2 marker (both are self-recorded hashes in
        // app-private storage), no re-download. This check stays
        // cheap (no hashing) for the UI; [verifyInstalledFile]
        // re-hashes before native load.
        val recordedLength = lines.getOrNull(1)?.trim()?.toLongOrNull()
        val recordedHash = lines.getOrNull(2)?.trim()?.lowercase()
        return recordedLength == installed.length() &&
            recordedHash != null && recordedHash.length == 64 &&
            recordedHash.all { it in '0'..'9' || it in 'a'..'f' }
    }

    /** Marker v2 content written at install time. */
    fun markerContent(file: VoiceModelFile, installed: File): String =
        "${file.sha256}\n${installed.length()}\n" +
            "${sha256Hex(installed)}\n"

    /**
     * Legacy v1 marker: installed file present and marker line 1 is
     * the pinned .gz hash, but no v2 length/hash lines yet.
     */
    fun isLegacyFile(dir: File, file: VoiceModelFile): Boolean {
        val installed = File(dir, file.installedName)
        val marker = File(dir, file.markerName)
        if (!installed.isFile || installed.length() <= 0 ||
            !marker.isFile
        ) {
            return false
        }
        if (isFileInstalled(dir, file)) return false
        val lines = runCatching { marker.readLines() }.getOrNull()
            ?: return false
        return lines.firstOrNull()?.trim()
            .equals(file.sha256, ignoreCase = true)
    }

    /**
     * Upgrades a legacy v1 marker to v2 in place (gate fix): hash
     * the decompressed file already on disk and rewrite the marker
     * atomically. No download, no file replacement. Returns true
     * when the file is v2-installed afterwards (already v2 counts);
     * false means migration failed and the caller must surface the
     * delete/download-again path instead of stranding the storage.
     * Runs on IO/voice threads, never main (hashing is file IO).
     */
    @Synchronized
    fun migrateLegacyMarker(dir: File, file: VoiceModelFile): Boolean {
        if (isFileInstalled(dir, file)) return true
        if (!isLegacyFile(dir, file)) return false
        val installed = File(dir, file.installedName)
        val marker = File(dir, file.markerName)
        return runCatching {
            val content = markerContent(file, installed)
            val tmp = File(dir, file.markerName + ".tmp")
            tmp.writeText(content)
            if (!tmp.renameTo(marker)) {
                tmp.copyTo(marker, overwrite = true)
                tmp.delete()
            }
            isFileInstalled(dir, file)
        }.getOrDefault(false)
    }

    /** Outcome of a legacy-marker sweep, for the in-app note. */
    data class LegacyMigrationResult(
        val migratedPackIds: List<String>,
        val failedPackIds: List<String>,
        val helpersMigrated: Boolean,
        val helpersFailed: Boolean,
    )

    /**
     * Migrates every legacy pack + helper marker in place. Cheap
     * when nothing is legacy (marker reads only); hashing runs
     * once per legacy file. Call off the main thread.
     */
    fun migrateAllLegacyMarkers(
        context: Context,
    ): LegacyMigrationResult {
        val migrated = mutableListOf<String>()
        val failed = mutableListOf<String>()
        for (model in VoiceCatalog.models) {
            val dir = modelDir(context, model)
            if (isLegacyFile(dir, model.file)) {
                if (migrateLegacyMarker(dir, model.file)) {
                    migrated.add(model.packId)
                } else {
                    failed.add(model.packId)
                }
            }
        }
        val helpersDir = helpersDir(context)
        var helpersMigrated = false
        var helpersFailed = false
        for (file in VoiceCatalog.helperFiles) {
            if (isLegacyFile(helpersDir, file)) {
                if (migrateLegacyMarker(helpersDir, file)) {
                    helpersMigrated = true
                } else {
                    helpersFailed = true
                }
            }
        }
        return LegacyMigrationResult(
            migrated, failed, helpersMigrated, helpersFailed,
        )
    }

    /**
     * True when model bytes sit on disk but the pack is not
     * v2-installed (legacy migration failed, corrupt marker, or a
     * partial install): the row must offer Delete so the storage
     * can be reclaimed without uninstalling the app.
     */
    fun hasOrphanFiles(dir: File, file: VoiceModelFile): Boolean {
        if (isFileInstalled(dir, file)) return false
        val installed = File(dir, file.installedName)
        val gz = File(dir, file.name)
        return (installed.isFile && installed.length() > 0) ||
            (gz.isFile && gz.length() > 0)
    }

    fun hasOrphanPackFiles(
        context: Context,
        model: VoiceLanguageModel,
    ): Boolean = hasOrphanFiles(modelDir(context, model), model.file)

    fun hasOrphanHelperFiles(context: Context): Boolean =
        VoiceCatalog.helperFiles.any {
            hasOrphanFiles(helpersDir(context), it)
        }

    /** Deletes the shared helper models (storage reclaim path). */
    fun deleteHelpers(context: Context) {
        helpersDir(context).deleteRecursively()
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Re-hash an installed model before native parsing (v1.5.4):
     * size and decompressed SHA-256 must match the marker recorded
     * from the verified download. Runs on the voice thread, never
     * main. False means refuse to load; the user downloads again.
     */
    fun verifyInstalledFile(
        dir: File,
        file: VoiceModelFile,
        cache: VoiceVerifiedCache? = null,
    ): Boolean {
        if (!isFileInstalled(dir, file)) return false
        val installed = File(dir, file.installedName)
        val lines = runCatching {
            File(dir, file.markerName).readLines()
        }.getOrNull() ?: return false
        val recordedHash = lines.getOrNull(2)?.trim() ?: return false
        // Session cache (gate fix): a file already re-hashed this
        // dictation session, unchanged in path/length/mtime/marker,
        // is not hashed again on every pack switch.
        val key = cache?.keyFor(installed, recordedHash)
        if (key != null && cache.isVerified(key)) return true
        val ok = runCatching { sha256Hex(installed) }.getOrNull()
            ?.equals(recordedHash, ignoreCase = true) == true
        if (ok && key != null) cache.markVerified(key)
        return ok
    }

    fun verifyPackOrThrow(
        context: Context,
        model: VoiceLanguageModel,
        cache: VoiceVerifiedCache? = null,
    ) {
        val dir = modelDir(context, model)
        // Legacy pack reached dictation before Settings ran the
        // sweep: migrate in place here, never re-download.
        migrateLegacyMarker(dir, model.file)
        check(verifyInstalledFile(dir, model.file, cache)) {
            "voice model failed verification (${model.englishName}). " +
                "Delete it in Settings > Voice input and download again"
        }
    }

    fun verifyHelpersOrThrow(
        context: Context,
        cache: VoiceVerifiedCache? = null,
    ) {
        val dir = helpersDir(context)
        // Only helpers the native code actually loads are verified
        // (gate fix): silero VAD + tinylid. tinypar is downloaded
        // with the helpers but never loaded (paragraph pass off
        // since v1.5.3), so a stale tinypar must not block voice.
        for (file in VoiceCatalog.usedHelperFiles) {
            migrateLegacyMarker(dir, file)
            check(verifyInstalledFile(dir, file, cache)) {
                "voice helper failed verification (${file.name}). " +
                    "Delete the voice language in Settings > " +
                    "Voice input and download again"
            }
        }
    }

    fun isPackInstalled(context: Context, model: VoiceLanguageModel): Boolean =
        isFileInstalled(modelDir(context, model), model.file)

    fun helpersInstalled(context: Context): Boolean =
        VoiceCatalog.helperFiles.all { isFileInstalled(helpersDir(context), it) }

    /** A pack is usable only with the shared helper models present. */
    fun isInstalled(context: Context, model: VoiceLanguageModel): Boolean =
        isPackInstalled(context, model) && helpersInstalled(context)

    fun delete(context: Context, model: VoiceLanguageModel) {
        modelDir(context, model).deleteRecursively()
    }

    fun storageUsedBytes(context: Context): Long {
        val root = rootDir(context)
        if (!root.exists()) return 0L
        return root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /**
     * v1.4.2 migration: remove every pre-TinyASR model folder/file under
     * the voice-models root (old sherpa-onnx packs), keeping only the
     * TinyASR folders. Settings and clipboard live elsewhere and are
     * untouched. Returns how many top-level entries were removed.
     */
    @Synchronized
    fun cleanupLegacyModels(root: File): Int {
        if (!root.isDirectory) return 0
        // One-time migration only: after it has run, unknown folders
        // under the voice root are left alone forever.
        val marker = File(root, MIGRATION_MARKER)
        if (marker.isFile) return 0
        var removed = 0
        root.listFiles()?.forEach { entry ->
            if (entry.name != "tinyasr" && entry.name != "tinyasr-helpers" &&
                entry.name != MIGRATION_MARKER
            ) {
                if (entry.deleteRecursively()) removed++
            }
        }
        runCatching { marker.writeText("tinyasr") }
        return removed
    }

    private const val MIGRATION_MARKER = ".tinyasr-migration-done"

    fun cleanupLegacyModels(context: Context): Int = cleanupLegacyModels(rootDir(context))
}

/**
 * All 38 TinyASR packs plus the 3 shared helper models (Silero VAD,
 * tinylid language ID, tinypar paragraph model), pinned to
 * TelegramMessenger/TinyASR revision
 * 7a22af6ecb5b28aab96afb92be6b528b079a4d7d. Sizes and SHA-256 values
 * are the Hugging Face LFS object ids at that revision, fetched live
 * from the HF tree API on 2026-12-28. Helpers (about 6.5 MB total)
 * download once, with the first pack.
 */
object VoiceCatalog {
    const val HF_REVISION = "7a22af6ecb5b28aab96afb92be6b528b079a4d7d"

    val helperFiles: List<VoiceModelFile> = listOf(
        VoiceModelFile(
            name = "silero_vad.onnx.gz",
            url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/silero_vad.onnx.gz",
            sizeBytes = 1_936_861,
            sha256 = "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
        ),
        VoiceModelFile(
            name = "tinylid.bin.gz",
            url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/tinylid.bin.gz",
            sizeBytes = 3_877_996,
            sha256 = "40237963d6012b31ac8a62a3efe887f0a1a1a07ed6dd99bf0b3e48b739029876",
        ),
        VoiceModelFile(
            name = "tinypar.tpar.gz",
            url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/tinypar.tpar.gz",
            sizeBytes = 714_826,
            sha256 = "cc84c450dd4e4fd84932e09f1e4154cced22ce2026a2e949d26ceeca072a4d50",
        ),
    )

    /** Helpers native code loads: VAD + language ID (not tinypar). */
    val usedHelperFiles: List<VoiceModelFile> =
        helperFiles.filter { !it.name.startsWith("tinypar") }

    val models: List<VoiceLanguageModel> = listOf(
        VoiceLanguageModel(
            id = "am",
            languageCodes = listOf("am"),
            englishName = "Amharic",
            nativeName = "አማርኛ",
            qualityLabel = "Streaming with punctuation",
            packId = "am",
            file = VoiceModelFile(
                name = "am.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/am.tzf.gz",
                sizeBytes = 36_730_123,
                sha256 = "51a75b6df8bdc1b1d220015c5a9849499dfe63b8e1c59b7e9d4fa5777f6bb827",
            ),
        ),
        VoiceLanguageModel(
            id = "ar",
            languageCodes = listOf("ar"),
            englishName = "Arabic",
            nativeName = "العربية",
            qualityLabel = "Streaming with punctuation. Author WER about 5.0",
            packId = "ar",
            file = VoiceModelFile(
                name = "ar.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/ar.tzf.gz",
                sizeBytes = 31_288_180,
                sha256 = "ab77dcb6a17fd2b4b0d0ecf1534f6b1147ab28dbabcd6e5a4c4340bdd5eeb4e3",
            ),
        ),
        VoiceLanguageModel(
            id = "be",
            languageCodes = listOf("be"),
            englishName = "Belarusian",
            nativeName = "Беларуская",
            qualityLabel = "Streaming with punctuation",
            packId = "be",
            file = VoiceModelFile(
                name = "be.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/be.tzf.gz",
                sizeBytes = 36_771_925,
                sha256 = "550c75a2e67f7d9a8f9a294a30d174ea3d4e6823035ce7905581f034c406f744",
            ),
        ),
        VoiceLanguageModel(
            id = "bg-sr-hr-bs-sl-mk",
            languageCodes = listOf("bg", "sr", "hr", "bs", "sl", "mk"),
            englishName = "Bulgarian + Serbian + Croatian + Bosnian + Slovenian + Macedonian",
            nativeName = "Български · Српски · Hrvatski · Bosanski · Slovenščina · Македонски",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "bg-sr-hr-bs-sl-mk",
            file = VoiceModelFile(
                name = "bg-sr-hr-bs-sl-mk.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/bg-sr-hr-bs-sl-mk.tzf.gz",
                sizeBytes = 36_792_910,
                sha256 = "5a0818f88129b4ca15a6e5684901329a056661d9b8b8025d69ac8bb242d9d189",
            ),
        ),
        VoiceLanguageModel(
            id = "bn",
            languageCodes = listOf("bn"),
            englishName = "Bangla",
            nativeName = "বাংলা",
            qualityLabel = "Streaming with punctuation. Author WER 14.4 FLEURS / 9.9 Common Voice",
            packId = "bn",
            file = VoiceModelFile(
                name = "bn.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/bn.tzf.gz",
                sizeBytes = 35_834_382,
                sha256 = "acf676cdf33b97072f83224a5af7af105f1a4d86d7e448b6a4afc5d387cba791",
            ),
        ),
        VoiceLanguageModel(
            id = "el",
            languageCodes = listOf("el"),
            englishName = "Greek",
            nativeName = "Ελληνικά",
            qualityLabel = "Streaming with punctuation",
            packId = "el",
            file = VoiceModelFile(
                name = "el.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/el.tzf.gz",
                sizeBytes = 35_845_004,
                sha256 = "d3f8672c1908d2bcc34c92ee33b32ea89deea0c0e94559b923d5b4a7f3cc2361",
            ),
        ),
        VoiceLanguageModel(
            id = "en-es-it-pt",
            languageCodes = listOf("en", "es", "it", "pt"),
            englishName = "English + Spanish + Italian + Portuguese",
            nativeName = "English · Español · Italiano · Português",
            qualityLabel = "Streaming with punctuation. English author WER 7.8 FLEURS / 13.5 Common Voice",
            packId = "en-es-it-pt",
            file = VoiceModelFile(
                name = "en-es-it-pt.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/en-es-it-pt.tzf.gz",
                sizeBytes = 32_201_841,
                sha256 = "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20",
            ),
        ),
        VoiceLanguageModel(
            id = "en-fa",
            languageCodes = listOf("en", "fa"),
            englishName = "English + Persian",
            nativeName = "English · فارسی",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "en-fa",
            file = VoiceModelFile(
                name = "en-fa.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/en-fa.tzf.gz",
                sizeBytes = 30_111_631,
                sha256 = "026ec5da9f9eede7619f2c18e1fe2766a389dd6368f998572d2edc7cb9e36411",
            ),
        ),
        VoiceLanguageModel(
            id = "en-km",
            languageCodes = listOf("en", "km"),
            englishName = "English + Khmer",
            nativeName = "English · ខ្មែរ",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "en-km",
            file = VoiceModelFile(
                name = "en-km.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/en-km.tzf.gz",
                sizeBytes = 30_127_841,
                sha256 = "3c967ecf85208ef859f8610084df306b844f01a82f072aeda1413f960774d590",
            ),
        ),
        VoiceLanguageModel(
            id = "en-ru-uk",
            languageCodes = listOf("en", "ru", "uk"),
            englishName = "English + Russian + Ukrainian",
            nativeName = "English · Русский · Українська",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "en-ru-uk",
            file = VoiceModelFile(
                name = "en-ru-uk.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/en-ru-uk.tzf.gz",
                sizeBytes = 33_400_935,
                sha256 = "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
            ),
        ),
        VoiceLanguageModel(
            id = "fa",
            languageCodes = listOf("fa"),
            englishName = "Persian",
            nativeName = "فارسی",
            qualityLabel = "Streaming with punctuation",
            packId = "fa",
            file = VoiceModelFile(
                name = "fa.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/fa.tzf.gz",
                sizeBytes = 35_815_690,
                sha256 = "88dce8f9af55e337f325834222808017fe5764a35e5a8ac52375b4779808e71f",
            ),
        ),
        VoiceLanguageModel(
            id = "fr-de",
            languageCodes = listOf("fr", "de"),
            englishName = "French + German",
            nativeName = "Français · Deutsch",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "fr-de",
            file = VoiceModelFile(
                name = "fr-de.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/fr-de.tzf.gz",
                sizeBytes = 32_274_593,
                sha256 = "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226",
            ),
        ),
        VoiceLanguageModel(
            id = "gu-bn-pa-si-or-as",
            languageCodes = listOf("gu", "bn", "pa", "si", "or", "as"),
            englishName = "Gujarati + Bangla + Punjabi + Sinhala + Odia + Assamese",
            nativeName = "ગુજરાતી · বাংলা · ਪੰਜਾਬੀ · සිංහල · ଓଡ଼ିଆ · অসমীয়া",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "gu-bn-pa-si-or-as",
            file = VoiceModelFile(
                name = "gu-bn-pa-si-or-as.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/gu-bn-pa-si-or-as.tzf.gz",
                sizeBytes = 38_290_793,
                sha256 = "5199fb8981ed019731d7baa1b078043607814b9c10ee76f0ef741a4583d9c83d",
            ),
        ),
        VoiceLanguageModel(
            id = "he",
            languageCodes = listOf("he"),
            englishName = "Hebrew",
            nativeName = "עברית",
            qualityLabel = "Streaming with punctuation",
            packId = "he",
            file = VoiceModelFile(
                name = "he.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/he.tzf.gz",
                sizeBytes = 37_799_563,
                sha256 = "dcda824d137c690816796803af6dfccaab82beb3a1d9387e446803b12aa2d365",
            ),
        ),
        VoiceLanguageModel(
            id = "hi-mr-ur",
            languageCodes = listOf("hi", "mr", "ur"),
            englishName = "Hindi + Marathi + Urdu",
            nativeName = "हिन्दी · मराठी · اردو",
            qualityLabel = "Streaming with punctuation. Hindi author WER about 10.4, Urdu about 13.1",
            packId = "hi-mr-ur",
            file = VoiceModelFile(
                name = "hi-mr-ur.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/hi-mr-ur.tzf.gz",
                sizeBytes = 31_845_582,
                sha256 = "e3e961db0dfb0fc7508b70015280a1e7aae97d5a458840ca08b7d475e59a94ed",
            ),
        ),
        VoiceLanguageModel(
            id = "hu-fi-et",
            languageCodes = listOf("hu", "fi", "et"),
            englishName = "Hungarian + Finnish + Estonian",
            nativeName = "Magyar · Suomi · Eesti",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "hu-fi-et",
            file = VoiceModelFile(
                name = "hu-fi-et.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/hu-fi-et.tzf.gz",
                sizeBytes = 37_774_766,
                sha256 = "1a9748a89206e1dd0d34111d36e9c26e6ce81118da9258287601adcaaebca353",
            ),
        ),
        VoiceLanguageModel(
            id = "id-ms",
            languageCodes = listOf("id", "ms"),
            englishName = "Indonesian + Malay",
            nativeName = "Bahasa Indonesia · Bahasa Melayu",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "id-ms",
            file = VoiceModelFile(
                name = "id-ms.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/id-ms.tzf.gz",
                sizeBytes = 31_307_736,
                sha256 = "5f4dc3a9a59b4ffbac3dfcef3cbd487c1859cb3967f38c1400e7a85230ae7eac",
            ),
        ),
        VoiceLanguageModel(
            id = "ja",
            languageCodes = listOf("ja"),
            englishName = "Japanese",
            nativeName = "日本語",
            qualityLabel = "Streaming with punctuation",
            packId = "ja",
            file = VoiceModelFile(
                name = "ja.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/ja.tzf.gz",
                sizeBytes = 38_764_152,
                sha256 = "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7",
            ),
        ),
        VoiceLanguageModel(
            id = "ka-hy",
            languageCodes = listOf("ka", "hy"),
            englishName = "Georgian + Armenian",
            nativeName = "ქართული · Հայերեն",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "ka-hy",
            file = VoiceModelFile(
                name = "ka-hy.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/ka-hy.tzf.gz",
                sizeBytes = 36_813_389,
                sha256 = "28977ea8f4dae34968e1bc8f717dc8c34773fdbad97e5991c4fa369e22e5d73b",
            ),
        ),
        VoiceLanguageModel(
            id = "kk-ky",
            languageCodes = listOf("kk", "ky"),
            englishName = "Kazakh + Kyrgyz",
            nativeName = "Қазақша · Кыргызча",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "kk-ky",
            file = VoiceModelFile(
                name = "kk-ky.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/kk-ky.tzf.gz",
                sizeBytes = 37_766_858,
                sha256 = "9af0bc3bb49824d7c5e02a9f81118b19d5d8984af75479a8ab18e8e0ccc7bd12",
            ),
        ),
        VoiceLanguageModel(
            id = "ko",
            languageCodes = listOf("ko"),
            englishName = "Korean",
            nativeName = "한국어",
            qualityLabel = "Streaming with punctuation",
            packId = "ko",
            file = VoiceModelFile(
                name = "ko.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/ko.tzf.gz",
                sizeBytes = 37_771_646,
                sha256 = "90628502ceb88b0d06f7d47a0d01f2a2c5be7ff5df940050c8a58837396a24f0",
            ),
        ),
        VoiceLanguageModel(
            id = "ku",
            languageCodes = listOf("ku"),
            englishName = "Kurdish",
            nativeName = "Kurdî / کوردی",
            qualityLabel = "Streaming with punctuation",
            packId = "ku",
            file = VoiceModelFile(
                name = "ku.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/ku.tzf.gz",
                sizeBytes = 36_787_158,
                sha256 = "142e1985f19571e75761fecd7d40d27d67f6c21090e4245cdebbb28205b08ae8",
            ),
        ),
        VoiceLanguageModel(
            id = "lt-lv",
            languageCodes = listOf("lt", "lv"),
            englishName = "Lithuanian + Latvian",
            nativeName = "Lietuvių · Latviešu",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "lt-lv",
            file = VoiceModelFile(
                name = "lt-lv.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/lt-lv.tzf.gz",
                sizeBytes = 36_807_639,
                sha256 = "908d833e27a77289c20ff114b9567e45836d33eb7b79af037df649906b7d6991",
            ),
        ),
        VoiceLanguageModel(
            id = "mn",
            languageCodes = listOf("mn"),
            englishName = "Mongolian",
            nativeName = "Монгол",
            qualityLabel = "Streaming with punctuation",
            packId = "mn",
            file = VoiceModelFile(
                name = "mn.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/mn.tzf.gz",
                sizeBytes = 36_715_471,
                sha256 = "4ad0c074a4996f2e7de27a96504b5967fb53dc218b1c701c7c7b34d87f50f295",
            ),
        ),
        VoiceLanguageModel(
            id = "my",
            languageCodes = listOf("my"),
            englishName = "Burmese",
            nativeName = "မြန်မာ",
            qualityLabel = "Streaming with punctuation",
            packId = "my",
            file = VoiceModelFile(
                name = "my.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/my.tzf.gz",
                sizeBytes = 35_838_550,
                sha256 = "d0deec7b8c745e5f66424c3b98e745d300b0c5f881372a040216dfcbdffda7ce",
            ),
        ),
        VoiceLanguageModel(
            id = "nl-sv-no-da-is-af",
            languageCodes = listOf("nl", "sv", "no", "da", "is", "af"),
            englishName = "Dutch + Swedish + Norwegian + Danish + Icelandic + Afrikaans",
            nativeName = "Nederlands · Svenska · Norsk · Dansk · Íslenska · Afrikaans",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "nl-sv-no-da-is-af",
            file = VoiceModelFile(
                name = "nl-sv-no-da-is-af.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/nl-sv-no-da-is-af.tzf.gz",
                sizeBytes = 38_278_216,
                sha256 = "f3953e13b986071c11fc333ae6d9ca973fc0a67e9364fb5203e4ac7082e8d234",
            ),
        ),
        VoiceLanguageModel(
            id = "pl-cs-sk",
            languageCodes = listOf("pl", "cs", "sk"),
            englishName = "Polish + Czech + Slovak",
            nativeName = "Polski · Čeština · Slovenčina",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "pl-cs-sk",
            file = VoiceModelFile(
                name = "pl-cs-sk.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/pl-cs-sk.tzf.gz",
                sizeBytes = 31_813_763,
                sha256 = "66ecf9a7b787e9dc77e8b1eb56357e38f309101ea8c531825b34961f8da891fd",
            ),
        ),
        VoiceLanguageModel(
            id = "ro-sq",
            languageCodes = listOf("ro", "sq"),
            englishName = "Romanian + Albanian",
            nativeName = "Română · Shqip",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "ro-sq",
            file = VoiceModelFile(
                name = "ro-sq.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/ro-sq.tzf.gz",
                sizeBytes = 36_809_390,
                sha256 = "3ded1e7a2330cf38ebabbf1521d90f91ab6f3c32fbf01be009910fc190546d91",
            ),
        ),
        VoiceLanguageModel(
            id = "ta-te-kn-ml",
            languageCodes = listOf("ta", "te", "kn", "ml"),
            englishName = "Tamil + Telugu + Kannada + Malayalam",
            nativeName = "தமிழ் · తెలుగు · ಕನ್ನಡ · മലയാളം",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "ta-te-kn-ml",
            file = VoiceModelFile(
                name = "ta-te-kn-ml.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/ta-te-kn-ml.tzf.gz",
                sizeBytes = 38_749_394,
                sha256 = "650a602c38c3472f0edc7aed79419fa059dc1b8887dc2e49e2333503add04853",
            ),
        ),
        VoiceLanguageModel(
            id = "tg",
            languageCodes = listOf("tg"),
            englishName = "Tajik",
            nativeName = "Тоҷикӣ",
            qualityLabel = "Streaming with punctuation",
            packId = "tg",
            file = VoiceModelFile(
                name = "tg.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/tg.tzf.gz",
                sizeBytes = 36_742_394,
                sha256 = "362f72d70df36b7c7dfeb78b440165d2c3035468dcb39eed0997aa371ebe2f69",
            ),
        ),
        VoiceLanguageModel(
            id = "th-lo",
            languageCodes = listOf("th", "lo"),
            englishName = "Thai + Lao",
            nativeName = "ไทย · ລາວ",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "th-lo",
            file = VoiceModelFile(
                name = "th-lo.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/th-lo.tzf.gz",
                sizeBytes = 36_804_870,
                sha256 = "0293cfe94a3a344c308365e348570427d6436f7bcc737da961d69eedc4c2b7d8",
            ),
        ),
        VoiceLanguageModel(
            id = "tk",
            languageCodes = listOf("tk"),
            englishName = "Turkmen",
            nativeName = "Türkmençe",
            qualityLabel = "Streaming with punctuation",
            packId = "tk",
            file = VoiceModelFile(
                name = "tk.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/tk.tzf.gz",
                sizeBytes = 36_778_359,
                sha256 = "17c8a03f92f6a80f3d20536fea81b685b8fe801f7b2226c767cf0f27fb27c967",
            ),
        ),
        VoiceLanguageModel(
            id = "tr-az",
            languageCodes = listOf("tr", "az"),
            englishName = "Turkish + Azerbaijani",
            nativeName = "Türkçe · Azərbaycan",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "tr-az",
            file = VoiceModelFile(
                name = "tr-az.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/tr-az.tzf.gz",
                sizeBytes = 31_313_496,
                sha256 = "8c24de3262e4615cb0734a32be7ebf9e48eaddf60d9a9bfd4f95d16bb0691a78",
            ),
        ),
        VoiceLanguageModel(
            id = "tt-ba",
            languageCodes = listOf("tt", "ba"),
            englishName = "Tatar + Bashkir",
            nativeName = "Татарча · Башҡортса",
            qualityLabel = "Streaming with punctuation, auto language",
            packId = "tt-ba",
            file = VoiceModelFile(
                name = "tt-ba.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/tt-ba.tzf.gz",
                sizeBytes = 37_754_681,
                sha256 = "3417ec872ce7cd9fff0935534a01d788d05b66d5c3e1b6c84f2b46d020442052",
            ),
        ),
        VoiceLanguageModel(
            id = "uz",
            languageCodes = listOf("uz"),
            englishName = "Uzbek",
            nativeName = "O‘zbek",
            qualityLabel = "Streaming with punctuation",
            packId = "uz",
            file = VoiceModelFile(
                name = "uz.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/uz.tzf.gz",
                sizeBytes = 34_192_838,
                sha256 = "28593eb4d94907077162a508c3953913e25ee1ae7e1c49888812e86e4a955546",
            ),
        ),
        VoiceLanguageModel(
            id = "vi",
            languageCodes = listOf("vi"),
            englishName = "Vietnamese",
            nativeName = "Tiếng Việt",
            qualityLabel = "Streaming with punctuation",
            packId = "vi",
            file = VoiceModelFile(
                name = "vi.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/vi.tzf.gz",
                sizeBytes = 36_794_068,
                sha256 = "57435cb0ccc03aabd571b15fe550dcb5474f7abc75d4e7f541aaa7d5cf6d25fe",
            ),
        ),
        VoiceLanguageModel(
            id = "yue",
            languageCodes = listOf("yue"),
            englishName = "Cantonese",
            nativeName = "粵語",
            qualityLabel = "Streaming with punctuation",
            packId = "yue",
            file = VoiceModelFile(
                name = "yue.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/yue.tzf.gz",
                sizeBytes = 39_728_127,
                sha256 = "8e7cce5aed5c546930259bb7f0eb5073b72194c2a403775b5b30e00c32fec29e",
            ),
        ),
        VoiceLanguageModel(
            id = "zh",
            languageCodes = listOf("zh"),
            englishName = "Mandarin Chinese",
            nativeName = "中文",
            qualityLabel = "Streaming with punctuation",
            packId = "zh",
            file = VoiceModelFile(
                name = "zh.tzf.gz",
                url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/zh.tzf.gz",
                sizeBytes = 37_248_428,
                sha256 = "533cd1ccf30fc6f4e0308dfa81f80f0323bacc51a927c1850a24e7a8e176bb59",
            ),
        ),
    )

    fun byId(id: String): VoiceLanguageModel? = models.firstOrNull { it.id == id }

    /**
     * Featured bundle (Karn v1.5.1): "English + Bangla + Hindi" as one
     * section. No single TinyASR pack covers all three, so the bundle
     * is the main English pack, the Bangla pack and the Hindi pack,
     * downloaded, shown and deleted together. Dictation with the
     * bundle selected picks the spoken language on-device.
     */
    const val FEATURED_BUNDLE_ID = "en-bn-hi"
    const val FEATURED_BUNDLE_TITLE = "English + Bangla + Hindi"
    val featuredBundleLanguages: List<String> = listOf("en", "bn", "hi")
    val featuredBundlePackIds: List<String> =
        listOf("en-es-it-pt", "bn", "hi-mr-ur")

    /**
     * The bundle packs also speak these languages. They are not
     * hidden: the featured row says so, search finds them, their
     * pack row appears for those searches, and bundle dictation
     * language-detects them per utterance like the main three.
     */
    val featuredBundleExtraLanguages: List<String> =
        listOf("es", "it", "pt", "mr", "ur")
    const val FEATURED_BUNDLE_ALSO_TEXT =
        "Also Spanish, Italian, Portuguese, Marathi, Urdu. " +
            "Uses your keyboard language; switch keyboard " +
            "language to change voice language"
    val featuredBundleAllLanguages: List<String> =
        listOf("en", "es", "it", "pt", "bn", "hi", "mr", "ur")

    fun featuredBundleModels(): List<VoiceLanguageModel> =
        featuredBundlePackIds.mapNotNull { byId(it) }

    /**
     * Single-language options (Karn v1.5.2): English, Bangla and
     * Hindi each downloadable alone, one pack only, beside the
     * bundle. The pack file is the same one the bundle uses, so a
     * pack installed via the bundle shows Installed here with no
     * duplicate download, and vice versa. [alsoText] is honest
     * about extra languages inside that pack file.
     */
    data class SingleLanguageOption(
        val code: String,
        val englishName: String,
        val nativeName: String,
        val packId: String,
        val alsoText: String?,
    ) {
        val title: String
            get() = if (nativeName == englishName) {
                englishName
            } else {
                "$nativeName · $englishName"
            }
    }

    /**
     * Every language individual (Karn v1.5.2): all 73 languages
     * as their own row, native + English name, pack size.
     * Underlying pack is shared and deduped: downloading Spanish
     * installs the English pack file once, then English, Italian
     * and Portuguese all show Installed with no second download.
     * Preferred pack per language: featured bundle pack for
     * English/Bangla/Hindi, else a single-language pack, else
     * the first pack covering it. Order: English, Bangla, Hindi
     * first, then alphabetical.
     */
    val singleLanguageOptions: List<SingleLanguageOption> by lazy {
        val codes = models.flatMap { it.languageCodes }.distinct()
        val options = codes.map { code ->
            val pack = featuredBundlePackFor(code)
                ?: models.firstOrNull { it.languageCodes == listOf(code) }
                ?: models.first { code in it.languageCodes }
            val index = pack.languageCodes.indexOf(code)
            val englishNames = pack.englishName.split(" + ")
            val nativeNames = pack.nativeName.split(" · ")
            val others = englishNames.filterIndexed { i, _ -> i != index }
            SingleLanguageOption(
                code = code,
                englishName = englishNames.getOrElse(index) { code },
                nativeName = nativeNames.getOrElse(index) { code },
                packId = pack.packId,
                alsoText = if (others.isEmpty()) {
                    null
                } else {
                    "Pack also includes " + others.joinToString(", ")
                },
            )
        }
        val featured = listOf("en", "bn", "hi")
        options.sortedWith(
            compareBy(
                { featured.indexOf(it.code).takeIf { i -> i >= 0 } ?: 3 },
                { it.englishName.lowercase() },
            ),
        )
    }

    /** How many languages the voice list shows before Show all. */
    const val TOP_LANGUAGE_COUNT = 10

    /**
     * Popular languages filling the top-10 list after English,
     * Bangla, Hindi and anything already installed (Karn v1.5.4).
     */
    val popularLanguageCodes: List<String> = listOf(
        "es", "ar", "fr", "de", "pt", "ru", "ur", "it",
        "ja", "ko", "zh", "tr", "id", "vi", "th", "fa",
    )

    /**
     * Default voice list (Karn v1.5.4, unit-tested): exactly
     * [TOP_LANGUAGE_COUNT] languages - English, Bangla, Hindi
     * first, then the selected language, then installed
     * languages, then popular ones, then
     * the rest in list order. Search and Show all bypass this
     * and show every one of the 73 languages.
     */
    fun topLanguageOptions(
        installedIds: Set<String>,
        limit: Int = TOP_LANGUAGE_COUNT,
        selectedCode: String? = null,
    ): List<SingleLanguageOption> {
        val byCode = singleLanguageOptions.associateBy { it.code }
        val ordered = LinkedHashSet<SingleLanguageOption>()
        for (code in listOf("en", "bn", "hi")) {
            byCode[code]?.let { ordered.add(it) }
        }
        // Selected language always in the top 10 (gate fix), ahead
        // of installed/popular fill, so the current choice is never
        // hidden behind Show all.
        selectedCode?.lowercase()?.let { code ->
            byCode[code]?.let { ordered.add(it) }
        }
        for (option in singleLanguageOptions) {
            if (option.packId in installedIds) ordered.add(option)
        }
        for (code in popularLanguageCodes) {
            byCode[code]?.let { ordered.add(it) }
        }
        ordered.addAll(singleLanguageOptions)
        return ordered.take(limit)
    }

    /** Stored selection value for an individual language row. */
    fun selectionIdFor(code: String): String = "lang:$code"

    fun individualOptionForSelection(
        selectionId: String,
    ): SingleLanguageOption? {
        if (!selectionId.startsWith("lang:")) return null
        val code = selectionId.removePrefix("lang:").lowercase()
        return singleLanguageOptions.firstOrNull { it.code == code }
    }

    /** Pack model behind any stored selection, bundle excluded. */
    fun modelForSelection(selectionId: String): VoiceLanguageModel? =
        individualOptionForSelection(selectionId)
            ?.let { byId(it.packId) }
            ?: byId(selectionId)

    fun singleLanguageModel(
        option: SingleLanguageOption,
    ): VoiceLanguageModel? = byId(option.packId)

    /** Single rows answer searches for their own language only. */
    fun singleLanguageMatches(
        option: SingleLanguageOption,
        query: String,
    ): Boolean {
        if (query.isBlank()) return true
        return searchMatches(
            query,
            listOf(
                option.code, option.englishName, option.nativeName,
            ) + if (option.code == "bn") listOf("bengali") else emptyList(),
        )
    }

    /** Pack that speaks [code] inside the bundle, or null. */
    fun featuredBundlePackFor(code: String): VoiceLanguageModel? =
        featuredBundleModels().firstOrNull {
            code.lowercase() in it.languageCodes
        }

    /** Total download size; helpers count only when not installed. */
    fun featuredBundleTotalBytes(helpersInstalled: Boolean): Long =
        featuredBundleModels().sumOf { it.totalBytes } +
            if (helpersInstalled) 0L else helperFiles.sumOf { it.sizeBytes }

    fun featuredBundleSizeLabel(helpersInstalled: Boolean): String =
        String.format(
            Locale.US, "%.1f MB",
            featuredBundleTotalBytes(helpersInstalled) / 1_000_000.0,
        )

    fun featuredBundleMissing(installedIds: Set<String>): List<VoiceLanguageModel> =
        featuredBundleModels().filter { it.id !in installedIds }

    fun featuredBundleInstalled(installedIds: Set<String>): Boolean =
        featuredBundleMissing(installedIds).isEmpty()

    /** Installed bundle packs, deleted together from the one section. */
    fun featuredBundleDeleteModels(
        installedIds: Set<String>,
    ): List<VoiceLanguageModel> =
        featuredBundleModels().filter { it.id in installedIds }

    /**
     * Overall bundle download progress, weighted by pack size so the
     * one progress bar moves evenly across all three packs. Installed
     * packs count as complete; [progressByPackId] holds the live
     * fraction of each pack still downloading.
     */
    fun featuredBundleProgress(
        installedIds: Set<String>,
        progressByPackId: Map<String, Float>,
    ): Float {
        val packs = featuredBundleModels()
        val total = packs.sumOf { it.totalBytes }
        if (total <= 0L) return 0f
        var done = 0.0
        for (pack in packs) {
            val fraction = when {
                pack.id in installedIds -> 1.0
                else -> (progressByPackId[pack.packId] ?: 0f)
                    .coerceIn(0f, 1f).toDouble()
            }
            done += pack.totalBytes * fraction
        }
        return (done / total).toFloat().coerceIn(0f, 1f)
    }

    /**
     * The featured section answers searches for its three main
     * languages and for the extra languages its packs also speak,
     * so Spanish/Marathi/Urdu searches never come up empty.
     */
    /**
     * Search normalization: lowercase, accents stripped ("espanol"
     * finds "español", "portugues" finds "português"). Non-Latin
     * scripts pass through unchanged apart from case.
     */
    fun normalizeSearch(text: String): String =
        Normalizer.normalize(text.trim().lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")

    /**
     * Multi-word search: every word of the query must match some
     * haystack, so "hindi urdu" and "bangla english" both work
     * instead of demanding one exact substring.
     */
    fun searchMatches(query: String, haystacks: List<String>): Boolean {
        val tokens = normalizeSearch(query)
            .split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        val normalized = haystacks.map { normalizeSearch(it) }
        return tokens.all { token ->
            normalized.any { it.contains(token) }
        }
    }

    fun featuredBundleMatches(query: String): Boolean {
        if (query.isBlank()) return true
        val haystacks = listOf(
            FEATURED_BUNDLE_TITLE,
            FEATURED_BUNDLE_ALSO_TEXT,
            "english", "bangla", "bengali", "hindi",
            "spanish", "italian", "portuguese", "marathi", "urdu",
            "বাংলা", "हिन्दी", "हिंदी",
            "español", "italiano", "português", "मराठी", "اردو",
        ) + featuredBundleAllLanguages
        return searchMatches(query, haystacks)
    }

    /**
     * Rows shown under the featured section. Bundle packs stay out
     * of the plain list (one clean featured section, no duplicate
     * messy rows), except when the search names an extra language
     * only that pack speaks: searching Urdu shows the Hindi +
     * Marathi + Urdu pack row, selectable on its own.
     */
    fun visibleModels(
        installedIds: Set<String>,
        query: String = "",
    ): List<VoiceLanguageModel> {
        val q = normalizeSearch(query)
        return displayOrder(installedIds, query).filter { model ->
            model.id !in featuredBundlePackIds ||
                (q.isNotEmpty() && model.languageCodes.any { code ->
                    code in featuredBundleExtraLanguages &&
                        searchMatches(
                            query,
                            listOf(code) + extraLanguageNames[code].orEmpty(),
                        )
                })
        }
    }

    private val extraLanguageNames: Map<String, List<String>> = mapOf(
        "es" to listOf("spanish", "español"),
        "it" to listOf("italian", "italiano"),
        "pt" to listOf("portuguese", "português"),
        "mr" to listOf("marathi", "मराठी"),
        "ur" to listOf("urdu", "اردو"),
    )

    /**
     * Maps a v1.4.2 selected language id (for example "hi", "en") to the
     * TinyASR pack that covers it, preferring the Bangla pack for "bn"
     * and the English + Spanish + Italian + Portuguese pack for "en".
     * Returns null when no pack covers the old language (the user is
     * asked to download a pack; nothing is chosen silently for them
     * beyond keeping their old setting value until they pick).
     */
    fun migrateSelectedId(oldId: String): String? {
        if (oldId == FEATURED_BUNDLE_ID) return oldId
        individualOptionForSelection(oldId)?.let { return oldId }
        byId(oldId)?.let { return it.id }
        val code = oldId.lowercase()
        if (code == "en") return "en-es-it-pt"
        // Prefer the single-language pack for the language (fa -> fa,
        // not en-fa; bn -> bn, not the gu-bn-... pack).
        models.firstOrNull { it.languageCodes == listOf(code) }?.let { return it.id }
        return models.firstOrNull { code in it.languageCodes }?.id
    }

    /**
     * Settings list order: installed packs first, then available;
     * Bangla first, then the main English pack, then alphabetical.
     * [query] filters by English name, native name or any language code
     * in the pack.
     */
    fun displayOrder(
        installedIds: Set<String>,
        query: String = "",
    ): List<VoiceLanguageModel> {
        val filtered = if (query.isBlank()) {
            models
        } else {
            models.filter { model ->
                searchMatches(
                    query,
                    listOf(model.englishName, model.nativeName) +
                        model.languageCodes,
                )
            }
        }
        fun rank(model: VoiceLanguageModel): Int = when (model.id) {
            "bn" -> 0
            "en-es-it-pt" -> 1
            else -> 2
        }
        val sorted = filtered.sortedWith(
            compareBy({ rank(it) }, { it.englishName.lowercase() }),
        )
        val (installed, available) = sorted.partition { it.id in installedIds }
        return installed + available
    }
}

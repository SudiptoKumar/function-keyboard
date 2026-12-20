/*
 * Copyright (C) 2026 The Function Keyboard Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.sudiptokumar.functionkeyboard.ime.voice

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.io.File

/** v1.4.1 offline voice: catalog integrity, VAD, downloader allowlist. */
class VoiceCatalogTest : FunSpec({
    test("catalog has 30 languages, Bangla and English first") {
        VoiceCatalog.models.size shouldBe 30
        VoiceCatalog.models[0].id shouldBe "bn"
        VoiceCatalog.models[1].id shouldBe "en"
        // v1.4.0 ids and storage folders are unchanged, so models
        // downloaded in v1.4.0 stay installed.
        VoiceCatalog.models[0].packId shouldBe "bn"
        VoiceCatalog.models[1].packId shouldBe "en"
    }

    test("ids and language codes are unique") {
        val ids = VoiceCatalog.models.map { it.id }
        ids.toSet().size shouldBe ids.size
        val codes = VoiceCatalog.models.map { it.languageCode }
        codes.toSet().size shouldBe codes.size
    }

    test("every catalog file is pinned, sized and allowlisted") {
        // Pinned revision: .../resolve/<40-hex commit>/...
        val pinned = Regex("/resolve/[0-9a-f]{40}/")
        for (model in VoiceCatalog.models) {
            model.files.isNotEmpty() shouldBe true
            (model.license in setOf("Apache-2.0", "MIT", "CC-BY-4.0")) shouldBe true
            for (file in model.files) {
                VoiceModelDownloader.isAllowedUrl(file.url) shouldBe true
                pinned.containsMatchIn(file.url) shouldBe true
                (file.sizeBytes > 0) shouldBe true
                file.sha256.length shouldBe 64
                file.sha256.all { it in '0'..'9' || it in 'a'..'f' } shouldBe true
                // Local file names are plain names inside the pack folder.
                file.name.contains("/") shouldBe false
            }
            // Recognizer file names must be among the downloaded files.
            val names = model.files.map { it.name }.toSet()
            names.size shouldBe model.files.size
            (model.tokens in names) shouldBe true
            when (model.kind) {
                VoiceModelKind.ONLINE_TRANSDUCER,
                VoiceModelKind.OFFLINE_TRANSDUCER -> {
                    (model.encoder in names) shouldBe true
                    (model.decoder in names) shouldBe true
                    (model.joiner in names) shouldBe true
                }
                VoiceModelKind.OFFLINE_NEMO_CTC,
                VoiceModelKind.OFFLINE_DOLPHIN -> {
                    (model.model in names) shouldBe true
                }
                VoiceModelKind.OFFLINE_WHISPER -> {
                    (model.encoder in names) shouldBe true
                    (model.decoder in names) shouldBe true
                }
            }
            // Shown size is the exact sum of the pinned files.
            model.totalBytes shouldBe model.files.sumOf { it.sizeBytes }
        }
    }

    test("shared packs share files and storage") {
        val byPack = VoiceCatalog.models.groupBy { it.packId }
        // Indic-Lekhan: Hindi/Urdu/Tamil/Telugu share encoder, decoder
        // and tokens; only the small joiner differs per language.
        val indic = byPack.getValue("indic-lekhan")
        indic.map { it.id }.toSet() shouldBe setOf("hi", "ur", "ta", "te")
        // Dolphin: one identical download for five languages.
        val dolphin = byPack.getValue("dolphin-base")
        dolphin.map { it.id }.toSet() shouldBe
            setOf("ar", "fa", "si", "ms", "fil")
        dolphin.map { it.files }.toSet().size shouldBe 1
        // Whisper pack is shared storage for Portuguese.
        byPack.getValue("whisper-base").map { it.id } shouldBe listOf("pt")
        // In every shared pack, a file name always means the same
        // pinned file, so downloads never overwrite each other.
        for ((_, members) in byPack) {
            val seen = mutableMapOf<String, VoiceModelFile>()
            for (member in members) {
                for (file in member.files) {
                    val previous = seen.putIfAbsent(file.name, file)
                    if (previous != null) {
                        previous shouldBe file
                    }
                }
            }
        }
    }

    test("download sizes shown to the user") {
        VoiceCatalog.byId("bn")!!.totalBytes shouldBe 28_380_554L
        VoiceCatalog.byId("bn")!!.sizeLabel shouldBe "28.4 MB"
        VoiceCatalog.byId("en")!!.totalBytes shouldBe 45_202_074L
        VoiceCatalog.byId("hi")!!.sizeLabel shouldBe "28.5 MB"
        VoiceCatalog.byId("tr")!!.sizeLabel shouldBe "23.5 MB"
        VoiceCatalog.byId("ar")!!.sizeLabel shouldBe "104.2 MB"
        VoiceCatalog.byId("pt")!!.sizeLabel shouldBe "160.6 MB"
    }

    test("streaming and phrase mode labels") {
        VoiceCatalog.byId("bn")!!.modeLabel shouldBe "Streaming"
        VoiceCatalog.byId("hi")!!.modeLabel shouldBe "Streaming"
        VoiceCatalog.byId("fr")!!.modeLabel shouldBe "Streaming"
        VoiceCatalog.byId("es")!!.modeLabel shouldBe "Phrase"
        VoiceCatalog.byId("ar")!!.modeLabel shouldBe "Phrase"
        VoiceCatalog.byId("pt")!!.modeLabel shouldBe "Phrase"
    }

    test("display order: installed first, Bangla/English first, then A-Z") {
        val none = VoiceCatalog.displayOrder(emptySet())
        none.take(2).map { it.id } shouldBe listOf("bn", "en")
        none[2].englishName shouldBe "Arabic"
        val withInstalled = VoiceCatalog.displayOrder(setOf("hi", "ar"))
        withInstalled.take(2).map { it.id } shouldBe listOf("ar", "hi")
        withInstalled[2].id shouldBe "bn"
        withInstalled[3].id shouldBe "en"
    }

    test("search matches English name, native name and code") {
        VoiceCatalog.displayOrder(emptySet(), "Hindi")
            .map { it.id } shouldBe listOf("hi")
        VoiceCatalog.displayOrder(emptySet(), "हिन्दी")
            .map { it.id } shouldBe listOf("hi")
        VoiceCatalog.displayOrder(emptySet(), "pt")
            .map { it.id } shouldBe listOf("pt")
        VoiceCatalog.displayOrder(emptySet(), "zzz").isEmpty() shouldBe true
    }

    test("allowlist rejects non-https and unknown hosts") {
        VoiceModelDownloader.isAllowedUrl("https://huggingface.co/a/b") shouldBe true
        VoiceModelDownloader.isAllowedUrl("http://huggingface.co/a/b") shouldBe false
        VoiceModelDownloader.isAllowedUrl("https://evil.example.com/a") shouldBe false
        VoiceModelDownloader.isAllowedUrl("https://huggingface.co.evil.com/a") shouldBe false
        VoiceModelDownloader.isAllowedUrl("not a url") shouldBe false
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

    test("english uppercase output is sentence-cased, Bangla untouched") {
        val en = VoiceCatalog.byId("en")!!
        val bn = VoiceCatalog.byId("bn")!!
        OfflineVoiceManager.normalize("HELLO I AM KARN", en) shouldBe "Hello I am karn"
        OfflineVoiceManager.normalize("আমি ভালো আছি", bn) shouldBe "আমি ভালো আছি"
        OfflineVoiceManager.normalize("  ", en) shouldBe ""
    }

    test("language tokens are stripped, other languages not re-cased") {
        val hi = VoiceCatalog.byId("hi")!!
        val ar = VoiceCatalog.byId("ar")!!
        val fr = VoiceCatalog.byId("fr")!!
        OfflineVoiceManager.normalize("<hi> हर कोई दुनिया", hi) shouldBe
            "हर कोई दुनिया"
        OfflineVoiceManager.normalize("<ar> <eg> مرحبا بالعالم", ar) shouldBe
            "مرحبا بالعالم"
        // Casing is English-only: French output is left as decoded.
        OfflineVoiceManager.normalize("BONJOUR LE MONDE", fr) shouldBe
            "BONJOUR LE MONDE"
    }

    test("phrase VAD ends after 1.2 s silence following speech") {
        val vad = PhraseVad()
        // 0.5 s of speech in 0.1 s chunks: no endpoint yet.
        repeat(5) { vad.onChunk(0.1f, 100) shouldBe false }
        vad.hasSpeech shouldBe true
        // 1.1 s of silence: still listening.
        repeat(11) { vad.onChunk(0.001f, 100) shouldBe false }
        // 1.2 s of silence: endpoint.
        vad.onChunk(0.001f, 100) shouldBe true
    }

    test("phrase VAD ignores leading silence and short noise") {
        val vad = PhraseVad()
        repeat(30) { vad.onChunk(0.001f, 100) shouldBe false }
        vad.hasSpeech shouldBe false
        // One 0.1 s blip is below the minimum speech length.
        vad.onChunk(0.1f, 100) shouldBe false
        repeat(20) { vad.onChunk(0.001f, 100) shouldBe false }
        vad.hasSpeech shouldBe false
    }

    test("phrase VAD caps at the maximum phrase length") {
        val vad = PhraseVad(maxMs = 30_000)
        var endedAtMs = -1L
        for (chunk in 1..400) {
            if (vad.onChunk(0.1f, 100)) {
                endedAtMs = chunk * 100L
                break
            }
        }
        endedAtMs shouldBe 30_000L
    }

    test("phrase VAD speech resets the silence timer") {
        val vad = PhraseVad()
        repeat(5) { vad.onChunk(0.1f, 100) }
        repeat(10) { vad.onChunk(0.001f, 100) shouldBe false }
        vad.onChunk(0.1f, 100) shouldBe false
        repeat(11) { vad.onChunk(0.001f, 100) shouldBe false }
        vad.onChunk(0.001f, 100) shouldBe true
    }

    test("RMS energy of silence and a constant signal") {
        PhraseVad.rms(FloatArray(1600)) shouldBe 0f
        PhraseVad.rms(FloatArray(1600) { 0.5f }) shouldBe 0.5f
        PhraseVad.rms(FloatArray(0)) shouldBe 0f
    }
})

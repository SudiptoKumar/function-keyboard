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

/** v1.4.0 offline voice: catalog integrity + downloader allowlist. */
class VoiceCatalogTest : FunSpec({
    test("catalog has Bangla first, then English") {
        VoiceCatalog.models.map { it.id } shouldBe listOf("bn", "en")
    }

    test("every catalog file is pinned, sized and allowlisted") {
        for (model in VoiceCatalog.models) {
            model.files.size shouldBe 4
            for (file in model.files) {
                VoiceModelDownloader.isAllowedUrl(file.url) shouldBe true
                file.sizeBytes shouldBe
                    file.sizeBytes.coerceAtLeast(1L)
                file.sha256.length shouldBe 64
                file.sha256.all { it in '0'..'9' || it in 'a'..'f' } shouldBe true
            }
            // Recognizer file names must be among the downloaded files.
            val names = model.files.map { it.name }.toSet()
            (model.encoder in names) shouldBe true
            (model.decoder in names) shouldBe true
            (model.joiner in names) shouldBe true
            (model.tokens in names) shouldBe true
        }
    }

    test("download sizes shown to the user") {
        VoiceCatalog.models[0].totalBytes shouldBe 28_380_554L
        VoiceCatalog.models[0].totalMb shouldBe 29L
        VoiceCatalog.models[1].totalBytes shouldBe 45_202_074L
        VoiceCatalog.models[1].totalMb shouldBe 46L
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
        val en = VoiceCatalog.models[1]
        val bn = VoiceCatalog.models[0]
        OfflineVoiceManager.normalize("HELLO I AM KARN", en) shouldBe "Hello I am karn"
        OfflineVoiceManager.normalize("আমি ভালো আছি", bn) shouldBe "আমি ভালো আছি"
        OfflineVoiceManager.normalize("  ", en) shouldBe ""
    }
})

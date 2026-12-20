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

import android.content.Context
import java.io.File

/** One downloadable file of a voice language model, pinned by SHA-256. */
data class VoiceModelFile(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
)

/**
 * A downloadable offline voice language. Models are never bundled in the
 * APK; the user downloads only the languages they choose, and every file
 * is verified against its pinned SHA-256 before use.
 */
data class VoiceLanguageModel(
    val id: String,
    val englishName: String,
    val nativeName: String,
    /** Short honest quality label shown under the language name. */
    val qualityLabel: String,
    val files: List<VoiceModelFile>,
    /** File names inside the model folder, for the recognizer config. */
    val encoder: String,
    val decoder: String,
    val joiner: String,
    val tokens: String,
    val modelType: String = "zipformer2",
) {
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }
    val totalMb: Long get() = (totalBytes + 999_999) / 1_000_000
}

/** Where downloaded voice models live (app-private storage). */
object VoiceModelStore {
    fun rootDir(context: Context): File = File(context.filesDir, "voice-models")

    fun modelDir(context: Context, model: VoiceLanguageModel): File =
        File(rootDir(context), model.id)

    fun isInstalled(context: Context, model: VoiceLanguageModel): Boolean {
        val dir = modelDir(context, model)
        return model.files.all { file ->
            val f = File(dir, file.name)
            f.isFile && f.length() == file.sizeBytes
        }
    }

    fun delete(context: Context, model: VoiceLanguageModel) {
        modelDir(context, model).deleteRecursively()
    }

    fun storageUsedBytes(context: Context): Long {
        val root = rootDir(context)
        if (!root.exists()) return 0L
        return root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}

/**
 * Downloadable voice languages. Every URL is pinned to a fixed revision
 * and every file to a SHA-256 verified live on 2026-12-20
 * (see voice-catalog-verified.md in the research notes). Models are
 * Apache-2.0; sherpa-onnx runtime is Apache-2.0, ONNX Runtime MIT.
 * Hindi/Urdu/Arabic are deferred: no same-format streaming model with a
 * verified license exists yet.
 */
object VoiceCatalog {
    val models: List<VoiceLanguageModel> = listOf(
        VoiceLanguageModel(
            id = "bn",
            englishName = "Bangla",
            nativeName = "বাংলা",
            qualityLabel = "Good for short messages, clear standard Bangla",
            encoder = "encoder.int8.onnx",
            decoder = "decoder.onnx",
            joiner = "joiner.onnx",
            tokens = "tokens.txt",
            modelType = "zipformer2",
            files = listOf(
                VoiceModelFile(
                    name = "encoder.int8.onnx",
                    url = "https://huggingface.co/mobilebytesensei/betterflow-bengali-streaming-transducer/resolve/26dc81d47304b17e87f896c27ed1aa659a65273a/encoder.int8.onnx",
                    sizeBytes = 25_254_760,
                    sha256 = "b1de4b93160bdf589bee7da2b085ffdf220da49a40f0af49d73598bbd1fc0247",
                ),
                VoiceModelFile(
                    name = "decoder.onnx",
                    url = "https://huggingface.co/mobilebytesensei/betterflow-bengali-streaming-transducer/resolve/26dc81d47304b17e87f896c27ed1aa659a65273a/decoder.onnx",
                    sizeBytes = 2_093_080,
                    sha256 = "fc03e8ca154593b95748198a56de115d4e6048d97c41692f93dfefb05f3693b4",
                ),
                VoiceModelFile(
                    name = "joiner.onnx",
                    url = "https://huggingface.co/mobilebytesensei/betterflow-bengali-streaming-transducer/resolve/26dc81d47304b17e87f896c27ed1aa659a65273a/joiner.onnx",
                    sizeBytes = 1_026_462,
                    sha256 = "1df7319f4f9c36d7130cacaf629e1d52e904070e7a14bca9d4f209edeb162da6",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/mobilebytesensei/betterflow-bengali-streaming-transducer/resolve/26dc81d47304b17e87f896c27ed1aa659a65273a/tokens.txt",
                    sizeBytes = 6_252,
                    sha256 = "6f3a4d64d7da07e7dd7f3fd679e07607be3ec149d1b807726dbb8bbcc80a9fe1",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "en",
            englishName = "English",
            nativeName = "English",
            qualityLabel = "Fast, clear English",
            encoder = "encoder-epoch-99-avg-1.int8.onnx",
            decoder = "decoder-epoch-99-avg-1.onnx",
            joiner = "joiner-epoch-99-avg-1.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "encoder-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17/resolve/d42f2d9f7ca24806fb667456a18a9f1b60f70d16/encoder-epoch-99-avg-1.int8.onnx",
                    sizeBytes = 42_845_182,
                    sha256 = "3810755ce7c3ab26b42a8bcf39d191308fa27fb0f53358823ba46141d03b7eb3",
                ),
                VoiceModelFile(
                    name = "decoder-epoch-99-avg-1.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17/resolve/d42f2d9f7ca24806fb667456a18a9f1b60f70d16/decoder-epoch-99-avg-1.onnx",
                    sizeBytes = 2_092_272,
                    sha256 = "45a7f940ecfb53d89fa270ad11b88b961e53a317203eb24b1c8e95ed208b0f30",
                ),
                VoiceModelFile(
                    name = "joiner-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17/resolve/d42f2d9f7ca24806fb667456a18a9f1b60f70d16/joiner-epoch-99-avg-1.int8.onnx",
                    sizeBytes = 259_572,
                    sha256 = "e085d73b593cf9b0707f370dbd656d58327d3fe36d80d849202ef81df02cb01e",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17/resolve/d42f2d9f7ca24806fb667456a18a9f1b60f70d16/tokens.txt",
                    sizeBytes = 5_048,
                    sha256 = "49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb",
                ),
            ),
        ),
    )
}

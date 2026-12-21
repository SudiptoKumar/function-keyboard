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
import java.util.Locale

/** One downloadable file of a voice language model, pinned by SHA-256. */
data class VoiceModelFile(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
)

/** How a voice model is decoded by sherpa-onnx. */
enum class VoiceModelKind {
    /** Live partials while speaking (OnlineRecognizer transducer). */
    ONLINE_TRANSDUCER,
    /** Phrase mode: record, then decode (OfflineRecognizer transducer). */
    OFFLINE_TRANSDUCER,
    /** Phrase mode, single-model NeMo CTC. */
    OFFLINE_NEMO_CTC,
    /** Phrase mode, Dolphin CTC, automatic language. */
    OFFLINE_DOLPHIN,
    /** Phrase mode, Whisper encoder/decoder. */
    OFFLINE_WHISPER,
}

/**
 * A downloadable offline voice language. Models are never bundled in the
 * APK; the user downloads only the languages they choose, and every file
 * is verified against its pinned SHA-256 before use.
 *
 * Languages that share one download share a [packId] storage folder:
 * Hindi/Urdu/Tamil/Telugu share the Indic-Lekhan encoder/decoder/tokens
 * (one small joiner per language), Arabic/Persian/Sinhala/Malay/Filipino
 * share the Dolphin pack, and Portuguese uses the shared Whisper pack.
 * Bangla ("bn") and English ("en") keep their v1.4.0 ids and folders, so
 * models downloaded in v1.4.0 stay installed.
 */
data class VoiceLanguageModel(
    val id: String,
    val languageCode: String,
    val englishName: String,
    val nativeName: String,
    /** Short honest quality label shown under the language name. */
    val qualityLabel: String,
    val kind: VoiceModelKind,
    /** Storage folder under voice-models; shared packs share one folder. */
    val packId: String,
    val license: String,
    val files: List<VoiceModelFile>,
    /** File names inside the pack folder, for the recognizer config. */
    val encoder: String = "",
    val decoder: String = "",
    val joiner: String = "",
    /** Single-model file (NeMo CTC / Dolphin). */
    val model: String = "",
    val tokens: String = "tokens.txt",
    val modelType: String = "",
) {
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }
    val totalMb: Long get() = (totalBytes + 999_999) / 1_000_000
    val sizeLabel: String
        get() = String.format(Locale.US, "%.1f MB", totalBytes / 1_000_000.0)
    val isStreaming: Boolean get() = kind == VoiceModelKind.ONLINE_TRANSDUCER
    /** "Streaming" = words appear live; "Phrase" = text after you pause. */
    val modeLabel: String get() = if (isStreaming) "Streaming" else "Phrase"
    val isSharedPack: Boolean get() = packId != id
}

/** Where downloaded voice models live (app-private storage). */
object VoiceModelStore {
    fun rootDir(context: Context): File = File(context.filesDir, "voice-models")

    fun modelDir(context: Context, model: VoiceLanguageModel): File =
        File(rootDir(context), model.packId)

    fun isInstalled(context: Context, model: VoiceLanguageModel): Boolean {
        val dir = modelDir(context, model)
        return model.files.all { file ->
            val f = File(dir, file.name)
            f.isFile && f.length() == file.sizeBytes
        }
    }

    /** Deletes the whole pack folder (all languages sharing it). */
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
 * and every file to a SHA-256 verified live on 2026-12-20/21 (research
 * notes voice-catalog-verified.md, voice-lang-indic.md,
 * voice-lang-europe.md, voice-lang-asia-multi.md). Only models with a
 * verified free license (Apache-2.0 / MIT / CC-BY-4.0) are listed;
 * sherpa-onnx runtime is Apache-2.0, ONNX Runtime MIT.
 *
 * Italian/Dutch/Polish NeMo CTC exports were spike-tested and dropped:
 * their int8 graphs use ConvInteger with int8 weights, which the
 * sherpa-onnx ONNX Runtime cannot execute (decode spike 2026-12-21).
 * The same applies to the 140 MB all-int8 IndicConformer exports, so
 * Marathi/Punjabi/Gujarati/Malayalam use the larger MatMul-int8
 * IndicConformer exports, which decode in the spike. Kannada was
 * dropped for quality (59.5% WER).
 */
object VoiceCatalog {
    val models: List<VoiceLanguageModel> = listOf(
        VoiceLanguageModel(
            id = "bn",
            languageCode = "bn",
            englishName = "Bangla",
            nativeName = "বাংলা",
            qualityLabel = "Good for short messages, clear standard Bangla",
            kind = VoiceModelKind.ONLINE_TRANSDUCER,
            packId = "bn",
            license = "Apache-2.0",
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
            languageCode = "en",
            englishName = "English",
            nativeName = "English",
            qualityLabel = "Fast, clear English",
            kind = VoiceModelKind.ONLINE_TRANSDUCER,
            packId = "en",
            license = "Apache-2.0",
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
        VoiceLanguageModel(
            id = "ar",
            languageCode = "ar",
            englishName = "Arabic",
            nativeName = "العربية",
            qualityLabel = "Shared pack — one download covers these; auto language",
            kind = VoiceModelKind.OFFLINE_DOLPHIN,
            packId = "dolphin-base",
            license = "Apache-2.0",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02/resolve/1f3a53d0ecf658f8b0974e2cfde368eee40732fa/model.int8.onnx",
                    sizeBytes = 103_729_802,
                    sha256 = "a3aa46c97f3f60f135ff949793cb05fabe7a0b3c484dc2e3cc699d354ee11b76",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02/resolve/1f3a53d0ecf658f8b0974e2cfde368eee40732fa/tokens.txt",
                    sizeBytes = 504_662,
                    sha256 = "c3788261a51df1899ea4b210b552cd42139204de72c0ad60f6cebb199078872e",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "as",
            languageCode = "as",
            englishName = "Assamese",
            nativeName = "অসমীয়া",
            qualityLabel = "Large download",
            kind = VoiceModelKind.OFFLINE_NEMO_CTC,
            packId = "as",
            license = "MIT",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/as/model.int8.onnx",
                    sizeBytes = 197_595_509,
                    sha256 = "b8c027e8ab6c9f64417a879b85c61254aefc3557b1875bf793fb5a33abb20426",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/tokens.txt",
                    sizeBytes = 67_605,
                    sha256 = "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "fil",
            languageCode = "fil",
            englishName = "Filipino",
            nativeName = "Filipino",
            qualityLabel = "Shared pack — one download covers these; auto language",
            kind = VoiceModelKind.OFFLINE_DOLPHIN,
            packId = "dolphin-base",
            license = "Apache-2.0",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02/resolve/1f3a53d0ecf658f8b0974e2cfde368eee40732fa/model.int8.onnx",
                    sizeBytes = 103_729_802,
                    sha256 = "a3aa46c97f3f60f135ff949793cb05fabe7a0b3c484dc2e3cc699d354ee11b76",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02/resolve/1f3a53d0ecf658f8b0974e2cfde368eee40732fa/tokens.txt",
                    sizeBytes = 504_662,
                    sha256 = "c3788261a51df1899ea4b210b552cd42139204de72c0ad60f6cebb199078872e",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "fr",
            languageCode = "fr",
            englishName = "French",
            nativeName = "Français",
            qualityLabel = "Quality model",
            kind = VoiceModelKind.ONLINE_TRANSDUCER,
            packId = "fr",
            license = "Apache-2.0",
            encoder = "encoder-epoch-29-avg-9-with-averaged-model.int8.onnx",
            decoder = "decoder-epoch-29-avg-9-with-averaged-model.onnx",
            joiner = "joiner-epoch-29-avg-9-with-averaged-model.onnx",
            tokens = "tokens.txt",
            modelType = "zipformer2",
            files = listOf(
                VoiceModelFile(
                    name = "encoder-epoch-29-avg-9-with-averaged-model.int8.onnx",
                    url = "https://huggingface.co/shaojieli/sherpa-onnx-streaming-zipformer-fr-2023-04-14/resolve/3db9565d9633758d6b87b9a7b3dc09ebfb6b2c73/encoder-epoch-29-avg-9-with-averaged-model.int8.onnx",
                    sizeBytes = 126_655_903,
                    sha256 = "47a94a7fdc8dff63d708be4ea0535747640224467f91e238311f1ddbdd09327e",
                ),
                VoiceModelFile(
                    name = "decoder-epoch-29-avg-9-with-averaged-model.onnx",
                    url = "https://huggingface.co/shaojieli/sherpa-onnx-streaming-zipformer-fr-2023-04-14/resolve/3db9565d9633758d6b87b9a7b3dc09ebfb6b2c73/decoder-epoch-29-avg-9-with-averaged-model.onnx",
                    sizeBytes = 2_092_272,
                    sha256 = "3ef2840b684440e26382af87b2174d25732a9f113f1965cd8abba7ffc5d033fb",
                ),
                VoiceModelFile(
                    name = "joiner-epoch-29-avg-9-with-averaged-model.onnx",
                    url = "https://huggingface.co/shaojieli/sherpa-onnx-streaming-zipformer-fr-2023-04-14/resolve/3db9565d9633758d6b87b9a7b3dc09ebfb6b2c73/joiner-epoch-29-avg-9-with-averaged-model.onnx",
                    sizeBytes = 1_026_462,
                    sha256 = "7c40deab303e1d5fe92c87a691e72819a8c385a58ad5c6f5ee6f6315a973d167",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/shaojieli/sherpa-onnx-streaming-zipformer-fr-2023-04-14/resolve/3db9565d9633758d6b87b9a7b3dc09ebfb6b2c73/tokens.txt",
                    sizeBytes = 4_819,
                    sha256 = "37fb3f2a7bcb85e5fff3f1f66be04e6fbb05077a22f56d177fe85704e945fb31",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "de",
            languageCode = "de",
            englishName = "German",
            nativeName = "Deutsch",
            qualityLabel = "Quality, with punctuation",
            kind = VoiceModelKind.OFFLINE_TRANSDUCER,
            packId = "de",
            license = "CC-BY-4.0",
            encoder = "encoder.int8.onnx",
            decoder = "decoder.int8.onnx",
            joiner = "joiner.int8.onnx",
            tokens = "tokens.txt",
            modelType = "nemo_transducer",
            files = listOf(
                VoiceModelFile(
                    name = "encoder.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-transducer-stt_de_fastconformer_hybrid_large_pc-int8/resolve/df32693bc4328136c455af24035a5ee1ec708df0/encoder.int8.onnx",
                    sizeBytes = 131_114_014,
                    sha256 = "10fbb959c36c461afb02ea87c109119eb001f30e91a130663bd6d5bbcba74ba9",
                ),
                VoiceModelFile(
                    name = "decoder.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-transducer-stt_de_fastconformer_hybrid_large_pc-int8/resolve/df32693bc4328136c455af24035a5ee1ec708df0/decoder.int8.onnx",
                    sizeBytes = 3_955_863,
                    sha256 = "4633a4b0a3f21f7ace4df02e772f5b5e63d45f84a71ee1e2660998fc4beb46ad",
                ),
                VoiceModelFile(
                    name = "joiner.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-transducer-stt_de_fastconformer_hybrid_large_pc-int8/resolve/df32693bc4328136c455af24035a5ee1ec708df0/joiner.int8.onnx",
                    sizeBytes = 1_408_183,
                    sha256 = "80f493f2885f6ccbd9cf9c20f4b6c616c2eb6dae48df6a5d4a0653354f7fe66b",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-transducer-stt_de_fastconformer_hybrid_large_pc-int8/resolve/df32693bc4328136c455af24035a5ee1ec708df0/tokens.txt",
                    sizeBytes = 10_686,
                    sha256 = "abb1136142604d6d1766ad5060bd4f4b1048d7a096cd094b2d40eec3e666be9f",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "gu",
            languageCode = "gu",
            englishName = "Gujarati",
            nativeName = "ગુજરાતી",
            qualityLabel = "Large download",
            kind = VoiceModelKind.OFFLINE_NEMO_CTC,
            packId = "gu",
            license = "MIT",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/gu/model.int8.onnx",
                    sizeBytes = 197_595_461,
                    sha256 = "822ed7f0b809bbd479275bf91c913d05564b88c0d082bbcba2f37999b88cb598",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/tokens.txt",
                    sizeBytes = 67_605,
                    sha256 = "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "hi",
            languageCode = "hi",
            englishName = "Hindi",
            nativeName = "हिन्दी",
            qualityLabel = "Clear standard Hindi",
            kind = VoiceModelKind.ONLINE_TRANSDUCER,
            packId = "indic-lekhan",
            license = "CC-BY-4.0",
            encoder = "encoder.int8.onnx",
            decoder = "decoder.int8.onnx",
            joiner = "joiner-hi.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "encoder.int8.onnx",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/encoder.int8.onnx",
                    sizeBytes = 26_600_262,
                    sha256 = "ff41c9251933ae3623b014ce42b502b9ade32d7646330286bdf3992d6aee85b9",
                ),
                VoiceModelFile(
                    name = "decoder.int8.onnx",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/decoder.int8.onnx",
                    sizeBytes = 1_052_689,
                    sha256 = "ffd6830adb9da04c91dfea514a8a5b546ee55dd3b0d61e82cb61ed1966db4100",
                ),
                VoiceModelFile(
                    name = "joiner-hi.int8.onnx",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/joiner-hi.int8.onnx",
                    sizeBytes = 781_479,
                    sha256 = "c78586bd1b181b739c68dde3ce1b966176bd56044ab9401a6ebd70eee167d0ed",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/tokens.txt",
                    sizeBytes = 20_578,
                    sha256 = "7b954984d94ed30f54a41e1f24e397f97c81d77bf0436f1102b05fe2d5605c67",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "id",
            languageCode = "id",
            englishName = "Indonesian",
            nativeName = "Bahasa Indonesia",
            qualityLabel = "Clear Indonesian",
            kind = VoiceModelKind.ONLINE_TRANSDUCER,
            packId = "id",
            license = "MIT",
            encoder = "encoder-iter-100000-avg-15-chunk-32-left-256.int8.onnx",
            decoder = "decoder-iter-100000-avg-15-chunk-32-left-256.onnx",
            joiner = "joiner-iter-100000-avg-15-chunk-32-left-256.int8.onnx",
            tokens = "tokens.txt",
            modelType = "zipformer2",
            files = listOf(
                VoiceModelFile(
                    name = "encoder-iter-100000-avg-15-chunk-32-left-256.int8.onnx",
                    url = "https://huggingface.co/spacewave/sherpa-onnx-streaming-zipformer2-id/resolve/4e5a13cbe3e9cd4e3775447d86178ef51759096f/encoder-iter-100000-avg-15-chunk-32-left-256.int8.onnx",
                    sizeBytes = 70_103_186,
                    sha256 = "3a6f85f5d199ad0d495562988af017a75d4ae81b51126db240d959b065d6eaad",
                ),
                VoiceModelFile(
                    name = "decoder-iter-100000-avg-15-chunk-32-left-256.onnx",
                    url = "https://huggingface.co/spacewave/sherpa-onnx-streaming-zipformer2-id/resolve/4e5a13cbe3e9cd4e3775447d86178ef51759096f/decoder-iter-100000-avg-15-chunk-32-left-256.onnx",
                    sizeBytes = 2_093_080,
                    sha256 = "e4b0c49fdd0a2da91ba99a2d2bbf4e392149c19e6abb4d4bc144c5d5f7d7a3e8",
                ),
                VoiceModelFile(
                    name = "joiner-iter-100000-avg-15-chunk-32-left-256.int8.onnx",
                    url = "https://huggingface.co/spacewave/sherpa-onnx-streaming-zipformer2-id/resolve/4e5a13cbe3e9cd4e3775447d86178ef51759096f/joiner-iter-100000-avg-15-chunk-32-left-256.int8.onnx",
                    sizeBytes = 259_417,
                    sha256 = "4b89d96292460a92dedcb39e0b17904f10dbad335a8ab11015e567b4864102e0",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/spacewave/sherpa-onnx-streaming-zipformer2-id/resolve/4e5a13cbe3e9cd4e3775447d86178ef51759096f/tokens.txt",
                    sizeBytes = 5_403,
                    sha256 = "f0b6f5bf602d96f60d79bb17192c51eeffb6189250f132b1dfdf72b130d66968",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "ja",
            languageCode = "ja",
            englishName = "Japanese",
            nativeName = "日本語",
            qualityLabel = "Clear Japanese",
            kind = VoiceModelKind.OFFLINE_TRANSDUCER,
            packId = "ja",
            license = "Apache-2.0",
            encoder = "encoder-epoch-99-avg-1.int8.onnx",
            decoder = "decoder-epoch-99-avg-1.onnx",
            joiner = "joiner-epoch-99-avg-1.onnx",
            tokens = "tokens.txt",
            modelType = "transducer",
            files = listOf(
                VoiceModelFile(
                    name = "encoder-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/DeL-TaiseiOzaki/sherpa-onnx-zipformer-ja-reazonspeech-2024-08-01/resolve/13b45961a89ff3633ea9028d7701054268921d50/encoder-epoch-99-avg-1.int8.onnx",
                    sizeBytes = 154_670_139,
                    sha256 = "2c7bd08a8a99f9ddd0d9e458456577b1f6279214e51426f114f9eced44c54e1d",
                ),
                VoiceModelFile(
                    name = "decoder-epoch-99-avg-1.onnx",
                    url = "https://huggingface.co/DeL-TaiseiOzaki/sherpa-onnx-zipformer-ja-reazonspeech-2024-08-01/resolve/13b45961a89ff3633ea9028d7701054268921d50/decoder-epoch-99-avg-1.onnx",
                    sizeBytes = 11_767_836,
                    sha256 = "58b18211ae06265466bfa17172dab574df94f76c8bcb61a3640c28ba860e4124",
                ),
                VoiceModelFile(
                    name = "joiner-epoch-99-avg-1.onnx",
                    url = "https://huggingface.co/DeL-TaiseiOzaki/sherpa-onnx-zipformer-ja-reazonspeech-2024-08-01/resolve/13b45961a89ff3633ea9028d7701054268921d50/joiner-epoch-99-avg-1.onnx",
                    sizeBytes = 10_720_115,
                    sha256 = "d38a81d1191c9ed6de6a1719503692e07e3e973e2364adde0abae5eaaded1174",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/DeL-TaiseiOzaki/sherpa-onnx-zipformer-ja-reazonspeech-2024-08-01/resolve/13b45961a89ff3633ea9028d7701054268921d50/tokens.txt",
                    sizeBytes = 45_754,
                    sha256 = "2c3ac659818a48a0c04010e0593bbc4d7c8a24a054340b01131499c05fd52def",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "ko",
            languageCode = "ko",
            englishName = "Korean",
            nativeName = "한국어",
            qualityLabel = "Clear Korean",
            kind = VoiceModelKind.OFFLINE_TRANSDUCER,
            packId = "ko",
            license = "Apache-2.0",
            encoder = "encoder-epoch-99-avg-1.int8.onnx",
            decoder = "decoder-epoch-99-avg-1.onnx",
            joiner = "joiner-epoch-99-avg-1.int8.onnx",
            tokens = "tokens.txt",
            modelType = "transducer",
            files = listOf(
                VoiceModelFile(
                    name = "encoder-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/k2-fsa/sherpa-onnx-zipformer-korean-2024-06-24/resolve/4eecf29bd7799383116985ee57ec79239dbab8b4/encoder-epoch-99-avg-1.int8.onnx",
                    sizeBytes = 70_784_728,
                    sha256 = "8b196d723421a0513c98ec25da2c43420c029e817f5e4a90b29ff80291c0af2b",
                ),
                VoiceModelFile(
                    name = "decoder-epoch-99-avg-1.onnx",
                    url = "https://huggingface.co/k2-fsa/sherpa-onnx-zipformer-korean-2024-06-24/resolve/4eecf29bd7799383116985ee57ec79239dbab8b4/decoder-epoch-99-avg-1.onnx",
                    sizeBytes = 11_309_084,
                    sha256 = "b486221625f4680659c21eaf0505c50e64a897583af4f9ca6f87dea762a33885",
                ),
                VoiceModelFile(
                    name = "joiner-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/k2-fsa/sherpa-onnx-zipformer-korean-2024-06-24/resolve/4eecf29bd7799383116985ee57ec79239dbab8b4/joiner-epoch-99-avg-1.int8.onnx",
                    sizeBytes = 2_581_421,
                    sha256 = "eb654db1ea2cc9d63474855f65958b6059084692a9f2eb4f3812aceb1e416a20",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/k2-fsa/sherpa-onnx-zipformer-korean-2024-06-24/resolve/4eecf29bd7799383116985ee57ec79239dbab8b4/tokens.txt",
                    sizeBytes = 60_246,
                    sha256 = "016bdf0965029263b7ad01b742366ee542ef0bef38261510e8176ff6f2e9e668",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "ms",
            languageCode = "ms",
            englishName = "Malay",
            nativeName = "Bahasa Melayu",
            qualityLabel = "Shared pack — one download covers these; auto language",
            kind = VoiceModelKind.OFFLINE_DOLPHIN,
            packId = "dolphin-base",
            license = "Apache-2.0",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02/resolve/1f3a53d0ecf658f8b0974e2cfde368eee40732fa/model.int8.onnx",
                    sizeBytes = 103_729_802,
                    sha256 = "a3aa46c97f3f60f135ff949793cb05fabe7a0b3c484dc2e3cc699d354ee11b76",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02/resolve/1f3a53d0ecf658f8b0974e2cfde368eee40732fa/tokens.txt",
                    sizeBytes = 504_662,
                    sha256 = "c3788261a51df1899ea4b210b552cd42139204de72c0ad60f6cebb199078872e",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "ml",
            languageCode = "ml",
            englishName = "Malayalam",
            nativeName = "മലയാളം",
            qualityLabel = "Large, weaker — clear speech helps",
            kind = VoiceModelKind.OFFLINE_NEMO_CTC,
            packId = "ml",
            license = "MIT",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/ml/model.int8.onnx",
                    sizeBytes = 197_595_555,
                    sha256 = "dcbdfa9f773db910508b40b703cb76c5974e8d4c6f123ea81265b40853c3f0c2",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/tokens.txt",
                    sizeBytes = 67_605,
                    sha256 = "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "zh",
            languageCode = "zh",
            englishName = "Mandarin Chinese",
            nativeName = "中文",
            qualityLabel = "Light model, basic quality",
            kind = VoiceModelKind.ONLINE_TRANSDUCER,
            packId = "zh",
            license = "Apache-2.0",
            encoder = "encoder-epoch-99-avg-1.int8.onnx",
            decoder = "decoder-epoch-99-avg-1.onnx",
            joiner = "joiner-epoch-99-avg-1.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "encoder-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23/resolve/204ad334e2e683fd295359930cc16fc0432a23ac/encoder-epoch-99-avg-1.int8.onnx",
                    sizeBytes = 21_621_684,
                    sha256 = "1c556ea57cec304e55ec4b72e52c1cc098bb01476ed7d90f3de939fe126487b1",
                ),
                VoiceModelFile(
                    name = "decoder-epoch-99-avg-1.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23/resolve/204ad334e2e683fd295359930cc16fc0432a23ac/decoder-epoch-99-avg-1.onnx",
                    sizeBytes = 7_509_745,
                    sha256 = "5ee0f03a2768ff1d5c83ef3a493243c7935d316cd41280037b14783a3467cc78",
                ),
                VoiceModelFile(
                    name = "joiner-epoch-99-avg-1.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23/resolve/204ad334e2e683fd295359930cc16fc0432a23ac/joiner-epoch-99-avg-1.int8.onnx",
                    sizeBytes = 1_795_562,
                    sha256 = "a7cf9d82757bdcf786059454495a9ca95e4bd7347f72473fc08d794475c36169",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23/resolve/204ad334e2e683fd295359930cc16fc0432a23ac/tokens.txt",
                    sizeBytes = 48_697,
                    sha256 = "8b294db9045d6e5f94647f4c1eec1af4da143a75053c399611444b378ff966ac",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "mr",
            languageCode = "mr",
            englishName = "Marathi",
            nativeName = "मराठी",
            qualityLabel = "Large, weaker — clear speech helps",
            kind = VoiceModelKind.OFFLINE_NEMO_CTC,
            packId = "mr",
            license = "MIT",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/mr/model.int8.onnx",
                    sizeBytes = 197_595_593,
                    sha256 = "1ea81e55c4b9b12624c9d02a5b9c1b6f7c871c78a55ff52d333f81cb5136eaf2",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/tokens.txt",
                    sizeBytes = 67_605,
                    sha256 = "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "ne",
            languageCode = "ne",
            englishName = "Nepali",
            nativeName = "नेपाली",
            qualityLabel = "Large download",
            kind = VoiceModelKind.OFFLINE_NEMO_CTC,
            packId = "ne",
            license = "MIT",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/ne/model.int8.onnx",
                    sizeBytes = 197_585_135,
                    sha256 = "fbbc564e369046fd788d4150192a7e47c4e675346ec3f1b78002937fb3ccfb56",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/tokens.txt",
                    sizeBytes = 67_605,
                    sha256 = "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "or",
            languageCode = "or",
            englishName = "Odia",
            nativeName = "ଓଡ଼ିଆ",
            qualityLabel = "Large download",
            kind = VoiceModelKind.OFFLINE_NEMO_CTC,
            packId = "or",
            license = "MIT",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/or/model.int8.onnx",
                    sizeBytes = 197_584_928,
                    sha256 = "31730e06bd186bca5c3214003c2a0b5eeb3234d079b5b81aa72547adbe1c9be7",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/tokens.txt",
                    sizeBytes = 67_605,
                    sha256 = "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "fa",
            languageCode = "fa",
            englishName = "Persian",
            nativeName = "فارسی",
            qualityLabel = "Shared pack — one download covers these; auto language",
            kind = VoiceModelKind.OFFLINE_DOLPHIN,
            packId = "dolphin-base",
            license = "Apache-2.0",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02/resolve/1f3a53d0ecf658f8b0974e2cfde368eee40732fa/model.int8.onnx",
                    sizeBytes = 103_729_802,
                    sha256 = "a3aa46c97f3f60f135ff949793cb05fabe7a0b3c484dc2e3cc699d354ee11b76",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02/resolve/1f3a53d0ecf658f8b0974e2cfde368eee40732fa/tokens.txt",
                    sizeBytes = 504_662,
                    sha256 = "c3788261a51df1899ea4b210b552cd42139204de72c0ad60f6cebb199078872e",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "pt",
            languageCode = "pt",
            englishName = "Portuguese",
            nativeName = "Português",
            qualityLabel = "Shared pack, with punctuation",
            kind = VoiceModelKind.OFFLINE_WHISPER,
            packId = "whisper-base",
            license = "Apache-2.0",
            encoder = "base-encoder.int8.onnx",
            decoder = "base-decoder.int8.onnx",
            tokens = "base-tokens.txt",
            modelType = "whisper",
            files = listOf(
                VoiceModelFile(
                    name = "base-encoder.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-encoder.int8.onnx",
                    sizeBytes = 29_120_534,
                    sha256 = "0b8fb1304b6109976038efff5ace81720e00386f3ff6b54ee8c75291ca0a1e11",
                ),
                VoiceModelFile(
                    name = "base-decoder.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-decoder.int8.onnx",
                    sizeBytes = 130_672_026,
                    sha256 = "9759d217388a01b3a4c7c15533201067b48ae819c4daafc8624e64b9409dc02d",
                ),
                VoiceModelFile(
                    name = "base-tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt",
                    sizeBytes = 816_730,
                    sha256 = "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "pa",
            languageCode = "pa",
            englishName = "Punjabi",
            nativeName = "ਪੰਜਾਬੀ",
            qualityLabel = "Large download",
            kind = VoiceModelKind.OFFLINE_NEMO_CTC,
            packId = "pa",
            license = "MIT",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/pa/model.int8.onnx",
                    sizeBytes = 197_595_548,
                    sha256 = "ccd02e5ae7e71b6719de517c2819ce570247c1d9e79b3348e76cfd5eb3e5dbbc",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/9721eb71eea141fae0982cfcdb9dd2e3d4953c4a/tokens.txt",
                    sizeBytes = 67_605,
                    sha256 = "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "ru",
            languageCode = "ru",
            englishName = "Russian",
            nativeName = "Русский",
            qualityLabel = "Clear Russian",
            kind = VoiceModelKind.ONLINE_TRANSDUCER,
            packId = "ru",
            license = "Apache-2.0",
            encoder = "encoder.int8.onnx",
            decoder = "decoder.onnx",
            joiner = "joiner.int8.onnx",
            tokens = "tokens.txt",
            modelType = "zipformer2",
            files = listOf(
                VoiceModelFile(
                    name = "encoder.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-small-ru-vosk-int8-2025-08-16/resolve/31fa603e4f31279c6e1f7600fed13dc4312663ab/encoder.int8.onnx",
                    sizeBytes = 26_214_060,
                    sha256 = "e0db705e94ec35d803b1df4f40cda23d064e1142977c80ab288430b109777a9d",
                ),
                VoiceModelFile(
                    name = "decoder.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-small-ru-vosk-int8-2025-08-16/resolve/31fa603e4f31279c6e1f7600fed13dc4312663ab/decoder.onnx",
                    sizeBytes = 2_093_080,
                    sha256 = "89b3088a9e20e1ef7f2e85ce1a3478afe6a9c4ac57369cabcc4beb8e95328ea0",
                ),
                VoiceModelFile(
                    name = "joiner.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-small-ru-vosk-int8-2025-08-16/resolve/31fa603e4f31279c6e1f7600fed13dc4312663ab/joiner.int8.onnx",
                    sizeBytes = 259_417,
                    sha256 = "b55784b071ab7512eab4c7c44e4f5478284ef33c83562cc6a249b972515a31e5",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-small-ru-vosk-int8-2025-08-16/resolve/31fa603e4f31279c6e1f7600fed13dc4312663ab/tokens.txt",
                    sizeBytes = 6_388,
                    sha256 = "93bbbc0bae6b78c0bbb743d4aa9fded3bb5ff3aac5f0200e3a769a5a05e0fdf6",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "si",
            languageCode = "si",
            englishName = "Sinhala",
            nativeName = "සිංහල",
            qualityLabel = "Shared pack — one download covers these; auto language",
            kind = VoiceModelKind.OFFLINE_DOLPHIN,
            packId = "dolphin-base",
            license = "Apache-2.0",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02/resolve/1f3a53d0ecf658f8b0974e2cfde368eee40732fa/model.int8.onnx",
                    sizeBytes = 103_729_802,
                    sha256 = "a3aa46c97f3f60f135ff949793cb05fabe7a0b3c484dc2e3cc699d354ee11b76",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02/resolve/1f3a53d0ecf658f8b0974e2cfde368eee40732fa/tokens.txt",
                    sizeBytes = 504_662,
                    sha256 = "c3788261a51df1899ea4b210b552cd42139204de72c0ad60f6cebb199078872e",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "es",
            languageCode = "es",
            englishName = "Spanish",
            nativeName = "Español",
            qualityLabel = "Quality, with punctuation",
            kind = VoiceModelKind.OFFLINE_NEMO_CTC,
            packId = "es",
            license = "CC-BY-4.0",
            model = "model.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "model.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-fast-conformer-ctc-es-1424-int8/resolve/05a9908f7571fd39c774445806dfb8189bcdb43d/model.int8.onnx",
                    sizeBytes = 131_652_445,
                    sha256 = "9539b206ba7cb46231e24eb1f1d7269370bfd45209c549d70e2bfd0e9f3b021a",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-fast-conformer-ctc-es-1424-int8/resolve/05a9908f7571fd39c774445806dfb8189bcdb43d/tokens.txt",
                    sizeBytes = 10_871,
                    sha256 = "6191b4853e3654f053c42f6fd184ca53b402987aefdd6ff6baa68034d803ee85",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "ta",
            languageCode = "ta",
            englishName = "Tamil",
            nativeName = "தமிழ்",
            qualityLabel = "Weaker — clear speech helps",
            kind = VoiceModelKind.ONLINE_TRANSDUCER,
            packId = "indic-lekhan",
            license = "CC-BY-4.0",
            encoder = "encoder.int8.onnx",
            decoder = "decoder.int8.onnx",
            joiner = "joiner-ta.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "encoder.int8.onnx",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/encoder.int8.onnx",
                    sizeBytes = 26_600_262,
                    sha256 = "ff41c9251933ae3623b014ce42b502b9ade32d7646330286bdf3992d6aee85b9",
                ),
                VoiceModelFile(
                    name = "decoder.int8.onnx",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/decoder.int8.onnx",
                    sizeBytes = 1_052_689,
                    sha256 = "ffd6830adb9da04c91dfea514a8a5b546ee55dd3b0d61e82cb61ed1966db4100",
                ),
                VoiceModelFile(
                    name = "joiner-ta.int8.onnx",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/joiner-ta.int8.onnx",
                    sizeBytes = 781_479,
                    sha256 = "0fe28d93c5496454aa84a787d0fca8360c543fb969cc24e2448a3c8dbb294275",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/tokens.txt",
                    sizeBytes = 20_578,
                    sha256 = "7b954984d94ed30f54a41e1f24e397f97c81d77bf0436f1102b05fe2d5605c67",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "te",
            languageCode = "te",
            englishName = "Telugu",
            nativeName = "తెలుగు",
            qualityLabel = "Experimental — clear speech helps",
            kind = VoiceModelKind.ONLINE_TRANSDUCER,
            packId = "indic-lekhan",
            license = "CC-BY-4.0",
            encoder = "encoder.int8.onnx",
            decoder = "decoder.int8.onnx",
            joiner = "joiner-te.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "encoder.int8.onnx",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/encoder.int8.onnx",
                    sizeBytes = 26_600_262,
                    sha256 = "ff41c9251933ae3623b014ce42b502b9ade32d7646330286bdf3992d6aee85b9",
                ),
                VoiceModelFile(
                    name = "decoder.int8.onnx",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/decoder.int8.onnx",
                    sizeBytes = 1_052_689,
                    sha256 = "ffd6830adb9da04c91dfea514a8a5b546ee55dd3b0d61e82cb61ed1966db4100",
                ),
                VoiceModelFile(
                    name = "joiner-te.int8.onnx",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/joiner-te.int8.onnx",
                    sizeBytes = 781_479,
                    sha256 = "f3f01e9c31259f10fbbe3a0750bef7ba528fc3a04610c7ae2513fec0aa5debde",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/tokens.txt",
                    sizeBytes = 20_578,
                    sha256 = "7b954984d94ed30f54a41e1f24e397f97c81d77bf0436f1102b05fe2d5605c67",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "th",
            languageCode = "th",
            englishName = "Thai",
            nativeName = "ไทย",
            qualityLabel = "Clear Thai",
            kind = VoiceModelKind.OFFLINE_TRANSDUCER,
            packId = "th",
            license = "Apache-2.0",
            encoder = "encoder-epoch-12-avg-5.int8.onnx",
            decoder = "decoder-epoch-12-avg-5.onnx",
            joiner = "joiner-epoch-12-avg-5.int8.onnx",
            tokens = "tokens.txt",
            modelType = "transducer",
            files = listOf(
                VoiceModelFile(
                    name = "encoder-epoch-12-avg-5.int8.onnx",
                    url = "https://huggingface.co/yfyeung/icefall-asr-gigaspeech2-th-zipformer-2024-06-20/resolve/e33c75c3e75fd0830acec75bc41f4e5d711bbec9/exp/encoder-epoch-12-avg-5.int8.onnx",
                    sizeBytes = 154_671_320,
                    sha256 = "9ceb14519103b854bafb41b952ac0aaedc037825c9d5aa991a8849f93d8cfc7d",
                ),
                VoiceModelFile(
                    name = "decoder-epoch-12-avg-5.onnx",
                    url = "https://huggingface.co/yfyeung/icefall-asr-gigaspeech2-th-zipformer-2024-06-20/resolve/e33c75c3e75fd0830acec75bc41f4e5d711bbec9/exp/decoder-epoch-12-avg-5.onnx",
                    sizeBytes = 5_165_084,
                    sha256 = "21ebb9302e1c72b352a4d14a4ae2cf0364dc741d1007dded5110e720b6e17ef4",
                ),
                VoiceModelFile(
                    name = "joiner-epoch-12-avg-5.int8.onnx",
                    url = "https://huggingface.co/yfyeung/icefall-asr-gigaspeech2-th-zipformer-2024-06-20/resolve/e33c75c3e75fd0830acec75bc41f4e5d711bbec9/exp/joiner-epoch-12-avg-5.int8.onnx",
                    sizeBytes = 1_033_417,
                    sha256 = "6ee983924b39ed7d5a57a57963daeaaeafcfc2095f0eae5bb0446fbba34842cf",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/yfyeung/icefall-asr-gigaspeech2-th-zipformer-2024-06-20/resolve/e33c75c3e75fd0830acec75bc41f4e5d711bbec9/data/lang_bpe_2000/tokens.txt",
                    sizeBytes = 39_142,
                    sha256 = "dd5fc99e7251a7dff28d459d812607c6dd4a3acfd248bdd8d869a5c251fc44f5",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "tr",
            languageCode = "tr",
            englishName = "Turkish",
            nativeName = "Türkçe",
            qualityLabel = "Beta — clear Turkish",
            kind = VoiceModelKind.ONLINE_TRANSDUCER,
            packId = "tr",
            license = "Apache-2.0",
            encoder = "encoder.int8.onnx",
            decoder = "decoder.int8.onnx",
            joiner = "joiner.int8.onnx",
            tokens = "tokens.txt",
            modelType = "zipformer2",
            files = listOf(
                VoiceModelFile(
                    name = "encoder.int8.onnx",
                    url = "https://huggingface.co/oayk/zipformer-asr-turkish-v1/resolve/adc8d7e604ee6aabd96ee3d67d7f41332547f478/streaming-640ms/encoder.int8.onnx",
                    sizeBytes = 23_081_809,
                    sha256 = "a6f846d2907f208c662997dac66d94e0a896047d11cd0f4e2305d9163214042c",
                ),
                VoiceModelFile(
                    name = "decoder.int8.onnx",
                    url = "https://huggingface.co/oayk/zipformer-asr-turkish-v1/resolve/adc8d7e604ee6aabd96ee3d67d7f41332547f478/streaming-640ms/decoder.int8.onnx",
                    sizeBytes = 278_030,
                    sha256 = "f856a1dc35983cb9090d7f1db9b39c1d38e8ff0b5838f37f6d1f05975c8f8e1d",
                ),
                VoiceModelFile(
                    name = "joiner.int8.onnx",
                    url = "https://huggingface.co/oayk/zipformer-asr-turkish-v1/resolve/adc8d7e604ee6aabd96ee3d67d7f41332547f478/streaming-640ms/joiner.int8.onnx",
                    sizeBytes = 163_417,
                    sha256 = "560df254116a1c614c427626774ef66d6bb3fbda3eaa0d3d602ce3eae3a04980",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/oayk/zipformer-asr-turkish-v1/resolve/adc8d7e604ee6aabd96ee3d67d7f41332547f478/streaming-640ms/tokens.txt",
                    sizeBytes = 5_739,
                    sha256 = "d76b4d3fed0e7a6cd9f3d1f294a86dd8e1eb0fdc92454577d3d8b9ca30a01557",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "ur",
            languageCode = "ur",
            englishName = "Urdu",
            nativeName = "اردو",
            qualityLabel = "Clear standard Urdu",
            kind = VoiceModelKind.ONLINE_TRANSDUCER,
            packId = "indic-lekhan",
            license = "CC-BY-4.0",
            encoder = "encoder.int8.onnx",
            decoder = "decoder.int8.onnx",
            joiner = "joiner-ur.int8.onnx",
            tokens = "tokens.txt",
            modelType = "",
            files = listOf(
                VoiceModelFile(
                    name = "encoder.int8.onnx",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/encoder.int8.onnx",
                    sizeBytes = 26_600_262,
                    sha256 = "ff41c9251933ae3623b014ce42b502b9ade32d7646330286bdf3992d6aee85b9",
                ),
                VoiceModelFile(
                    name = "decoder.int8.onnx",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/decoder.int8.onnx",
                    sizeBytes = 1_052_689,
                    sha256 = "ffd6830adb9da04c91dfea514a8a5b546ee55dd3b0d61e82cb61ed1966db4100",
                ),
                VoiceModelFile(
                    name = "joiner-ur.int8.onnx",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/joiner-ur.int8.onnx",
                    sizeBytes = 781_479,
                    sha256 = "efa060b0ab8e8bdef184584445931b39d6f8a22b20d3796950a18dd655da9711",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/Henil1/indic-lekhan/resolve/d13a34654cf84f5db266d3e36737f9f22e1183f4/640ms/tokens.txt",
                    sizeBytes = 20_578,
                    sha256 = "7b954984d94ed30f54a41e1f24e397f97c81d77bf0436f1102b05fe2d5605c67",
                ),
            ),
        ),
        VoiceLanguageModel(
            id = "vi",
            languageCode = "vi",
            englishName = "Vietnamese",
            nativeName = "Tiếng Việt",
            qualityLabel = "Clear Vietnamese",
            kind = VoiceModelKind.OFFLINE_TRANSDUCER,
            packId = "vi",
            license = "Apache-2.0",
            encoder = "encoder-epoch-12-avg-8.int8.onnx",
            decoder = "decoder-epoch-12-avg-8.onnx",
            joiner = "joiner-epoch-12-avg-8.int8.onnx",
            tokens = "tokens.txt",
            modelType = "transducer",
            files = listOf(
                VoiceModelFile(
                    name = "encoder-epoch-12-avg-8.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-zipformer-vi-int8-2025-04-20/resolve/b2745a435379992ad3f299635468db0c34918e1e/encoder-epoch-12-avg-8.int8.onnx",
                    sizeBytes = 70_876_129,
                    sha256 = "b3abdef7a660fea7faf5e076b3c7613b0fc98406707103784d018189bb522124",
                ),
                VoiceModelFile(
                    name = "decoder-epoch-12-avg-8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-zipformer-vi-int8-2025-04-20/resolve/b2745a435379992ad3f299635468db0c34918e1e/decoder-epoch-12-avg-8.onnx",
                    sizeBytes = 5_165_084,
                    sha256 = "d1d27cca84c824a8acf5ce6edf0f2c0880cfe295d2e69b95134de1707e1d9998",
                ),
                VoiceModelFile(
                    name = "joiner-epoch-12-avg-8.int8.onnx",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-zipformer-vi-int8-2025-04-20/resolve/b2745a435379992ad3f299635468db0c34918e1e/joiner-epoch-12-avg-8.int8.onnx",
                    sizeBytes = 1_033_417,
                    sha256 = "38ec49e1c18e4feb0cad4de13e25c83a866cf56f4a66f22e8ff579d591a69a46",
                ),
                VoiceModelFile(
                    name = "tokens.txt",
                    url = "https://huggingface.co/csukuangfj/sherpa-onnx-zipformer-vi-int8-2025-04-20/resolve/b2745a435379992ad3f299635468db0c34918e1e/tokens.txt",
                    sizeBytes = 25_847,
                    sha256 = "f536d03c2e95ebd2930cf0abec88e823bd17d3c1933da7ae6a82db3b80605e15",
                ),
            ),
        ),
    )

    fun byId(id: String): VoiceLanguageModel? = models.firstOrNull { it.id == id }

    /** Every language covered by the same download pack as [model]. */
    fun packMembers(model: VoiceLanguageModel): List<VoiceLanguageModel> =
        models.filter { it.packId == model.packId }

    /**
     * Settings list order: installed languages first, then available;
     * Bangla and English first in each group, then alphabetical.
     * [query] filters by English name, native name or language code.
     */
    fun displayOrder(
        installedIds: Set<String>,
        query: String = "",
    ): List<VoiceLanguageModel> {
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            models
        } else {
            models.filter {
                it.englishName.lowercase().contains(q) ||
                    it.nativeName.lowercase().contains(q) ||
                    it.languageCode.lowercase() == q
            }
        }
        fun rank(model: VoiceLanguageModel): Int = when (model.id) {
            "bn" -> 0
            "en" -> 1
            else -> 2
        }
        val sorted = filtered.sortedWith(
            compareBy({ rank(it) }, { it.englishName.lowercase() }),
        )
        val (installed, available) = sorted.partition { it.id in installedIds }
        return installed + available
    }
}

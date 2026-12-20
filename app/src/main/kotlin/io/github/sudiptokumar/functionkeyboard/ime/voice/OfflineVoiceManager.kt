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

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Offline dictation engine (sherpa-onnx, Apache-2.0).
 *
 * Audio is captured only while a dictation session is running, processed
 * entirely on the phone, and never stored or sent anywhere. The model is
 * loaded on mic tap and released when the session ends, so the keyboard
 * does not hold hundreds of MB while idle.
 */
object OfflineVoiceManager {

    sealed interface State {
        data object Idle : State
        data class Loading(val languageId: String) : State
        data class Listening(val languageId: String, val partialText: String) : State
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var sessionJob: Job? = null
    @Volatile private var stopRequested = false

    val isActive: Boolean get() = _state.value !is State.Idle

    fun hasMicPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Starts a dictation session. [onPartial] receives live text,
     * [onFinal] the finished sentence (endpoint or [stop]), [onError] a
     * plain-language failure. Exactly one of onFinal/onError ends it.
     */
    fun start(
        context: Context,
        model: VoiceLanguageModel,
        onPartial: (String) -> Unit = {},
        onFinal: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        cancelSession()
        stopRequested = false
        val appContext = context.applicationContext
        if (!hasMicPermission(appContext)) {
            _state.value = State.Error("Microphone permission is off")
            onError("Microphone permission is off. Turn on Offline voice in Settings > Voice input.")
            return
        }
        if (!VoiceModelStore.isInstalled(appContext, model)) {
            _state.value = State.Error("Voice language not downloaded")
            onError("${model.englishName} voice is not downloaded yet. Open Settings > Voice input to download it.")
            return
        }
        _state.value = State.Loading(model.id)
        sessionJob = scope.launch {
            var recognizer: OnlineRecognizer? = null
            var recorder: AudioRecord? = null
            try {
                val dir = VoiceModelStore.modelDir(appContext, model)
                recognizer = withContext(Dispatchers.Default) { createRecognizer(dir, model) }
                val stream = recognizer.createStream()
                recorder = createRecorder()
                recorder.startRecording()
                _state.value = State.Listening(model.id, "")

                val buffer = ShortArray(1600) // 0.1 s at 16 kHz
                var lastPartial = ""
                var endpointReached = false
                while (isActive && !endpointReached && !stopRequested) {
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    val samples = FloatArray(read) { buffer[it] / 32768f }
                    stream.acceptWaveform(samples, SAMPLE_RATE)
                    while (recognizer.isReady(stream)) {
                        recognizer.decode(stream)
                    }
                    val text = normalize(recognizer.getResult(stream).text, model)
                    if (text != lastPartial) {
                        lastPartial = text
                        _state.value = State.Listening(model.id, text)
                        withContext(Dispatchers.Main) { onPartial(text) }
                    }
                    if (recognizer.isEndpoint(stream)) {
                        endpointReached = true
                    }
                }
                // Flush the tail so the last words are not lost.
                stream.acceptWaveform(FloatArray(SAMPLE_RATE / 2), SAMPLE_RATE)
                while (recognizer.isReady(stream)) {
                    recognizer.decode(stream)
                }
                val finalText = normalize(recognizer.getResult(stream).text, model)
                    .ifBlank { lastPartial }
                stream.release()
                _state.value = State.Idle
                withContext(Dispatchers.Main) { onFinal(finalText) }
            } catch (e: Exception) {
                if (isActive) {
                    val message = "Voice recognition failed: ${e.message ?: "unknown error"}"
                    _state.value = State.Error(message)
                    withContext(Dispatchers.Main) { onError(message) }
                }
            } finally {
                runCatching { recorder?.stop() }
                recorder?.release()
                recognizer?.release()
                if (_state.value !is State.Error) {
                    _state.value = State.Idle
                }
            }
        }
    }

    /** Stops listening; the final text is still delivered via onFinal. */
    fun stop() {
        stopRequested = true
    }

    /** Cancels without delivering text (keyboard hidden, field changed). */
    fun cancelSession() {
        val job = sessionJob
        sessionJob = null
        job?.cancel()
        if (_state.value is State.Listening || _state.value is State.Loading) {
            _state.value = State.Idle
        }
    }

    fun showError(message: String) { _state.value = State.Error(message) }

    fun clearError() {
        if (_state.value is State.Error) _state.value = State.Idle
    }

    /** English model outputs UPPER-CASE with no punctuation; sentence-case it. */
    internal fun normalize(raw: String, model: VoiceLanguageModel): String {
        val text = raw.trim()
        if (model.id != "en" || text.isEmpty()) return text
        val lower = text.lowercase()
        return lower.replaceFirstChar { it.uppercase() }
            .replace(Regex("\\bi\\b"), "I")
    }

    private fun createRecognizer(dir: File, model: VoiceLanguageModel): OnlineRecognizer {
        val config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = File(dir, model.encoder).absolutePath,
                    decoder = File(dir, model.decoder).absolutePath,
                    joiner = File(dir, model.joiner).absolutePath,
                ),
                tokens = File(dir, model.tokens).absolutePath,
                numThreads = 2,
                debug = false,
                modelType = model.modelType,
            ),
            endpointConfig = EndpointConfig(
                rule1 = EndpointRule(false, 2.4f, 0f),
                rule2 = EndpointRule(true, 1.2f, 0f),
                rule3 = EndpointRule(false, 0f, 20f),
            ),
            enableEndpoint = true,
            decodingMethod = "greedy_search",
        )
        return OnlineRecognizer(assetManager = null, config = config)
    }

    @SuppressLint("MissingPermission") // checked in start()
    private fun createRecorder(): AudioRecord {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, SAMPLE_RATE * 2),
        )
        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            "Microphone could not be opened"
        }
        return recorder
    }

    private const val SAMPLE_RATE = 16000
}

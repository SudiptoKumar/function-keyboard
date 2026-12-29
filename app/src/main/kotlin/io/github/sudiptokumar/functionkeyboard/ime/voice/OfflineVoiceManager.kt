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

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Pure parsing of TinyASR session JSON events (unit-tested).
 *
 * Events: commit (final words appended), replace (paragraph pass
 * replaces all committed words), partial (open + tail words, not final
 * yet), eou (end-of-turn probability at a pause). A word marked
 * "join":true is written without a space before it (Chinese characters,
 * Khmer syllables, paragraph breaks); that flag is carried through to
 * joining. Parsing is a real JSON parser, so dictated text containing
 * JSON-looking substrings cannot split or invent events.
 */
internal object TinyAsrEvents {
    data class Word(val text: String, val join: Boolean = false)

    data class Parsed(
        val committed: List<Word>,
        val partial: List<Word>,
        val endOfTurn: Boolean,
    )

    /** Applies one JSON event array to the running transcript. */
    fun apply(json: String, committed: List<Word>): Parsed {
        val root = MiniJson.parse(json) as? List<*> ?: return Parsed(committed, emptyList(), false)
        var current = committed
        var partial = emptyList<Word>()
        var sawEndOfTurn = false
        for (event in root) {
            val obj = event as? Map<*, *> ?: continue
            fun words(key: String): List<Word> =
                (obj[key] as? List<*>)?.mapNotNull { item ->
                    val word = item as? Map<*, *> ?: return@mapNotNull null
                    val text = word["text"] as? String ?: return@mapNotNull null
                    Word(text, word["join"] == true)
                } ?: emptyList()
            when (obj["type"] as? String) {
                "commit" -> current = current + words("words")
                "replace" -> current = words("words")
                "partial" -> partial = words("open") + words("tail")
                "eou" -> {
                    val p = (obj["p"] as? Number)?.toDouble() ?: 0.0
                    if (p > 0.5) sawEndOfTurn = true
                }
            }
        }
        // Upstream emits eou BEFORE the commit that freezes the sentence
        // in the same array, so end-of-turn is judged only after the
        // whole array is applied (first sentence auto-ends too).
        return Parsed(current, partial, sawEndOfTurn && current.isNotEmpty())
    }

    /** Joins words into insertable text; join=true words get no space. */
    fun joinWords(words: List<Word>): String {
        val out = StringBuilder()
        for (word in words) {
            if (out.isNotEmpty() && !word.join) out.append(' ')
            out.append(word.text)
        }
        return out.toString()
            .replace(Regex(" *\n *"), "\n")
            .trim()
    }

    /** JSON string unescape (kept for tests / callers). */
    fun unescape(raw: String): String = MiniJson.unescape(raw)
}

/** Minimal strict JSON parser for TinyASR event arrays. */
internal object MiniJson {
    fun parse(json: String): Any? {
        val parser = Parser(json)
        val value = parser.value()
        parser.ws()
        return if (parser.atEnd()) value else null
    }

    fun unescape(raw: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    'n' -> { out.append('\n'); i += 2 }
                    't' -> { out.append('\t'); i += 2 }
                    'r' -> { out.append('\r'); i += 2 }
                    'b' -> { out.append('\b'); i += 2 }
                    'f' -> { out.append(''); i += 2 }
                    'u' -> {
                        val hex = raw.substring(i + 2, minOf(i + 6, raw.length))
                        val code = hex.toIntOrNull(16)
                        if (code != null && hex.length == 4) {
                            out.append(code.toChar()); i += 6
                        } else {
                            out.append('�'); i += 2
                        }
                    }
                    else -> { out.append(next); i += 2 }
                }
            } else {
                out.append(c); i++
            }
        }
        return out.toString()
    }

    private class Parser(private val s: String) {
        private var i = 0
        fun atEnd() = i >= s.length
        fun ws() { while (i < s.length && s[i] in " \t\n\r") i++ }

        fun value(): Any? {
            ws()
            if (atEnd()) return null
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun literal(word: String, result: Any?): Any? {
            if (s.startsWith(word, i)) i += word.length
            return result
        }

        private fun obj(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            i++ // {
            ws()
            if (!atEnd() && s[i] == '}') { i++; return map }
            while (!atEnd()) {
                ws()
                val key = string() ?: break
                ws()
                if (!atEnd() && s[i] == ':') i++
                map[key] = value()
                ws()
                if (!atEnd() && s[i] == ',') { i++; continue }
                if (!atEnd() && s[i] == '}') i++
                break
            }
            return map
        }

        private fun arr(): List<Any?> {
            val list = mutableListOf<Any?>()
            i++ // [
            ws()
            if (!atEnd() && s[i] == ']') { i++; return list }
            while (!atEnd()) {
                list.add(value())
                ws()
                if (!atEnd() && s[i] == ',') { i++; continue }
                if (!atEnd() && s[i] == ']') i++
                break
            }
            return list
        }

        private fun string(): String? {
            if (atEnd() || s[i] != '"') return null
            i++
            val start = i
            val raw = StringBuilder()
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    raw.append(s, i, i + 2)
                    // \uXXXX: keep the 4 hex digits with the escape.
                    if (s[i + 1] == 'u') {
                        val end = minOf(i + 6, s.length)
                        raw.append(s, i + 2, end)
                        i = end
                    } else {
                        i += 2
                    }
                } else if (c == '"') {
                    i++
                    return unescape(raw.toString())
                } else {
                    raw.append(c); i++
                }
            }
            return unescape(raw.toString())
        }

        private fun number(): Double? {
            val start = i
            while (i < s.length && s[i] in "-+0123456789.eE") i++
            return s.substring(start, i).toDoubleOrNull()
        }
    }
}

/** Language-ID result from the JNI bridge ("code:probability"). */
internal data class LidResult(val code: String, val probability: Float) {
    companion object {
        fun parse(encoded: String): LidResult? {
            val sep = encoded.lastIndexOf(':')
            if (sep <= 0) return null
            val probability = encoded.substring(sep + 1).toFloatOrNull() ?: return null
            return LidResult(encoded.substring(0, sep), probability)
        }

        /**
         * A detection is trusted only when it names a pack language with
         * real confidence. Anything else is "not sure yet" and the caller
         * keeps listening / re-detects instead of silently picking the
         * pack's first language.
         */
        fun trusted(result: LidResult?, candidates: List<String>): String? =
            result?.takeIf { it.code in candidates && it.probability >= MIN_PROBABILITY }?.code

        const val MIN_PROBABILITY = 0.5f
    }
}

/** Resolves a catalog code against the languages a loaded model names. */
internal object VoiceLanguageResolver {
    /**
     * Script variants chosen explicitly, by name, never by the order
     * the model file happens to list them in (the ku pack lists
     * ku-Sorani before ku-Kurmanji; the choice below is still
     * Kurmanji). Matching is case-insensitive and treats "_" like "-",
     * as upstream's one_lang does ("sr_latn" == "sr-Latn"), and the
     * model's own spelling is returned for passing back to the model.
     */
    val preferredVariants: Map<String, List<String>> = mapOf(
        "ku" to listOf("ku-Kurmanji", "ku-Sorani"),
        "uz" to listOf("uz-Latn", "uz-Cyrl"),
        "zh" to listOf("zh-Hans", "zh-Hant"),
        "sr" to listOf("sr-Cyrl", "sr-Latn"),
        "no" to listOf("no-Bokmål", "no-Bokmal", "no-Nynorsk"),
    )

    private fun normalize(code: String): String =
        code.trim().lowercase().replace('_', '-')

    /**
     * Exact match wins; otherwise the explicitly preferred script
     * variant above; otherwise the model's first variant of the code.
     * Null when the model does not cover the code at all.
     */
    fun resolve(code: String, modelLanguages: List<String>): String? {
        val wanted = normalize(code)
        modelLanguages.firstOrNull { normalize(it) == wanted }
            ?.let { return it }
        for (preferred in preferredVariants[wanted].orEmpty()) {
            modelLanguages.firstOrNull { normalize(it) == normalize(preferred) }
                ?.let { return it }
        }
        return modelLanguages.firstOrNull {
            normalize(it).substringBefore('-') == wanted
        }
    }

    data class Resolved(val codes: List<String>, val skipped: List<String>)

    /**
     * Resolves every catalog code, skipping (not failing on) any code
     * the loaded model does not name: one mismatched entry must not
     * make the whole pack unusable when its other languages work.
     * The caller warns about [Resolved.skipped] and fails only when
     * nothing at all resolved.
     */
    fun resolveAll(
        codes: List<String>,
        modelLanguages: List<String>,
    ): Resolved {
        val resolved = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        for (code in codes) {
            val match = resolve(code, modelLanguages)
            if (match != null) resolved.add(match) else skipped.add(code)
        }
        return Resolved(resolved, skipped)
    }
}

/**
 * How one AudioRecord.read() result is treated (unit-tested).
 *
 * Stop/cancel stops the recorder from another thread to unblock a
 * parked read; on some devices that read then returns a negative
 * error code instead of partial audio. That is the user's stop
 * working, not a microphone failure, so it must never throw or lose
 * the final text: it ends the read loop as STOPPED, or as CANCELLED
 * so the caller still delivers nothing. Only a negative/zero read
 * with no stop/cancel in flight is a real microphone error.
 */
internal object VoiceMicRead {
    enum class Kind { SAMPLES, STOPPED, CANCELLED, ERROR }

    data class Outcome(
        val kind: Kind,
        val samples: Int,
        val zeroReads: Int,
        val errorMessage: String? = null,
    )

    fun classify(
        read: Int,
        stopRequested: Boolean,
        cancelled: Boolean,
        zeroReads: Int,
        maxZeroReads: Int,
    ): Outcome = when {
        cancelled -> Outcome(Kind.CANCELLED, 0, zeroReads)
        stopRequested && read <= 0 -> Outcome(Kind.STOPPED, 0, zeroReads)
        read < 0 -> Outcome(
            Kind.ERROR, 0, zeroReads,
            "Microphone read failed (code $read)",
        )
        read == 0 -> {
            val zeros = zeroReads + 1
            if (zeros > maxZeroReads) {
                Outcome(
                    Kind.ERROR, 0, zeros,
                    "Microphone stopped responding",
                )
            } else {
                Outcome(Kind.SAMPLES, 0, zeros)
            }
        }
        else -> Outcome(Kind.SAMPLES, read, 0)
    }
}

/**
 * Identity of the editor dictation started in. Final text is committed
 * only if the current editor still matches this token and is not a
 * password field, so text can never land in a field the user switched to.
 */
data class VoiceEditorToken(
    val packageName: String?,
    val fieldId: Int,
    val inputType: Int,
    val isPassword: Boolean,
) {
    fun canCommitInto(current: VoiceEditorToken): Boolean =
        !isPassword && !current.isPassword &&
            packageName == current.packageName &&
            fieldId == current.fieldId &&
            inputType == current.inputType
}

/**
 * Offline dictation engine (TinyASR, GPL-3.0-or-later).
 *
 * Audio is captured only while a dictation session is running,
 * processed entirely on the phone, and never stored or sent anywhere.
 * Sessions are serialized: a new session waits for the previous one to
 * fully release the microphone and native handles, and every state
 * write / callback is generation-guarded so a cancelled session can
 * never overwrite or deliver into a newer one. Cancelling stops the
 * recorder (unblocking its read loop) and skips the finish pass, so no
 * text is delivered after a field switch or keyboard hide.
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
    private val sessionMutex = Mutex()
    private val generation = AtomicInteger(0)

    private class SessionControl(
        val generation: Int,
        val onCancelled: () -> Unit = {},
    ) {
        @Volatile var stopRequested = false
        @Volatile var cancelled = false
        @Volatile var recorder: AudioRecord? = null
        @Volatile var cancelNotified = false

        fun requestStop() {
            stopRequested = true
            // Unblock a recorder.read() parked in native code.
            runCatching { recorder?.stop() }
        }

        fun requestCancel() {
            cancelled = true
            stopRequested = true
            runCatching { recorder?.stop() }
        }
    }

    @Volatile private var currentControl: SessionControl? = null
    @Volatile private var sessionJob: Job? = null

    val isActive: Boolean get() = _state.value !is State.Idle

    fun hasMicPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** What one dictation session listens with. */
    private sealed interface Request {
        val labelId: String

        data class Single(val model: VoiceLanguageModel) : Request {
            override val labelId: String get() = model.id
        }

        /**
         * Featured English + Bangla + Hindi bundle. The spoken
         * language is picked on-device per session: a Bangla or
         * Hindi keyboard subtype starts that pack directly, anything
         * else (including the default English keyboard) runs language
         * ID over the first seconds among the three languages.
         */
        data class Bundle(val preferredLanguage: String?) : Request {
            override val labelId: String
                get() = VoiceCatalog.FEATURED_BUNDLE_ID
        }
    }

    /**
     * Starts continuous dictation. Partial text arrives via
     * [onPartial] as composing text for the field, each finished
     * segment via [onSegment] while listening continues, and the
     * pending tail via [onFinal] when the session ends (stop tap,
     * long silence before any speech, or the session cap).
     * [onCancelled] fires when the session is cancelled (keyboard
     * hidden, field switched) so the caller can discard composing
     * text; segments already delivered stay.
     */
    fun start(
        context: Context,
        model: VoiceLanguageModel,
        onPartial: (String) -> Unit = {},
        onSegment: (String) -> Unit = {},
        onFinal: (String) -> Unit,
        onCancelled: () -> Unit = {},
        onError: (String) -> Unit,
    ) = startInternal(
        context, Request.Single(model),
        onPartial, onSegment, onFinal, onCancelled, onError,
    )

    /** Continuous dictation with the featured three-language bundle. */
    fun startBundle(
        context: Context,
        preferredLanguage: String?,
        onPartial: (String) -> Unit = {},
        onSegment: (String) -> Unit = {},
        onFinal: (String) -> Unit,
        onCancelled: () -> Unit = {},
        onError: (String) -> Unit,
    ) = startInternal(
        context, Request.Bundle(preferredLanguage),
        onPartial, onSegment, onFinal, onCancelled, onError,
    )

    private fun startInternal(
        context: Context,
        request: Request,
        onPartial: (String) -> Unit,
        onSegment: (String) -> Unit,
        onFinal: (String) -> Unit,
        onCancelled: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val gen = generation.incrementAndGet()
        val previousControl = currentControl
        previousControl?.requestCancel()
        val control = SessionControl(gen, onCancelled)
        currentControl = control
        val previousJob = sessionJob
        previousJob?.cancel()
        // A superseded session discards its composing text.
        if (previousControl != null && !previousControl.cancelNotified) {
            previousControl.cancelNotified = true
            runCatching { previousControl.onCancelled() }
        }
        val appContext = context.applicationContext
        if (!hasMicPermission(appContext)) {
            _state.value = State.Error("Microphone permission is off")
            onError("Microphone permission is off. Turn on Offline voice in Settings > Voice input.")
            return
        }
        val missing = when (request) {
            is Request.Single ->
                if (VoiceModelStore.isInstalled(appContext, request.model)) {
                    null
                } else {
                    request.model
                }
            is Request.Bundle -> VoiceCatalog.featuredBundleModels()
                .firstOrNull { !VoiceModelStore.isInstalled(appContext, it) }
        }
        if (missing != null) {
            _state.value = State.Error("Voice language not downloaded")
            onError(
                "${missing.englishName} voice is not downloaded yet. " +
                    "Open Settings > Voice input to download it.",
            )
            return
        }
        _state.value = State.Loading(request.labelId)
        sessionJob = scope.launch {
            try {
                // Serialize: never two recorders / two loaded models.
                previousJob?.join()
                currentCoroutineContext().ensureActive()
                val finalText = sessionMutex.withLock {
                    runSession(appContext, request, control, onPartial, onSegment)
                }
                if (isCurrent(gen) && !control.cancelled) {
                    _state.value = State.Idle
                    withContext(Dispatchers.Main) {
                        if (isCurrent(gen) && !control.cancelled) onFinal(finalText)
                    }
                }
            } catch (e: CancellationException) {
                if (isCurrent(gen)) _state.value = State.Idle
                throw e
            } catch (e: Throwable) {
                if (isCurrent(gen) && !control.cancelled) {
                    val message = "Voice recognition failed: ${e.message ?: "unknown error"}"
                    _state.value = State.Error(message)
                    withContext(Dispatchers.Main) {
                        if (isCurrent(gen)) onError(message)
                    }
                }
            } finally {
                if (isCurrent(gen) && _state.value !is State.Error) {
                    _state.value = State.Idle
                }
            }
        }
    }

    private fun isCurrent(gen: Int): Boolean = generation.get() == gen

    /** Stops listening; the final text is still delivered via onFinal. */
    fun stop() {
        currentControl?.requestStop()
    }

    /** Cancels without delivering text (keyboard hidden, field changed). */
    fun cancelSession() {
        generation.incrementAndGet()
        val control = currentControl
        control?.requestCancel()
        currentControl = null
        sessionJob?.cancel()
        sessionJob = null
        if (_state.value is State.Listening || _state.value is State.Loading) {
            _state.value = State.Idle
        }
        // Discard composing text in the field dictation started in.
        // Segments already auto-committed stay. Called synchronously
        // while that editor is still current (hide / field switch).
        if (control != null && !control.cancelNotified) {
            control.cancelNotified = true
            runCatching { control.onCancelled() }
        }
    }

    fun showError(message: String) { _state.value = State.Error(message) }

    fun clearError() {
        if (_state.value is State.Error) _state.value = State.Idle
    }

    /** Cleans final text: whitespace only; punctuation/casing are the model's. */
    internal fun normalize(raw: String): String =
        raw.replace(Regex(" *\n *"), "\n").trim()

    /**
     * One continuous dictation session. Returns only the pending tail
     * that was not already delivered as a segment.
     *
     * Gboard-like flow (v1.5.1): partial text is composing text in
     * the field, a segment auto-commits on a silence endpoint (about
     * one second of quiet with stable text, sooner on model
     * end-of-turn) and listening continues for the next sentence
     * until stop, hide, field switch, or the session cap. Each
     * segment gets a fresh native session after its finish pass, so
     * a later paragraph replace can never rewrite or duplicate text
     * already committed into the field; the recorder keeps buffering
     * during the finish pass so the next sentence is not clipped.
     */
    private suspend fun CoroutineScope.runSession(
        context: Context,
        request: Request,
        control: SessionControl,
        onPartial: (String) -> Unit,
        onSegment: (String) -> Unit,
    ): String {
        val helpersDir = VoiceModelStore.helpersDir(context)
        val vadPath = File(helpersDir, "silero_vad.onnx").absolutePath
        val lidPath = File(helpersDir, "tinylid.bin").absolutePath
        val paraPath = File(helpersDir, "tinypar.tpar").absolutePath

        var models = 0L
        var session = 0L
        var lid = 0L
        var recorder: AudioRecord? = null
        var labelId = request.labelId

        fun publishState(text: String) {
            if (isCurrent(control.generation) && !control.cancelled) {
                _state.value = State.Listening(labelId, text)
            }
        }

        try {
            ensureActive()
            check(!control.cancelled) { throw CancellationException() }
            if (control.stopRequested) return ""
            recorder = createRecorder()
            control.recorder = recorder
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "Microphone could not be opened"
            }
            if (control.cancelled) throw CancellationException()
            // Marker for emulator journey proof (no audio/text content).
            Log.i("FunctionKeyboardVoice", "dictation listening pack=$labelId")
            publishState("")

            val buffer = ShortArray(1600) // 0.1 s at 16 kHz
            val tracker = VoiceSegmentTracker()
            val endpoint = VoiceSilenceEndpoint()
            var committed = emptyList<TinyAsrEvents.Word>()
            var totalSamples = 0L
            var segmentSamples = 0L
            var zeroReads = 0

            // Returns samples read; negative AudioRecord codes are errors,
            // never a busy-spin, and zero reads are bounded too. Except:
            // stop/cancel stops the recorder from another thread, which
            // can make this read return a negative code. That is the
            // stop working, so VoiceMicRead exempts it (returns 0, the
            // loop exits, final text is still delivered on stop, and
            // the cancelled check after the loop still throws on cancel).
            fun readChunk(): Int {
                val read = recorder!!.read(buffer, 0, buffer.size)
                val outcome = VoiceMicRead.classify(
                    read = read,
                    stopRequested = control.stopRequested,
                    cancelled = control.cancelled,
                    zeroReads = zeroReads,
                    maxZeroReads = MAX_ZERO_READS,
                )
                zeroReads = outcome.zeroReads
                if (outcome.kind == VoiceMicRead.Kind.ERROR) {
                    throw IllegalStateException(outcome.errorMessage)
                }
                return outcome.samples
            }

            suspend fun publish(partialWords: List<TinyAsrEvents.Word>) {
                val text = normalize(
                    TinyAsrEvents.joinWords(committed + partialWords),
                ).removeSuffix("...").trim()
                val composing = tracker.onPartial(text) ?: return
                if (isCurrent(control.generation) && !control.cancelled) {
                    publishState(composing)
                    withContext(Dispatchers.Main) {
                        if (isCurrent(control.generation) && !control.cancelled) {
                            onPartial(composing)
                        }
                    }
                }
            }

            fun push(samples: FloatArray): TinyAsrEvents.Parsed {
                val json = TinyAsrNative.sessionPush(session, samples)
                    ?: throw IllegalStateException(
                        "voice recognition stopped (${TinyAsrNative.lastError()})",
                    )
                return TinyAsrEvents.apply(json, committed)
            }

            /**
             * Buffers speech and detects the spoken language with
             * probability, re-detecting while unsure. Never silently
             * locks to the first candidate. Returns the detected code
             * and the buffered audio, or null when the user stopped
             * before anything was recognized.
             */
            suspend fun detectLanguage(
                candidates: List<String>,
            ): Pair<String, FloatArray>? {
                lid = TinyAsrNative.lidLoad(lidPath, vadPath)
                check(lid != 0L) {
                    "language detection could not start (${TinyAsrNative.lastError()}). " +
                        "Delete the voice pack in Settings > Voice input and download again"
                }
                val buffered = mutableListOf<FloatArray>()
                var bufferedSamples = 0
                var language: String? = null
                var nextDetectAt = LID_BUFFER_SAMPLES
                while (isActive && !control.stopRequested &&
                    bufferedSamples < LID_MAX_BUFFER_SAMPLES
                ) {
                    val read = readChunk()
                    if (read <= 0) continue
                    buffered.add(FloatArray(read) { buffer[it] / 32768f })
                    bufferedSamples += read
                    if (bufferedSamples >= nextDetectAt) {
                        val audio = flatten(buffered, bufferedSamples)
                        val result = LidResult.parse(
                            TinyAsrNative.lidDetect(
                                lid, audio, candidates.joinToString(","),
                            ),
                        )
                        language = LidResult.trusted(result, candidates)
                        if (language != null) break
                        publishState("")
                        nextDetectAt += SAMPLE_RATE // re-detect each second
                    }
                }
                if (control.cancelled) throw CancellationException()
                // Language decided or not, free the LID model.
                TinyAsrNative.lidFree(lid)
                lid = 0L
                if (language == null) {
                    if (control.stopRequested) return null
                    throw IllegalStateException(
                        "Could not tell which language you spoke. " +
                            "Speak a little longer, or download a single-language pack",
                    )
                }
                return language to flatten(buffered, bufferedSamples)
            }

            /** Loads one pack and resolves its catalog codes. */
            fun loadPack(model: VoiceLanguageModel): List<String> {
                val packDir = VoiceModelStore.modelDir(context, model)
                val asrPath = File(packDir, model.file.installedName).absolutePath
                models = TinyAsrNative.loadModels(asrPath, vadPath, paraPath)
                check(models != 0L) {
                    "voice model could not be loaded (${TinyAsrNative.lastError()}). " +
                        "Delete it in Settings > Voice input and download again"
                }
                // Validate catalog codes against the loaded model and
                // resolve script variants explicitly (ku -> ku-Kurmanji
                // etc.). One catalog code the model does not name is
                // warned about and skipped, not fatal: the pack's
                // other languages still work. Only a pack where
                // nothing resolves is an error.
                val modelLanguages = (0 until TinyAsrNative.langCount(models))
                    .mapNotNull { TinyAsrNative.lang(models, it) }
                val resolution = VoiceLanguageResolver.resolveAll(
                    model.languageCodes, modelLanguages,
                )
                if (resolution.skipped.isNotEmpty()) {
                    Log.w(
                        "FunctionKeyboardVoice",
                        "pack ${model.id}: model does not name " +
                            "${resolution.skipped}, skipping those languages",
                    )
                }
                return resolution.codes.ifEmpty {
                    throw IllegalStateException(
                        "voice pack does not cover language " +
                            "${model.languageCodes.firstOrNull()}. " +
                            "Delete it in Settings > Voice input and download again",
                    )
                }
            }

            val model: VoiceLanguageModel
            val language: String
            var bufferedAudio: FloatArray? = null
            when (request) {
                is Request.Single -> {
                    model = request.model
                    val resolvedCodes = loadPack(model)
                    if (model.isMultiLanguage) {
                        val detected = detectLanguage(resolvedCodes)
                            ?: return ""
                        language = detected.first
                        bufferedAudio = detected.second
                    } else {
                        language = resolvedCodes.first()
                    }
                }
                is Request.Bundle -> {
                    // A Bangla/Hindi keyboard starts that pack at
                    // once; the default English keyboard still gets
                    // language ID, so speaking Bangla with an English
                    // keyboard works without switching first.
                    val preferred = request.preferredLanguage
                        ?.lowercase()
                        ?.takeIf {
                            it in VoiceCatalog.featuredBundleLanguages &&
                                it != "en"
                        }
                    val code: String
                    if (preferred != null) {
                        code = preferred
                    } else {
                        val detected = detectLanguage(
                            VoiceCatalog.featuredBundleLanguages,
                        ) ?: return ""
                        code = detected.first
                        bufferedAudio = detected.second
                    }
                    model = VoiceCatalog.featuredBundlePackFor(code)
                        ?: throw IllegalStateException(
                            "voice pack does not cover language $code",
                        )
                    val resolvedCodes = loadPack(model)
                    language = VoiceLanguageResolver.resolve(
                        code, resolvedCodes,
                    ) ?: resolvedCodes.first()
                }
            }
            labelId = model.id
            ensureActive()
            if (control.cancelled) throw CancellationException()
            if (control.stopRequested) return ""
            publishState("")
            session = TinyAsrNative.sessionNew(models, language)
            check(session != 0L) {
                "voice session could not start (${TinyAsrNative.lastError()})"
            }
            bufferedAudio?.let { audio ->
                val parsed = push(audio)
                committed = parsed.committed
                publish(parsed.partial)
                totalSamples += audio.size
                segmentSamples += audio.size
            }

            /**
             * Finish pass for the current segment. With [deliver] the
             * segment auto-commits via onSegment and listening
             * continues; without it the text is the session's pending
             * tail for onFinal. The tracker guarantees each segment
             * is delivered exactly once.
             */
            suspend fun finishSegment(deliver: Boolean): String? {
                val finishJson = TinyAsrNative.sessionFinish(session)
                    ?: throw IllegalStateException(
                        "voice recognition stopped (${TinyAsrNative.lastError()})",
                    )
                val finished = TinyAsrEvents.apply(finishJson, committed)
                committed = finished.committed
                val finalText = normalize(TinyAsrEvents.joinWords(committed))
                TinyAsrNative.sessionFree(session)
                session = 0L
                committed = emptyList()
                segmentSamples = 0L
                endpoint.reset()
                val text = if (deliver) {
                    tracker.onEndpoint(finalText)
                } else {
                    tracker.onStop(finalText)
                }
                if (deliver && text != null) {
                    withContext(Dispatchers.Main) {
                        if (isCurrent(control.generation) &&
                            !control.cancelled
                        ) {
                            onSegment(text)
                        }
                    }
                }
                return text
            }

            while (isActive && !control.stopRequested) {
                // No speech at all yet: do not hold the mic open.
                // After the first segment, keep listening for the
                // next sentence until stop/hide/field switch.
                if (tracker.deliveredSegments == 0 &&
                    tracker.currentPartial.isBlank() &&
                    committed.isEmpty() &&
                    totalSamples > SILENCE_TIMEOUT_SAMPLES
                ) {
                    break
                }
                if (totalSamples > MAX_SESSION_SAMPLES) break
                val read = readChunk()
                if (read <= 0) continue
                totalSamples += read
                segmentSamples += read
                val parsed = push(FloatArray(read) { buffer[it] / 32768f })
                committed = parsed.committed
                val partialBefore = tracker.currentPartial
                publish(parsed.partial)
                val hasText = tracker.currentPartial.isNotBlank() ||
                    committed.isNotEmpty()
                val endpointHit = endpoint.feed(
                    rms = VoiceSilenceEndpoint.rms(buffer, read),
                    hasText = hasText,
                    textChanged = tracker.currentPartial != partialBefore,
                    endOfTurn = parsed.endOfTurn,
                )
                if (hasText && (endpointHit ||
                        segmentSamples > MAX_SEGMENT_SAMPLES)
                ) {
                    finishSegment(deliver = true)
                    if (control.cancelled) throw CancellationException()
                    if (control.stopRequested) break
                    session = TinyAsrNative.sessionNew(models, language)
                    check(session != 0L) {
                        "voice session could not start (${TinyAsrNative.lastError()})"
                    }
                    publishState("")
                }
            }
            if (control.cancelled) throw CancellationException()
            runCatching { recorder.stop() }
            // Stop tap (or cap/timeout) commits the pending tail; a
            // segment the endpoint already delivered returns null.
            return if (session != 0L) {
                finishSegment(deliver = false) ?: ""
            } else {
                ""
            }
        } finally {
            runCatching { recorder?.stop() }
            recorder?.release()
            if (control.recorder === recorder) control.recorder = null
            if (session != 0L) TinyAsrNative.sessionFree(session)
            if (lid != 0L) TinyAsrNative.lidFree(lid)
            if (models != 0L) TinyAsrNative.freeModels(models)
        }
    }

    private fun flatten(chunks: List<FloatArray>, total: Int): FloatArray {
        val audio = FloatArray(total)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(audio, offset)
            offset += chunk.size
        }
        return audio
    }

    @SuppressLint("MissingPermission") // checked in start()
    private fun createRecorder(): AudioRecord {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minBuffer > 0) { "Microphone could not be opened" }
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, SAMPLE_RATE * 2),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IllegalStateException("Microphone could not be opened")
        }
        return recorder
    }

    private const val SAMPLE_RATE = 16000
    private const val LID_BUFFER_SAMPLES = SAMPLE_RATE * 3
    private const val LID_MAX_BUFFER_SAMPLES = SAMPLE_RATE * 10
    private const val SILENCE_TIMEOUT_SAMPLES = SAMPLE_RATE * 20L
    private const val MAX_SEGMENT_SAMPLES = SAMPLE_RATE * 120L
    private const val MAX_SESSION_SAMPLES = SAMPLE_RATE * 600L
    private const val MAX_ZERO_READS = 50
}

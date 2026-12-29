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
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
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
            // A word starting with a combining mark (Bangla/Hindi
            // vowel sign) or closing punctuation attaches to the
            // word before it, space or not: "কাজ" + "ে" is "কাজে",
            // never "কাজ ে".
            val attaches = word.join ||
                word.text.firstOrNull()?.let {
                    it.isCombiningMark() || it in ".,!?;:%)]}।،؟؛。！？、"
                } == true
            if (out.isNotEmpty() && !attaches) out.append(' ')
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

        /**
         * Best guess for a finished short utterance, where waiting
         * for full confidence would lose the words entirely. Only
         * a candidate clearly above chance is accepted; the caller
         * falls back plainly (and logs it) when even that fails.
         */
        fun bestForShortUtterance(
            result: LidResult?,
            candidates: List<String>,
        ): String? {
            if (result == null || result.code !in candidates) return null
            val aboveChance = maxOf(
                MIN_SHORT_PROBABILITY,
                1.5f / candidates.size.coerceAtLeast(1),
            )
            return result.code.takeIf { result.probability >= aboveChance }
        }

        const val MIN_PROBABILITY = 0.5f
        const val MIN_SHORT_PROBABILITY = 0.2f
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
    /**
     * Unique editor-session identity, incremented by the IME service
     * on every new start-input (gate round 2). Package + field id +
     * input type collide when the same app reuses a field id for a
     * different field instance; the session id never does. Zero
     * means "no real editor" and can never receive dictation.
     */
    val sessionId: Long = 0L,
) {
    fun canCommitInto(current: VoiceEditorToken): Boolean =
        !isPassword && !current.isPassword &&
            sessionId != 0L && sessionId == current.sessionId &&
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
 * text is delivered after a field switch or keyboard hide, except a
 * tail the user already stopped: that is finalized synchronously
 * before the editor goes away, never discarded.
 */
object OfflineVoiceManager {

    sealed interface State {
        data object Idle : State
        data class Loading(val languageId: String) : State
        data class Listening(
            val languageId: String,
            val partialText: String,
            val notice: String? = null,
        ) : State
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
        val onFinalize: () -> Unit = {},
    ) {
        @Volatile var stopRequested = false
        @Volatile var cancelled = false
        @Volatile var recorder: AudioRecord? = null
        @Volatile var cancelNotified = false

        /**
         * Stop was requested, then the keyboard hid or the field
         * switched: the visible partial was finalized synchronously
         * and decoding of the buffered tail continues detached.
         * The tail is delivered only into the same editor session;
         * it is never cancelled away (short utterances whose audio
         * was still buffered must not be lost) and never committed
         * into a different field.
         */
        @Volatile var detachedFinalize = false
        @Volatile var finished = false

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

        /**
         * Synchronous end notification, decided from the state
         * before cancel overwrites it: a stopped tail finalizes,
         * a merely cancelled partial is discarded, exactly once.
         */
        fun notifyEnd() {
            when (
                VoiceCancelDecision.decide(
                    stopRequested, cancelled, cancelNotified,
                )
            ) {
                VoiceCancelDecision.Action.NONE -> Unit
                VoiceCancelDecision.Action.FINALIZE_TAIL -> {
                    cancelNotified = true
                    runCatching { onFinalize() }
                }
                VoiceCancelDecision.Action.DISCARD_PARTIAL -> {
                    cancelNotified = true
                    runCatching { onCancelled() }
                }
            }
        }
    }

    @Volatile private var currentControl: SessionControl? = null
    @Volatile private var sessionJob: Job? = null

    /**
     * Session decoding its stopped tail detached after hide/switch.
     * Repeated cancel calls (finish-input, window-hidden) must not
     * cancel it: that is exactly the short-utterance loss this
     * state exists to prevent.
     */
    @Volatile private var detachedControl: SessionControl? = null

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
         * language is picked on-device per utterance, never locked
         * for the session: a Bangla or Hindi keyboard subtype
         * starts the first utterance directly, and every utterance
         * after that runs language ID among all bundle languages.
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
     * text; segments already delivered stay. [onFinalize] fires
     * instead when stop was already requested before that hide or
     * switch, so the stopped tail is committed, not lost.
     */
    fun start(
        context: Context,
        model: VoiceLanguageModel,
        onPartial: (String) -> Unit = {},
        onSegment: (String) -> Unit = {},
        onFinal: (String) -> Unit,
        onCancelled: () -> Unit = {},
        onError: (String) -> Unit,
        onFinalize: () -> Unit = {},
    ) = startInternal(
        context, Request.Single(model),
        onPartial, onSegment, onFinal, onCancelled, onError, onFinalize,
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
        onFinalize: () -> Unit = {},
    ) = startInternal(
        context, Request.Bundle(preferredLanguage),
        onPartial, onSegment, onFinal, onCancelled, onError, onFinalize,
    )

    private fun startInternal(
        context: Context,
        request: Request,
        onPartial: (String) -> Unit,
        onSegment: (String) -> Unit,
        onFinal: (String) -> Unit,
        onCancelled: () -> Unit,
        onError: (String) -> Unit,
        onFinalize: () -> Unit,
    ) {
        val gen = generation.incrementAndGet()
        val previousControl = currentControl
        // A superseded session discards its composing text, unless
        // stop was already requested: then its tail finalizes. A
        // detached-finalizing session is left to finish decoding;
        // the new session waits for it on the session mutex, so its
        // tail is delivered (same editor only) instead of lost.
        if (previousControl?.detachedFinalize != true) {
            previousControl?.notifyEnd()
            previousControl?.requestCancel()
        }
        val control = SessionControl(gen, onCancelled, onFinalize)
        currentControl = control
        val previousJob = sessionJob
        if (previousControl?.detachedFinalize != true) {
            previousJob?.cancel()
        }
        val appContext = context.applicationContext
        if (!hasMicPermission(appContext)) {
            if (currentControl === control) currentControl = null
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
            if (currentControl === control) currentControl = null
            _state.value = State.Error("Voice language not downloaded")
            onError(
                "${missing.englishName} voice is not downloaded yet. " +
                    "Open Settings > Voice input to download it.",
            )
            return
        }
        _state.value = State.Loading(request.labelId)
        lateinit var job: Job
        job = scope.launch {
            try {
                // Serialize: never two recorders / two loaded models.
                previousJob?.join()
                currentCoroutineContext().ensureActive()
                val result = sessionMutex.withLock {
                    runSession(appContext, request, control, onPartial, onSegment)
                }
                // A detached-finalizing session still delivers its
                // decoded tail even though a newer session may have
                // taken over the generation; the caller commits it
                // only into the same editor session, suffix-only.
                if ((isCurrent(gen) || control.detachedFinalize) &&
                    !control.cancelled
                ) {
                    if (isCurrent(gen)) _state.value = State.Idle
                    withContext(Dispatchers.Main) {
                        if ((isCurrent(gen) || control.detachedFinalize) &&
                            !control.cancelled
                        ) {
                            onFinal(result.tail)
                        }
                    }
                    // Ten-minute limit: tail committed above, then a
                    // plain notice instead of silently going idle.
                    if (result.capReached && isCurrent(gen) &&
                        !control.cancelled
                    ) {
                        _state.value =
                            State.Error(VoiceSessionLimit.STOPPED_TEXT)
                    }
                }
            } catch (e: CancellationException) {
                if (isCurrent(gen)) _state.value = State.Idle
                throw e
            } catch (e: Throwable) {
                if ((isCurrent(gen) || control.detachedFinalize) &&
                    !control.cancelled
                ) {
                    val message = "Voice recognition failed: ${e.message ?: "unknown error"}"
                    if (isCurrent(gen)) _state.value = State.Error(message)
                    withContext(Dispatchers.Main) {
                        if (isCurrent(gen) || control.detachedFinalize) {
                            onError(message)
                        }
                    }
                }
            } finally {
                control.finished = true
                if (detachedControl === control) detachedControl = null
                // Identity-guarded cleanup (gate 6): a finished or
                // failed session must never leave a stale control
                // behind for the next session's typing guard to
                // trip over, and must never clear a newer session.
                if (currentControl === control) currentControl = null
                if (sessionJob === job) sessionJob = null
                if (isCurrent(gen) && _state.value !is State.Error) {
                    _state.value = State.Idle
                }
            }
        }
        sessionJob = job
    }

    private fun isCurrent(gen: Int): Boolean = generation.get() == gen

    /** Stops listening; the final text is still delivered via onFinal. */
    fun stop() {
        currentControl?.takeIf { !it.detachedFinalize }?.requestStop()
    }

    /** True while a dictation session (not detached decode) is live. */
    val isSessionLive: Boolean
        get() = currentControl?.let { !it.finished && !it.cancelled } == true

    /**
     * Keyboard hidden / field changed. A merely listening session
     * discards its composing partial; a session the user already
     * stopped finalizes its tail synchronously while that editor
     * is still current, so stop-then-hide never loses words.
     * Segments already auto-committed stay either way.
     */
    fun cancelSession() {
        val control = currentControl
        if (control == null) {
            val detached = detachedControl
            if (detached != null && !detached.finished) return
        }
        if (control != null && control.stopRequested &&
            !control.cancelled && !control.finished
        ) {
            // Stop-then-hide/switch: finalize the visible partial
            // synchronously while that editor is still current, then
            // keep decoding the buffered tail detached. Cancelling
            // here would lose a short utterance whose audio had not
            // produced a visible partial yet. The tail reaches the
            // caller via onFinal and is committed suffix-only, only
            // into the same editor session.
            control.detachedFinalize = true
            detachedControl = control
            control.notifyEnd()
            if (currentControl === control) currentControl = null
            if (_state.value is State.Listening ||
                _state.value is State.Loading
            ) {
                _state.value = State.Idle
            }
            return
        }
        generation.incrementAndGet()
        control?.notifyEnd()
        control?.requestCancel()
        if (currentControl === control) currentControl = null
        sessionJob?.cancel()
        sessionJob = null
        if (_state.value is State.Listening || _state.value is State.Loading) {
            _state.value = State.Idle
        }
    }

    fun showError(message: String) { _state.value = State.Error(message) }

    fun clearError() {
        if (_state.value is State.Error) _state.value = State.Idle
    }

    /** Cleans final text: whitespace only; punctuation/casing are the model's. */
    internal fun normalize(raw: String): String =
        raw.replace(Regex(" *\n *"), "\n").trim()

    private data class SessionResult(
        val tail: String,
        val capReached: Boolean,
    )

    private data class Detected(
        val code: String,
        val audio: FloatArray,
        val endedWithSilence: Boolean,
    )

    /**
     * One continuous dictation session. Returns only the pending tail
     * that was not already delivered as a segment.
     *
     * Gboard-like flow (v1.5.1): partial text is composing text in
     * the field, a segment auto-commits on a silence endpoint (about
     * one second of quiet with stable text, sooner on model
     * end-of-turn) and listening continues for the next sentence
     * until stop, hide, field switch, or the ten-minute cap (with a
     * plain warning one minute before). Each segment gets a fresh
     * native session after its finish pass, so a later paragraph
     * replace can never rewrite or duplicate text already committed
     * into the field; the recorder keeps buffering during the finish
     * pass so the next sentence is not clipped.
     *
     * Language is chosen per utterance, never locked for the
     * session: bundle and multi-language packs re-run language ID
     * on every segment (short utterances detect on their silence
     * or stop, on however much audio was spoken), loading a
     * different pack when the spoken language switched.
     */
    private suspend fun CoroutineScope.runSession(
        context: Context,
        request: Request,
        control: SessionControl,
        onPartial: (String) -> Unit,
        onSegment: (String) -> Unit,
    ): SessionResult {
        val helpersDir = VoiceModelStore.helpersDir(context)
        val vadPath = File(helpersDir, "silero_vad.onnx").absolutePath
        val lidPath = File(helpersDir, "tinylid.bin").absolutePath
        val paraPath = File(helpersDir, "tinypar.tpar").absolutePath

        var models = 0L
        var loadedPackId: String? = null
        var loadedCodes: List<String> = emptyList()
        var session = 0L
        var lid = 0L
        var recorder: AudioRecord? = null
        var labelId = request.labelId
        var notice: String? = null
        var warned = false
        var capReached = false
        var totalSamples = 0L

        fun publishState(text: String) {
            if (isCurrent(control.generation) && !control.cancelled &&
                !control.detachedFinalize
            ) {
                _state.value = State.Listening(labelId, text, notice)
            }
        }

        // Wall-clock session deadline (gate round 2): ten minutes
        // of open microphone, however much audio was read. Stalls
        // in language ID or a finish pass cannot stretch it.
        var sessionStartedElapsedMs = 0L
        fun elapsedMs(): Long =
            if (sessionStartedElapsedMs == 0L) {
                0L
            } else {
                SystemClock.elapsedRealtime() - sessionStartedElapsedMs
            }

        /** Ten-minute limit: warn once at nine, stop at ten. */
        fun checkLimit(): Boolean {
            if (VoiceSessionLimit.shouldWarnElapsed(elapsedMs(), warned)) {
                warned = true
                notice = VoiceSessionLimit.WARNING_TEXT
                publishState("")
            }
            if (VoiceSessionLimit.shouldStopElapsed(elapsedMs())) {
                if (!capReached) {
                    capReached = true
                    // Stop the recorder promptly so the cap cannot
                    // overshoot while a detect/finish pass runs;
                    // buffered audio still drains into the tail.
                    control.requestStop()
                }
                return true
            }
            return false
        }

        try {
            ensureActive()
            check(!control.cancelled) { throw CancellationException() }
            if (control.stopRequested) return SessionResult("", false)
            recorder = createRecorder()
            control.recorder = recorder
            sessionStartedElapsedMs = SystemClock.elapsedRealtime()
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "Microphone could not be opened"
            }
            if (control.cancelled) throw CancellationException()
            // Marker for emulator journey proof (no audio/text content).
            Log.i("FunctionKeyboardVoice", "dictation listening pack=$labelId")
            publishState("")

            val buffer = ShortArray(VoiceRecorderBuffer.CHUNK_SAMPLES)
            val tracker = VoiceSegmentTracker()
            val endpoint = VoiceSilenceEndpoint()
            var committed = emptyList<TinyAsrEvents.Word>()
            var segmentSamples = 0L

            // Dedicated reader thread (gate round 2): drains the
            // recorder into a bounded queue continuously, so pack
            // switches, finish passes and language ID can stall the
            // dictation loop for seconds without the recorder buffer
            // overrunning and clipping the next sentence.
            val chunkQueue = VoiceChunkQueue(VoiceRecorderBuffer.QUEUE_CHUNKS)
            val readerError = AtomicReference<String?>(null)
            val readerDone = AtomicBoolean(false)
            val readerThread = Thread({
                var zeroReads = 0
                try {
                    while (!control.cancelled) {
                        // Wall-clock cap enforced here too, so a
                        // long native detect/finish stall in the
                        // dictation loop cannot keep the microphone
                        // open past ten minutes or hide the warning.
                        if (VoiceSessionLimit.shouldWarnElapsed(
                                elapsedMs(), warned,
                            )
                        ) {
                            warned = true
                            notice = VoiceSessionLimit.WARNING_TEXT
                            publishState("")
                        }
                        if (VoiceSessionLimit.shouldStopElapsed(elapsedMs()) &&
                            !control.stopRequested
                        ) {
                            control.requestStop()
                        }
                        val chunk = ShortArray(VoiceRecorderBuffer.CHUNK_SAMPLES)
                        val read = recorder!!.read(chunk, 0, chunk.size)
                        val outcome = VoiceMicRead.classify(
                            read = read,
                            stopRequested = control.stopRequested,
                            cancelled = control.cancelled,
                            zeroReads = zeroReads,
                            maxZeroReads = MAX_ZERO_READS,
                        )
                        zeroReads = outcome.zeroReads
                        when (outcome.kind) {
                            VoiceMicRead.Kind.SAMPLES -> {
                                if (outcome.samples > 0) {
                                    chunkQueue.offer(
                                        chunk.copyOf(outcome.samples),
                                    )
                                }
                            }
                            VoiceMicRead.Kind.ERROR -> {
                                readerError.set(outcome.errorMessage)
                                break
                            }
                            VoiceMicRead.Kind.STOPPED,
                            VoiceMicRead.Kind.CANCELLED -> break
                        }
                    }
                } catch (e: Throwable) {
                    if (!control.stopRequested && !control.cancelled) {
                        readerError.set("Microphone read failed: ${e.message}")
                    }
                } finally {
                    readerDone.set(true)
                }
            }, "FunctionKeyboardVoiceReader").apply {
                isDaemon = true
                start()
            }

            /**
             * Next chunk from the reader queue into [buffer].
             * Returns samples read, or 0 when stopping/cancelled and
             * the queue has drained: audio already buffered when the
             * user tapped stop is always consumed into the tail,
             * never dropped. Polls briefly so the wall-clock cap and
             * stop/cancel are honoured promptly even in silence.
             */
            fun readChunk(): Int {
                while (true) {
                    checkLimit()
                    val chunk = chunkQueue.poll(100)
                    if (chunk != null) {
                        chunk.copyInto(buffer)
                        totalSamples += chunk.size
                        return chunk.size
                    }
                    readerError.get()?.let { throw IllegalStateException(it) }
                    if (control.cancelled) return 0
                    if ((control.stopRequested || capReached) &&
                        (readerDone.get() || chunkQueue.isEmpty())
                    ) {
                        // One last non-blocking drain attempt: the
                        // reader may have queued a final chunk
                        // between the poll and the stop check.
                        val last = chunkQueue.poll(0)
                        if (last != null) {
                            last.copyInto(buffer)
                            totalSamples += last.size
                            return last.size
                        }
                        if (readerDone.get()) return 0
                        // Recorder stopped but reader not finished:
                        // wait for its final chunk (bounded, so a
                        // wedged reader cannot hang the session).
                        val waitDeadline =
                            SystemClock.elapsedRealtime() + 2_000
                        while (!readerDone.get() &&
                            SystemClock.elapsedRealtime() < waitDeadline
                        ) {
                            val waited = chunkQueue.poll(100)
                            if (waited != null) {
                                waited.copyInto(buffer)
                                totalSamples += waited.size
                                return waited.size
                            }
                        }
                        val lastChunk = chunkQueue.poll(0)
                        if (lastChunk != null) {
                            lastChunk.copyInto(buffer)
                            totalSamples += lastChunk.size
                            return lastChunk.size
                        }
                        return 0
                    }
                    if (readerDone.get() && chunkQueue.isEmpty() &&
                        !control.stopRequested
                    ) {
                        throw IllegalStateException(
                            readerError.get() ?: "Microphone stopped responding",
                        )
                    }
                }
            }

            /** True while buffered audio still waits to be consumed. */
            fun hasBufferedAudio(): Boolean = !chunkQueue.isEmpty()

            suspend fun publish(partialWords: List<TinyAsrEvents.Word>) {
                val text = normalize(
                    TinyAsrEvents.joinWords(committed + partialWords),
                ).removeSuffix("...").trim()
                val composing = tracker.onPartial(text) ?: return
                if (isCurrent(control.generation) && !control.cancelled &&
                    !control.detachedFinalize
                ) {
                    publishState(composing)
                    withContext(Dispatchers.Main) {
                        if (isCurrent(control.generation) &&
                            !control.cancelled && !control.detachedFinalize
                        ) {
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
             * Buffers one utterance and detects its language.
             * Detection runs on the normal three-second buffer, on
             * the silence ending a short utterance, on a stop tap
             * with however much audio was spoken, or at the buffer
             * cap; a finished utterance accepts the best guess
             * instead of losing its words. Silence before speech
             * is rolled, not buffered forever, so pausing between
             * sentences keeps listening. Returns null when nothing
             * was spoken (stop, first-segment silence timeout, or
             * the ten-minute cap with no speech).
             */
            suspend fun detectLanguage(
                candidates: List<String>,
                fallbackCode: String,
                firstSegment: Boolean,
            ): Detected? {
                lid = TinyAsrNative.lidLoad(lidPath, vadPath)
                check(lid != 0L) {
                    "language detection could not start (${TinyAsrNative.lastError()}). " +
                        "Delete the voice pack in Settings > Voice input and download again"
                }
                try {
                    val buffered = ArrayDeque<FloatArray>()
                    var bufferedSamples = 0
                    // Adaptive onset (gate round 2): quiet speech
                    // in a quiet room is speech, not silence to roll
                    // away. See VoiceSpeechOnset.
                    val onset = VoiceSpeechOnset()
                    var silenceChunks = 0
                    var nextDetectAt = VoiceLidBuffer.NORMAL_BUFFER_SAMPLES
                    while (isActive && !control.cancelled) {
                        if (checkLimit() && !onset.speechSeen &&
                            !hasBufferedAudio()
                        ) {
                            return null
                        }
                        if (firstSegment && !onset.speechSeen &&
                            tracker.deliveredSegments == 0 &&
                            totalSamples > SILENCE_TIMEOUT_SAMPLES &&
                            !control.stopRequested
                        ) {
                            return null
                        }
                        // Always drain the reader queue, even after
                        // stop: buffered audio is the short
                        // utterance the user just finished.
                        val read = readChunk()
                        if (read > 0) {
                            buffered.addLast(
                                FloatArray(read) { buffer[it] / 32768f },
                            )
                            bufferedSamples += read
                            val rms = VoiceSilenceEndpoint.rms(buffer, read)
                            if (onset.feed(rms)) {
                                silenceChunks = 0
                            } else if (onset.speechSeen) {
                                silenceChunks++
                            }
                            // Roll pre-speech silence only: keep a
                            // three-second pre-roll while waiting, and
                            // never roll speech-like audio.
                            while (!onset.speechSeen &&
                                bufferedSamples >
                                VoiceSpeechOnset.PRE_ROLL_SAMPLES &&
                                buffered.size > 1
                            ) {
                                bufferedSamples -= buffered.removeFirst().size
                            }
                        }
                        if (!VoiceLidBuffer.shouldDetect(
                                bufferedSamples, onset.speechSeen, silenceChunks,
                                control.stopRequested, nextDetectAt,
                            )
                        ) {
                            if (control.stopRequested) return null
                            continue
                        }
                        val finalAttempt = VoiceLidBuffer.isFinalAttempt(
                            bufferedSamples, onset.speechSeen, silenceChunks,
                            control.stopRequested,
                        ) || capReached
                        val audio = flatten(
                            buffered.toList(), bufferedSamples,
                        )
                        val result = LidResult.parse(
                            TinyAsrNative.lidDetect(
                                lid, audio, candidates.joinToString(","),
                            ),
                        )
                        val trusted = LidResult.trusted(result, candidates)
                        if (trusted != null) {
                            return Detected(
                                trusted, audio,
                                endedWithSilence = onset.speechSeen &&
                                    silenceChunks >=
                                    VoiceLidBuffer.SILENCE_CHUNKS,
                            )
                        }
                        if (!finalAttempt) {
                            publishState(tracker.currentPartial)
                            nextDetectAt += SAMPLE_RATE
                            continue
                        }
                        // Finished utterance, unsure language: the
                        // words matter more than the guess. Accept
                        // the best candidate above chance, else the
                        // plain fallback, and log which happened.
                        if (!onset.speechSeen && onset.maxRms < QUIET_ROOM_RMS) {
                            return null
                        }
                        val best = LidResult.bestForShortUtterance(
                            result, candidates,
                        )
                        if (best == null) {
                            Log.w(
                                "FunctionKeyboardVoice",
                                "language unsure, using $fallbackCode",
                            )
                        }
                        return Detected(
                            best ?: fallbackCode, audio,
                            endedWithSilence = onset.speechSeen &&
                                silenceChunks >=
                                VoiceLidBuffer.SILENCE_CHUNKS,
                        )
                    }
                    if (control.cancelled) throw CancellationException()
                    return null
                } finally {
                    TinyAsrNative.lidFree(lid)
                    lid = 0L
                }
            }

            /** Loads one pack (cached) and resolves its catalog codes. */
            fun loadPack(
                model: VoiceLanguageModel,
                updateLabel: Boolean = true,
            ): List<String> {
                if (models != 0L && loadedPackId == model.packId) {
                    return loadedCodes
                }
                if (models != 0L) {
                    TinyAsrNative.freeModels(models)
                    models = 0L
                    loadedPackId = null
                    loadedCodes = emptyList()
                }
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
                loadedCodes = resolution.codes.ifEmpty {
                    throw IllegalStateException(
                        "voice pack does not cover language " +
                            "${model.languageCodes.firstOrNull()}. " +
                            "Delete it in Settings > Voice input and download again",
                    )
                }
                loadedPackId = model.packId
                // Bundle sessions keep the bundle label in the
                // listening bar; the pack loaded for one utterance
                // must not rename the session to that language.
                if (updateLabel) labelId = model.id
                return loadedCodes
            }

            /**
             * Finish pass for the current segment. With [deliver] the
             * segment auto-commits via onSegment and listening
             * continues; without it the text is the session's pending
             * tail for onFinal. The tracker guarantees each segment
             * is delivered exactly once.
             */
            // Segments finished while detached (stop-then-hide)
            // are held for the final tail instead of being
            // committed into whatever field is current now.
            var detachedSegmentText = ""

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
                    if (control.detachedFinalize) {
                        detachedSegmentText =
                            listOf(detachedSegmentText, text)
                                .filter { it.isNotBlank() }
                                .joinToString(" ")
                    } else {
                        withContext(Dispatchers.Main) {
                            if (isCurrent(control.generation) &&
                                !control.cancelled &&
                                !control.detachedFinalize
                            ) {
                                onSegment(text)
                            }
                        }
                    }
                }
                return text
            }

            var segmentIndex = 0
            while (isActive && !control.cancelled) {
                if (checkLimit()) break
                // Choose this utterance's language and pack.
                val model: VoiceLanguageModel
                val language: String
                var bufferedAudio: FloatArray? = null
                var endedWithSilence = false
                when (request) {
                    is Request.Single -> {
                        model = request.model
                        val resolvedCodes = loadPack(model)
                        when (
                            val plan =
                                VoiceUtterancePlanner.singlePlan(resolvedCodes)
                        ) {
                            is VoiceUtterancePlanner.Plan.Direct ->
                                language = plan.code
                            is VoiceUtterancePlanner.Plan.Detect -> {
                                val detected = detectLanguage(
                                    plan.candidates,
                                    fallbackCode = resolvedCodes.first(),
                                    firstSegment = segmentIndex == 0,
                                ) ?: return SessionResult("", capReached)
                                language = detected.code
                                bufferedAudio = detected.audio
                                endedWithSilence = detected.endedWithSilence
                            }
                        }
                    }
                    is Request.Bundle -> {
                        val candidates =
                            VoiceCatalog.featuredBundleAllLanguages
                        val code: String
                        when (
                            val plan = VoiceUtterancePlanner.bundlePlan(
                                segmentIndex,
                                request.preferredLanguage,
                                candidates,
                            )
                        ) {
                            is VoiceUtterancePlanner.Plan.Direct ->
                                code = plan.code
                            is VoiceUtterancePlanner.Plan.Detect -> {
                                val detected = detectLanguage(
                                    plan.candidates,
                                    fallbackCode = request.preferredLanguage
                                        ?.lowercase()
                                        ?.takeIf { it in candidates }
                                        ?: "en",
                                    firstSegment = segmentIndex == 0,
                                ) ?: return SessionResult("", capReached)
                                code = detected.code
                                bufferedAudio = detected.audio
                                endedWithSilence = detected.endedWithSilence
                            }
                        }
                        model = VoiceCatalog.featuredBundlePackFor(code)
                            ?: throw IllegalStateException(
                                "voice pack does not cover language $code",
                            )
                        val resolvedCodes = loadPack(model, updateLabel = false)
                        language = VoiceLanguageResolver.resolve(
                            code, resolvedCodes,
                        ) ?: resolvedCodes.first()
                    }
                }
                ensureActive()
                if (control.cancelled) throw CancellationException()
                publishState(tracker.currentPartial)
                session = TinyAsrNative.sessionNew(models, language)
                check(session != 0L) {
                    "voice session could not start (${TinyAsrNative.lastError()})"
                }
                segmentSamples = 0L
                bufferedAudio?.let { audio ->
                    val parsed = push(audio)
                    committed = parsed.committed
                    publish(parsed.partial)
                    segmentSamples += audio.size
                }
                // A short utterance already ended in silence during
                // detection: commit it now and listen for the next.
                if (endedWithSilence && !control.stopRequested &&
                    !capReached &&
                    (tracker.currentPartial.isNotBlank() ||
                        committed.isNotEmpty())
                ) {
                    finishSegment(deliver = true)
                    segmentIndex++
                    publishState("")
                    continue
                }

                var endpointHit = false
                while (isActive &&
                    (!control.stopRequested || hasBufferedAudio())
                ) {
                    // No speech at all yet: do not hold the mic open.
                    if (tracker.deliveredSegments == 0 &&
                        tracker.currentPartial.isBlank() &&
                        committed.isEmpty() &&
                        totalSamples > SILENCE_TIMEOUT_SAMPLES &&
                        !control.stopRequested
                    ) {
                        break
                    }
                    if (checkLimit() && !hasBufferedAudio()) break
                    val read = readChunk()
                    if (read <= 0) continue
                    segmentSamples += read
                    val parsed = push(
                        FloatArray(read) { buffer[it] / 32768f },
                    )
                    committed = parsed.committed
                    val partialBefore = tracker.currentPartial
                    publish(parsed.partial)
                    val hasText = tracker.currentPartial.isNotBlank() ||
                        committed.isNotEmpty()
                    val hit = endpoint.feed(
                        rms = VoiceSilenceEndpoint.rms(buffer, read),
                        hasText = hasText,
                        textChanged = tracker.currentPartial != partialBefore,
                        endOfTurn = parsed.endOfTurn,
                    )
                    if (hasText && !control.stopRequested &&
                        !capReached && (hit ||
                            segmentSamples > MAX_SEGMENT_SAMPLES)
                    ) {
                        endpointHit = true
                        break
                    }
                }
                if (control.cancelled) throw CancellationException()
                if (endpointHit && !control.stopRequested && !capReached) {
                    finishSegment(deliver = true)
                    segmentIndex++
                    publishState("")
                    continue
                }
                // Stop tap, cap, or silence timeout: commit the
                // pending tail; an already delivered segment
                // returns null from the tracker.
                runCatching { recorder.stop() }
                val tail = if (session != 0L) {
                    finishSegment(deliver = false) ?: ""
                } else {
                    ""
                }
                return SessionResult(
                    listOf(detachedSegmentText, tail)
                        .filter { it.isNotBlank() }
                        .joinToString(" "),
                    capReached,
                )
            }
            if (control.cancelled) throw CancellationException()
            return SessionResult("", capReached)
        } finally {
            runCatching { recorder?.stop() }
            // Reader thread is declared inside the try; stopping
            // the recorder unblocks its read and it exits on its
            // own (daemon), releasing no resources of its own.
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
            VoiceRecorderBuffer.bytesFor(minBuffer, SAMPLE_RATE),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IllegalStateException("Microphone could not be opened")
        }
        return recorder
    }

    private const val SAMPLE_RATE = 16000
    private const val SILENCE_TIMEOUT_SAMPLES = SAMPLE_RATE * 20L
    private const val MAX_SEGMENT_SAMPLES = SAMPLE_RATE * 120L
    private const val MAX_ZERO_READS = 50
    private const val QUIET_ROOM_RMS = 60.0
}

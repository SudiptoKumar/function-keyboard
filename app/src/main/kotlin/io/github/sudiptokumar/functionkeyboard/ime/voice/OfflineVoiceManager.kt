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
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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
        /** Reader must exit after delivering these samples. */
        val exitAfter: Boolean = false,
    )

    /**
     * Final chunks drained after stop before the reader exits
     * (round 5 low: reduced from 10). The reader drains
     * continuously, so at stop only the chunk in flight plus a
     * small recorder tail can still hold pre-stop speech; a
     * longer drain only captures new speech after the stop tap.
     */
    const val MAX_DRAIN_CHUNKS_AFTER_STOP = 3

    /**
     * A chunk that started more than this long after the stop
     * tap is new speech, never tail: it is discarded and the
     * reader exits (round 5 low, timestamp cutoff).
     */
    const val POST_STOP_GRACE_MS = 150L

    /** Samples per millisecond at the 16 kHz recorder rate. */
    const val SAMPLES_PER_MS = 16

    /**
     * Longest plausible capture backlog: the recorder buffer
     * itself (round 8 low). A cumulative estimate lagging the
     * wall clock by more than the buffer cannot be buffered
     * audio; the recorder must have overrun and dropped
     * samples (or started late), so the estimate resyncs
     * forward instead of stamping new speech as pre-stop
     * audio forever.
     */
    const val MAX_CAPTURE_BACKLOG_MS =
        VoiceRecorderBuffer.BUFFER_SECONDS * 1_000L

    /**
     * Estimated capture start of a chunk (round 7 low). The
     * wall clock before read() is not the capture time of a
     * buffered drain chunk: after stop, reads return pre-stop
     * audio instantly, so stamping them "now" trimmed the
     * buffered tail away. Capture time is estimated from the
     * cumulative samples read since the recorder started,
     * clamped so a chunk never starts after the instant its
     * samples finished arriving, and resynced forward when
     * the lag exceeds the recorder buffer (overrun, round 8).
     */
    fun captureStartEstimateMs(
        cumulativeStartMs: Long,
        readReturnedAtMs: Long,
        samplesRead: Int,
    ): Long {
        if (samplesRead <= 0) return cumulativeStartMs
        val latestStartMs = readReturnedAtMs -
            samplesRead / SAMPLES_PER_MS
        val earliestStartMs = latestStartMs - MAX_CAPTURE_BACKLOG_MS
        return minOf(cumulativeStartMs, latestStartMs)
            .coerceAtLeast(earliestStartMs)
    }

    /** Cumulative capture start of the next chunk. */
    fun nextCaptureStartMs(
        captureStartMs: Long,
        samplesRead: Int,
    ): Long =
        if (samplesRead <= 0) {
            captureStartMs
        } else {
            captureStartMs + samplesRead / SAMPLES_PER_MS
        }

    fun classify(
        read: Int,
        stopRequested: Boolean,
        cancelled: Boolean,
        zeroReads: Int,
        maxZeroReads: Int,
        drainChunksAfterStop: Int = 0,
        chunkStartedAtMs: Long = 0L,
        stopRequestedAtMs: Long = 0L,
    ): Outcome {
        // Sample-accurate drain trim (round 6 low): a chunk
        // straddling the stop+grace cutoff keeps only the
        // samples up to the cutoff instant, instead of the whole
        // 100 ms chunk (new speech after the stop tap) or none
        // of it (tail speech before the cutoff). A chunk that
        // starts at or after the cutoff contributes nothing.
        val cutoffMs = stopRequestedAtMs + POST_STOP_GRACE_MS
        val trimmedSamples = if (
            stopRequested && stopRequestedAtMs > 0L && read > 0
        ) {
            val allowedMs = cutoffMs - chunkStartedAtMs
            when {
                allowedMs <= 0L -> 0
                else -> minOf(
                    read.toLong(),
                    allowedMs * SAMPLES_PER_MS,
                ).toInt()
            }
        } else {
            read
        }
        val trimmed = stopRequested &&
            stopRequestedAtMs > 0L && read > 0 &&
            trimmedSamples < read
        return when {
            // Speech that started after the stop tap (past the
            // grace for the chunk in flight) is not the tail the
            // user stopped; deliver none of it.
            trimmed && trimmedSamples == 0 -> Outcome(
                Kind.STOPPED, 0, zeroReads, exitAfter = true,
            )
            cancelled -> Outcome(
                Kind.CANCELLED, 0, zeroReads, exitAfter = true,
            )
            stopRequested && read <= 0 -> Outcome(
                Kind.STOPPED, 0, zeroReads, exitAfter = true,
            )
            read < 0 -> Outcome(
                Kind.ERROR, 0, zeroReads,
                "Microphone read failed (code $read)",
                exitAfter = true,
            )
            read == 0 -> {
                val zeros = zeroReads + 1
                if (zeros > maxZeroReads) {
                    Outcome(
                        Kind.ERROR, 0, zeros,
                        "Microphone stopped responding",
                        exitAfter = true,
                    )
                } else {
                    Outcome(
                        Kind.SAMPLES, 0, zeros,
                        exitAfter = stopRequested &&
                            drainChunksAfterStop >=
                            MAX_DRAIN_CHUNKS_AFTER_STOP,
                    )
                }
            }
            else -> Outcome(
                Kind.SAMPLES, trimmedSamples, 0,
                // Stop during recorder startup / a stop the
                // recorder did not honour (gate round 4 H1):
                // samples already read are delivered (drain),
                // then the reader exits instead of holding the
                // microphone open forever. A trimmed chunk has
                // reached the cutoff, so the reader exits after
                // delivering its pre-cutoff samples.
                exitAfter = trimmed || (stopRequested &&
                    drainChunksAfterStop >=
                    MAX_DRAIN_CHUNKS_AFTER_STOP),
            )
        }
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
    /** Distinguishing EditorInfo identity (gate round 4 H3). */
    val fieldName: String? = null,
    val privateImeOptions: String? = null,
    val viewIdentity: String? = null,
    /** IME action/flags identity (gate round 5 H3). */
    val imeOptions: Int = 0,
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
            inputType == current.inputType &&
            // Second line behind session preservation: a preserved
            // session whose field name / private options / view
            // identity changed is a different field (H3). Absent
            // values never refuse a legitimate commit.
            identityMatches(fieldName, current.fieldName) &&
            identityMatches(
                privateImeOptions, current.privateImeOptions,
            ) &&
            // IME options distinguish same-looking fields
            // (Send vs Next); orientation/extract flags masked.
            VoiceImeOptionsIdentity.matches(
                imeOptions, current.imeOptions,
            )
            // viewIdentity never gates a commit: rotation
            // recreates the view and legitimately changes it,
            // and it collides across conversations (round 7).

    private fun identityMatches(a: String?, b: String?): Boolean =
        a.isNullOrEmpty() || b.isNullOrEmpty() || a == b
}

/**
 * Offline dictation engine (TinyASR, GPL-3.0-or-later).
 *
 * Audio is captured only while a dictation session is running,
 * processed entirely on the phone, and never stored or sent anywhere.
 * Sessions are serialized: a new session waits for the previous one to
 * release the microphone, and every state write / callback is
 * generation-guarded so a cancelled session can never overwrite or
 * deliver into a newer one. The one exception is a session the
 * watchdog abandoned as wedged in native code: the next session
 * starts on a fresh engine without joining it, while its recorder
 * ownership and its download/delete claim stay registered until
 * its reader/job actually finish. Cancelling stops the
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

    // ANR fix v1.5.3 + gate round 10 H1: model load / LID /
    // inference runs on a dedicated background-priority thread
    // per session, never the main thread and never the shared
    // Default pool typing uses. A session thread (not one
    // shared executor) means a native call wedged forever leaks
    // only its own daemon thread: the watchdog abandons that
    // session, replaces the engine (the session mutex below),
    // and the next tap starts on a fresh thread with a fresh
    // mutex instead of queueing behind the wedge in Loading
    // forever. The watchdog itself touches none of the wedged
    // session's native handles or recorder release (it only
    // stops the recorder, round 11); if the wedged thread ever
    // returns, its own finally frees its handles then.
    private class VoiceEngine {
        val sessionMutex = Mutex()
    }

    @Volatile private var engine = VoiceEngine()
    private val engineLock = Object()

    /** Every in-flight native call, for the watchdog (H1/M1). */
    private val nativeCalls = VoiceNativeCallTracker()

    private fun newVoiceDispatcher() =
        Executors.newSingleThreadExecutor { runnable ->
            Thread({
                runCatching {
                    Process.setThreadPriority(
                        Process.THREAD_PRIORITY_BACKGROUND,
                    )
                }
                runnable.run()
            }, "FunctionKeyboardVoice").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY + 1
            }
        }.asCoroutineDispatcher()

    /**
     * Atomic generation/current/detached/active registry (gate
     * round 4 Gate6 low): every mutation under one re-entrant
     * lock, so start/cancel/finish races cannot lose a detached
     * tail or clear a newer session.
     */
    private val sessions = VoiceSessionRegistry<SessionControl>()

    /** Unreleased recorder ownership (gate round 4 M5). */
    private val recorderOwnership = VoiceRecorderOwnership()

    private class SessionControl(
        val generation: Int,
        val onCancelled: () -> Unit = {},
        val onFinalize: () -> Unit = {},
        /**
         * Packs (plus shared helpers) this session may decode
         * with, for scoped download/delete waiting (M4).
         */
        val packIds: Set<String> = emptySet(),
    ) {
        @Volatile var stopRequested = false

        /** When stop was first requested, for the drain cutoff. */
        @Volatile var stopRequestedAtMs = 0L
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

        /**
         * A native call wedged past its watchdog limit and the
         * session was abandoned (gate round 10 H1): joins skip
         * it, its late completion delivers nothing, and its
         * engine/mutex were replaced for the next session. It
         * still counts for scoped download/delete waits until
         * its job actually completes (round 11), because the
         * wedged call may still be using its model files.
         */
        @Volatile var wedged = false

        /** Engine whose mutex this session holds, once acquired. */
        @Volatile var engine: VoiceEngine? = null

        /** Recorder ownership, for watchdog force-release. */
        @Volatile var recorderOwner:
            VoiceRecorderOwnership.Owner? = null

        fun requestStop() {
            if (!stopRequested) {
                stopRequestedAtMs = SystemClock.elapsedRealtime()
            }
            stopRequested = true
            // Unblock a recorder.read() parked in native code.
            runCatching { recorder?.stop() }
        }

        fun requestCancel(stopRecorder: Boolean = true) {
            cancelled = true
            if (!stopRequested) {
                stopRequestedAtMs = SystemClock.elapsedRealtime()
            }
            stopRequested = true
            // The watchdog passes stopRecorder = false so its
            // recovery bookkeeping and error delivery complete
            // before it stops the recorder itself (round 11).
            if (stopRecorder) {
                runCatching { recorder?.stop() }
            }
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

        /**
         * The caller already committed/discarded the visible
         * partial itself (gate round 10 ANR): suppress the
         * synchronous end callback. Callers inside the IME
         * update-state scope must use this, because the
         * callback re-enters updateStateBlocking and deadlocks
         * the main thread against the scope it is already in.
         */
        fun markEndNotified() {
            cancelNotified = true
        }
    }

    private val currentControl: SessionControl?
        get() = sessions.current
    private val sessionJob: Job?
        get() = sessions.currentJob

    /**
     * Sessions decoding a stopped tail detached after hide/switch,
     * typing after stop, or a superseding start (gate round 3,
     * typing round 11). A detached job is not cancelled by a
     * later start, cancel, download or delete: that is exactly
     * the short-utterance loss this state exists to prevent.
     * New sessions queue behind detached jobs, so the microphone
     * only opens after each detached tail has been delivered,
     * except a tail the watchdog abandoned as wedged, which is
     * skipped so the next tap is not stuck behind it.
     */
    /** True while a detached tail is still decoding/delivering. */
    val isDetachedFinalizePending: Boolean
        get() = sessions.detachedControls().any { !it.finished }

    /** True while a detached tail using any of [packIds] decodes. */
    fun isDetachedFinalizePendingFor(packIds: Set<String>): Boolean =
        sessions.detachedControls().any {
            !it.finished && it.packIds.any { pack -> pack in packIds }
        }

    /** True while any dictation (live, queued or detached) runs. */
    val isVoiceBusy: Boolean
        get() = currentControl?.let {
            !it.finished && !it.cancelled
        } == true || isDetachedFinalizePending

    /**
     * True while dictation using any of [packIds] runs (M4),
     * including a watchdog-wedged session still counted for
     * the scoped download/delete wait (round 11).
     */
    fun isVoiceBusyFor(packIds: Set<String>): Boolean =
        sessions.activeControls().any {
            ((!it.finished && !it.cancelled) || it.wedged) &&
                it.packIds.any { pack -> pack in packIds }
        }

    private fun registerDetached(control: SessionControl, job: Job?) {
        sessions.registerDetached(control, job)
    }

    private fun detachedEntrySnapshot():
        List<Pair<SessionControl, Job>> = sessions.detachedEntries()

    /**
     * Waits until no session using any of [packIds] remains
     * (gate round 4 M4). Download/delete file work for claimed
     * packs runs only after this returns, so their model files
     * do not change under a decoding tail; unrelated dictation
     * is neither waited for nor cancelled, and cannot starve
     * the claimed work by starting again and again. New
     * dictation for packs actually downloading/deleting is
     * refused by the busy scope, so the waited set only
     * shrinks. A watchdog-wedged session counts until its job
     * actually completes (round 11): abandoning it for the
     * next tap must not let file work run under a native call
     * that may still be decoding with those files. The timeout
     * safeguard below bounds a job that never completes, and
     * then the caller aborts its file work instead.
     */
    suspend fun awaitVoiceIdleFor(
        packIds: Set<String>,
        timeoutMs: Long = AWAIT_VOICE_IDLE_TIMEOUT_MS,
    ) {
        // Timeout safeguard (round 5): a wedged/leaked session
        // throws a plain error and the caller aborts its file
        // work and releases its claim, instead of hanging
        // forever or touching files under a live tail. The
        // default sits past the ten-minute cap plus decode.
        VoiceScopedAwait.awaitIdle(
            timeoutMs = timeoutMs,
            isIdle = {
                // Controls, not only jobs: a session installed
                // but whose job is not created yet still counts,
                // closing the claim/start race (M4).
                sessions.controlsUsing(packIds) { it.packIds }
                    .none { !it.finished || it.wedged }
            },
            jobs = {
                sessions.jobsUsing(packIds) { it.packIds }
            },
        )
    }

    /**
     * Cancels the current session only when it uses any of
     * [packIds] (gate round 4 M4): deleting a pack must never
     * cancel dictation in an unrelated language. A stopped tail
     * still finalizes detached and is waited for, never cancelled.
     */
    fun cancelSessionIfUsing(packIds: Set<String>) {
        val control = currentControl ?: return
        if (control.packIds.any { it in packIds }) {
            cancelSession()
        }
    }

    /**
     * Editor anchor proof for session preservation (gate round 4
     * H3), registered by the IME controller for its session and
     * checked by the IME service against a reopened editor's
     * extracted text. Cleared when that session finishes.
     */
    private val anchorProofSlot = VoiceAnchorProofSlot()

    private fun activeAnchorProofOwners(): Set<Int> =
        // Finished filter on every owner, current included
        // (round 6 low).
        VoiceAnchorOwners.activeGenerations(
            controls = sessions.activeControls(),
            current = currentControl,
            generationOf = { it.generation },
            finishedOf = { it.finished },
        )

    fun setEditorAnchorProof(sessionId: Int, proof: VoiceAnchorProof) {
        // Atomic set with active recheck (round 5 low): a proof
        // from a session that just finished is refused, never
        // read back for a later field. Active set computed
        // before the slot lock: no lock-ordering deadlock with
        // the session registry.
        anchorProofSlot.set(
            sessionId, proof,
            ownerActive = sessionId in activeAnchorProofOwners(),
        )
    }

    fun editorAnchorProof(): VoiceAnchorProof? =
        anchorProofSlot.get(activeAnchorProofOwners())

    private fun clearAnchorProofIfOwned(sessionId: Int) {
        anchorProofSlot.clearIfOwned(sessionId)
    }

    fun hasMicPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** What one dictation session listens with. */
    private sealed interface Request {
        val labelId: String
        val packIds: Set<String>

        data class Single(
            val model: VoiceLanguageModel,
            val preferredCode: String? = null,
        ) : Request {
            override val labelId: String get() = model.id
            override val packIds: Set<String> get() = setOf(model.packId)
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
            override val packIds: Set<String>
                get() = VoiceCatalog.featuredBundlePackIds.toSet()
        }
    }

    /**
     * Starts continuous dictation and returns its session id.
     * Partial text arrives via [onPartial] as composing text for
     * the field, each finished segment via [onSegment] while
     * listening continues, and the pending tail via [onFinal]
     * when the session ends. [onCancelled] fires when the session
     * is cancelled so the caller can discard composing text;
     * [onFinalize] fires instead when stop was already requested
     * before a hide, switch or superseding start, so the stopped
     * tail is committed, not lost. [onStarted] fires on the main
     * thread only when the microphone is about to open, after any
     * detached tail has been delivered: callers install typing /
     * cursor guards and capture the cursor there, never at tap
     * time, so a queued session cannot clobber the detached
     * delivery or capture a stale cursor.
     */
    fun start(
        context: Context,
        model: VoiceLanguageModel,
        preferredLanguage: String? = null,
        onPartial: (String) -> Unit = {},
        onSegment: (String) -> Unit = {},
        onFinal: (String) -> Unit,
        onCancelled: () -> Unit = {},
        onError: (String) -> Unit,
        onFinalize: () -> Unit = {},
        onStarted: () -> Unit = {},
    ): Int = startInternal(
        context, Request.Single(model, preferredLanguage),
        onPartial, onSegment, onFinal, onCancelled, onError,
        onFinalize, onStarted,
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
        onStarted: () -> Unit = {},
    ): Int = startInternal(
        context, Request.Bundle(preferredLanguage),
        onPartial, onSegment, onFinal, onCancelled, onError,
        onFinalize, onStarted,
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
        onStarted: () -> Unit,
    ): Int {
        val appContext = context.applicationContext
        // Validation before supersede (gate round 4 low): a start
        // that will fail must never cancel a live session, finalize
        // or discard a detached tail, or steal the generation.
        val helpersInstalled =
            VoiceModelStore.helpersInstalled(appContext)
        // Busy scope (M4, round 8 split): this request's packs,
        // plus the shared helpers only when they are actually
        // missing/downloading. The registry answers busy only
        // for packs actually downloading or deleting, never for
        // an installed pack inside a bundle exclusion claim, so
        // installed English dictation runs while the bundle
        // downloads its missing packs.
        val busyKeys = request.packIds + if (helpersInstalled) {
            emptySet()
        } else {
            setOf(VoiceDownloadRegistry.HELPERS_KEY)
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
        val failure = VoiceStartValidation.validate(
            hasMicPermission = hasMicPermission(appContext),
            packBusy = VoiceDownloadManager.isBusy(busyKeys),
            installed = missing == null,
        )
        if (failure != VoiceStartValidation.Failure.NONE) {
            val (stateMessage, errorMessage) = when (failure) {
                VoiceStartValidation.Failure.NO_MIC_PERMISSION ->
                    "Microphone permission is off" to
                        "Microphone permission is off. Turn on " +
                        "Offline voice in Settings > Voice input."
                VoiceStartValidation.Failure.PACK_BUSY ->
                    "Voice language is downloading" to
                        "Voice language is downloading. Try again " +
                        "when the download finishes."
                else ->
                    "Voice language not downloaded" to
                        "${missing?.englishName} voice is not " +
                        "downloaded yet. Open Settings > Voice " +
                        "input to download it."
            }
            if (isVoiceBusy) {
                // A live/detached session owns dictation: refuse
                // this start without touching it (return -1).
                Log.w(
                    "FunctionKeyboardVoice",
                    "start refused, voice busy: $stateMessage",
                )
                return -1
            }
            val gen = sessions.withLock { sessions.nextGeneration() }
            _state.value = State.Error(stateMessage)
            onError(errorMessage)
            return gen
        }
        // Supersede + install atomically (Gate6 low): generation,
        // current control and detached registration move together.
        lateinit var control: SessionControl
        var gen = 0
        var refusedBusy = false
        val joinJobs = sessions.withLock {
            // Recheck the busy scope inside the install lock
            // (M4): a download/delete that started on these
            // packs after validation refuses this start before
            // it supersedes anything; a start installed first
            // is visible to the scoped voice wait from install
            // onwards.
            if (VoiceDownloadManager.isBusy(busyKeys)) {
                refusedBusy = true
                return@withLock emptyList<Pair<SessionControl, Job>>()
            }
            gen = sessions.nextGeneration()
            val previousControl = currentControl
            val previousJob = sessionJob
            // Every detached tail is joined, never cancelled (gate
            // round 3 H-A), unless the watchdog abandoned it as
            // wedged (round 10 H1): joining a wedged native call
            // would hang this session in Loading forever.
            val joins = detachedEntrySnapshot()
                .filter { !it.first.wedged }
                .toMutableList()
            if (previousControl != null && previousJob != null &&
                !previousControl.wedged &&
                joins.none { it.second === previousJob }
            ) {
                joins.add(previousControl to previousJob)
            }
            if (previousControl != null &&
                !previousControl.cancelled && !previousControl.finished
            ) {
                if (previousControl.detachedFinalize ||
                    previousControl.stopRequested
                ) {
                    // A stopped tail finalizes and keeps decoding
                    // detached; the new session queues behind it.
                    previousControl.detachedFinalize = true
                    registerDetached(previousControl, previousJob)
                    previousControl.notifyEnd()
                } else {
                    // A merely listening superseded session
                    // discards its composing partial and is
                    // cancelled.
                    previousControl.notifyEnd()
                    previousControl.requestCancel()
                    previousJob?.cancel()
                }
            }
            control = SessionControl(
                gen, onCancelled, onFinalize,
                packIds = request.packIds +
                    VoiceDownloadRegistry.HELPERS_KEY,
            )
            sessions.installCurrent(control)
            joins
        }
        if (refusedBusy) {
            Log.w(
                "FunctionKeyboardVoice",
                "start refused, pack claimed after validation",
            )
            showError("Voice language is downloading")
            return -1
        }
        _state.value = State.Loading(request.labelId)
        lateinit var job: Job
        val dispatcher = newVoiceDispatcher()
        job = CoroutineScope(SupervisorJob() + dispatcher)
            .launch(start = CoroutineStart.LAZY) {
            try {
                // Serialize behind detached tails and any superseded
                // session: never two recorders / two loaded models,
                // and the mic opens only after detached delivery.
                // Abandonable (round 10 H1): a tail the watchdog
                // declared wedged is skipped, never joined forever.
                for ((joinControl, joinJob) in joinJobs) {
                    while (!joinJob.isCompleted &&
                        !joinControl.wedged
                    ) {
                        currentCoroutineContext().ensureActive()
                        kotlinx.coroutines.delay(100)
                    }
                }
                currentCoroutineContext().ensureActive()
                // Engine mutex with retry (round 10 H1): if the
                // session holding the mutex wedges in native code,
                // the watchdog replaces the engine; this queued
                // session then acquires the fresh mutex instead of
                // waiting on the wedged one forever.
                var sessionResult: SessionResult? = null
                while (sessionResult == null) {
                    currentCoroutineContext().ensureActive()
                    if (control.cancelled) {
                        throw CancellationException()
                    }
                    val currentEngine = engine
                    val acquired = withTimeoutOrNull(250) {
                        currentEngine.sessionMutex.lock()
                        true
                    } ?: false
                    if (!acquired) continue
                    control.engine = currentEngine
                    try {
                        // Wedged-reader ownership (M5): never open
                        // a second recorder while the previous one
                        // is unreleased; stop/cancel abort.
                        awaitRecorderOwnership(control)
                        if (isCurrent(gen) && !control.cancelled &&
                            !control.stopRequested
                        ) {
                            withContext(Dispatchers.Main) {
                                if (isCurrent(gen) &&
                                    !control.cancelled &&
                                    !control.stopRequested
                                ) {
                                    onStarted()
                                }
                            }
                        }
                        sessionResult = runSession(
                            appContext, request, control,
                            onPartial, onSegment,
                        )
                    } finally {
                        currentEngine.sessionMutex.unlock()
                    }
                }
                val result = sessionResult!!
                // A detached-finalizing session still delivers its
                // decoded tail even though a newer session may have
                // taken over the generation; the caller commits it
                // only into the same editor session, revision-only.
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
                    // Plain end notice (salvage error, ten-minute
                    // cap, dropped audio): shown only when no newer
                    // session owns the bar; otherwise logged, never
                    // overwriting the new session (identity guard).
                    val noticeError = result.error
                        ?: if (result.capReached) {
                            VoiceSessionLimit.STOPPED_TEXT
                        } else if (result.droppedChunks > 0) {
                            DROPPED_AUDIO_TEXT
                        } else {
                            null
                        }
                    if (noticeError != null && !control.cancelled) {
                        if (isCurrent(gen)) {
                            _state.value = State.Error(noticeError)
                        } else {
                            Log.w(
                                "FunctionKeyboardVoice",
                                "end notice for superseded session: " +
                                    noticeError,
                            )
                        }
                        if (result.error != null) {
                            withContext(Dispatchers.Main) {
                                onError(result.error)
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                // Never wipe a watchdog Error with Idle.
                if (isCurrent(gen) && _state.value !is State.Error) {
                    _state.value = State.Idle
                }
                throw e
            } catch (e: VoiceRecorderWedgedException) {
                // Plain error, no prefix (round 5): the user can
                // simply tap voice again once the mic releases.
                val message = e.message ?: VoiceRecorderWait.WEDGED_TEXT
                if (isCurrent(gen) && !control.cancelled) {
                    _state.value = State.Error(message)
                    withContext(Dispatchers.Main) { onError(message) }
                }
            } catch (e: Throwable) {
                if ((isCurrent(gen) || control.detachedFinalize) &&
                    !control.cancelled
                ) {
                    val message = "Voice recognition failed: ${e.message ?: "unknown error"}"
                    if (isCurrent(gen)) _state.value = State.Error(message)
                    withContext(Dispatchers.Main) { onError(message) }
                }
            } finally {
                control.finished = true
                // Identity-guarded cleanup: a finished or failed
                // session must never clear a newer session. For
                // a watchdog-wedged session this late cleanup is
                // what finally removes it from the download/
                // delete wait set; it overwrites no newer state.
                sessions.finish(control, job)
                clearAnchorProofIfOwned(gen)
                if (isCurrent(gen) && _state.value !is State.Error) {
                    _state.value = State.Idle
                }
                dispatcher.close()
            }
        }
        sessions.setCurrentJob(control, job)
        job.start()
        // Watchdog (gate round 10 H1/M1): the long native calls
        // register in nativeCalls, so load, language-ID load /
        // detect, session new/push/finish and frees are covered
        // in any state (cheap getters are not tracked). It runs
        // while the session is
        // unfinished, even superseded: a wedged superseded
        // session must not block the session queued behind it.
        // Separate dispatcher so it fires even if the voice
        // thread is stuck in native code.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            while (!control.finished) {
                kotlinx.coroutines.delay(1_000)
                val stalled = nativeCalls.stalled(
                    gen, SystemClock.elapsedRealtime(),
                ) ?: continue
                recoverWedgedSession(control, job, stalled.kind, onError)
                break
            }
        }
        return gen
    }

    /**
     * Abandons a session whose native call wedged past its
     * limit (gate round 10 H1/M1, recorder order round 11).
     * The claim is atomic with start/finish: state is
     * overwritten only when this session still owns the bar,
     * the generation advances so the wedged job's late
     * completion delivers and overwrites nothing, and the
     * session retires from current/detached while staying
     * counted for scoped download/delete waits until its job
     * actually completes. All recovery bookkeeping (engine
     * replacement, anchor proof, plain error) completes
     * before the recorder is touched, so a recorder stop that
     * blocks cannot delay recovery. The watchdog only stops
     * the recorder, never releases it: the reader thread may
     * be parked in read(), and releasing under it is a native
     * use-after-release race. Ownership stays registered; the
     * next session's bounded ownership wait releases the
     * recorder once the reader is dead, or fails plainly
     * while it lives. The wedged thread's native handles are
     * freed only by its own finally, if it ever returns.
     */
    private suspend fun recoverWedgedSession(
        control: SessionControl,
        job: Job,
        kind: VoiceNativeCallTracker.Kind,
        onError: (String) -> Unit,
    ) {
        val message = "Voice took too long. Tap the mic to try again."
        var recoveryGeneration = -1
        var wasCurrent = false
        val claimed = sessions.withLock {
            if (!VoiceWatchdogRecovery.shouldRecover(
                    control.finished, control.wedged,
                )
            ) {
                return@withLock false
            }
            control.wedged = true
            control.finished = true
            wasCurrent = isCurrent(control.generation) &&
                currentControl === control
            if (wasCurrent) {
                // Dead generation: late completion is inert, and
                // the error below is delivered only while this
                // generation is still the newest.
                recoveryGeneration = sessions.nextGeneration()
                _state.value = State.Error(message)
            }
            sessions.retireWedged(control, job)
            true
        }
        if (!claimed) return
        // Recovery first (round 11): flags and job cancel do
        // not touch the recorder, the engine mutex is replaced
        // so the next tap starts fresh, and the plain error
        // reaches the caller while no newer session owns the
        // bar. Only then is the recorder stopped (stop-only,
        // never released under a possibly-reading reader).
        // Gate 4 final: the stop lives in finally, so no
        // post-claim failure (above all a throwing onError
        // callback) can leave the mic recording indefinitely;
        // the callback itself is also runCatching-guarded.
        try {
            Log.e(
                "FunctionKeyboardVoice",
                "voice watchdog recovered wedged session " +
                    "gen=${control.generation} kind=$kind " +
                    "wasCurrent=$wasCurrent",
            )
            control.requestCancel(stopRecorder = false)
            job.cancel()
            synchronized(engineLock) {
                if (engine === control.engine) {
                    engine = VoiceEngine()
                }
            }
            clearAnchorProofIfOwned(control.generation)
            if (wasCurrent) {
                withContext(Dispatchers.Main) {
                    if (VoiceWatchdogRecovery.shouldDeliverError(
                            sessions.generation, recoveryGeneration,
                        )
                    ) {
                        runCatching { onError(message) }
                    }
                }
            }
        } finally {
            runCatching { control.recorder?.stop() }
        }
    }

    /**
     * Waits for a wedged previous reader/recorder to release
     * before this session may open the microphone (M5). The
     * session mutex is held throughout, so no other session can
     * start a recorder meanwhile; stop/cancel abort the wait and
     * the session then returns without opening the mic.
     */
    private suspend fun awaitRecorderOwnership(control: SessionControl) {
        // Bounded wait, plain error, recoverable (round 5): a
        // wedged reader fails this start plainly instead of
        // hanging it; ownership stays registered and a later
        // start recovers once the reader dies. Stop/cancel
        // abort the wait and the session returns mic-closed.
        when (
            VoiceRecorderWait.await(
                ownership = recorderOwnership,
                isAborted = {
                    control.cancelled || control.stopRequested
                },
            )
        ) {
            VoiceRecorderWait.Result.READY,
            VoiceRecorderWait.Result.ABORTED -> Unit
            VoiceRecorderWait.Result.TIMED_OUT -> {
                Log.e(
                    "FunctionKeyboardVoice",
                    "recorder ownership wedged; refusing start",
                )
                throw VoiceRecorderWedgedException(
                    VoiceRecorderWait.WEDGED_TEXT,
                )
            }
        }
    }

    private fun isCurrent(gen: Int): Boolean =
        sessions.generation == gen

    /** True when [sessionId] is still the newest session. */
    fun isCurrentSession(sessionId: Int): Boolean =
        sessionId > 0 && isCurrent(sessionId)

    /** Stops listening; the final text is still delivered via onFinal. */
    fun stop() {
        currentControl?.takeIf { !it.detachedFinalize }?.requestStop()
    }

    /**
     * Keyboard hidden / field changed. A merely listening or
     * queued session discards its composing partial; a session
     * the user already stopped finalizes its tail synchronously
     * while that editor is still current, then decodes detached.
     * Detached tails are never cancelled here, however often this
     * is called (finish-input, window-hidden, reopen).
     */
    fun cancelSession(notifyEnd: Boolean = true) {
        // Atomic with start/finish (Gate6 low); notifyEnd
        // callbacks re-enter this lock on the same thread.
        // notifyEnd=false (gate round 10 ANR): the caller
        // already committed/discarded the visible partial
        // inside the IME update-state scope; the synchronous
        // callback would re-enter updateStateBlocking and
        // deadlock the main thread.
        sessions.withLock {
            val control = currentControl ?: return@withLock
            Log.i(
                "FunctionKeyboardVoice",
                "dictation cancelled gen=${control.generation}",
            )
            if (control.stopRequested && !control.cancelled &&
                !control.finished
            ) {
                control.detachedFinalize = true
                registerDetached(control, sessionJob)
                if (notifyEnd) {
                    control.notifyEnd()
                } else {
                    control.markEndNotified()
                }
                sessions.clearCurrentIfSame(control)
                if (_state.value is State.Listening ||
                    _state.value is State.Loading
                ) {
                    _state.value = State.Idle
                }
                return@withLock
            }
            sessions.nextGeneration()
            if (notifyEnd) {
                control.notifyEnd()
            } else {
                control.markEndNotified()
            }
            control.requestCancel()
            val job = sessionJob
            sessions.clearCurrentIfSame(control)
            job?.cancel()
            if (_state.value is State.Listening ||
                _state.value is State.Loading
            ) {
                _state.value = State.Idle
            }
        }
    }

    /**
     * Rotation whose field identity could not be proven (gate
     * round 5 H3): finalize the visible partial synchronously
     * while the old editor is still current and decode the tail
     * detached, instead of discarding the partial. The tail
     * lands only if the editor session is later proven the
     * same; otherwise it drops with a plain notice, never into
     * a possibly wrong field.
     */
    fun finalizeSessionForEditorChange() {
        sessions.withLock {
            val control = currentControl ?: return@withLock
            if (control.finished || control.cancelled) {
                return@withLock
            }
            control.requestStop()
            control.detachedFinalize = true
            registerDetached(control, sessionJob)
            control.notifyEnd()
            sessions.clearCurrentIfSame(control)
            if (_state.value is State.Listening ||
                _state.value is State.Loading
            ) {
                _state.value = State.Idle
            }
        }
    }

    /** Cancels only when [sessionId] is still the current session. */
    fun cancelSessionIfCurrent(
        sessionId: Int,
        notifyEnd: Boolean = true,
    ) {
        val acted = sessions.withLock {
            if (isCurrentSession(sessionId) &&
                currentControl?.generation == sessionId
            ) {
                cancelSession(notifyEnd)
                true
            } else {
                false
            }
        }
        if (!acted) {
            Log.w(
                "FunctionKeyboardVoice",
                "cancel for superseded session $sessionId ignored",
            )
        }
    }

    /**
     * Plain error, identity-guarded: never overwrites a live or
     * queued session's listening bar. Shows the error in the bar
     * when it is free and returns
     * false when a live session owns the bar, so the caller can
     * still give the plain notice another way (toast) instead
     * of dropping it silently (round 6 H1).
     */
    fun showError(message: String): Boolean {
        if (_state.value is State.Listening ||
            _state.value is State.Loading
        ) {
            Log.w(
                "FunctionKeyboardVoice",
                "error suppressed over live session: $message",
            )
            return false
        }
        _state.value = State.Error(message)
        return true
    }

    /**
     * Shows [message] only when [sessionId] owns the bar.
     * Returns false for a superseded/detached session so the
     * caller can still give the plain notice as a toast
     * instead of dropping the error silently (round 7 low).
     */
    fun showErrorIfCurrent(
        sessionId: Int,
        message: String,
    ): Boolean {
        if (isCurrentSession(sessionId)) {
            _state.value = State.Error(message)
            return true
        }
        Log.w(
            "FunctionKeyboardVoice",
            "error for superseded session $sessionId: $message",
        )
        return false
    }

    /**
     * A commit failure ends its own session with a plain error;
     * a detached failure must never cancel or overwrite the
     * session that replaced it.
     */
    fun failCurrentSession(
        sessionId: Int,
        message: String,
        notifyEnd: Boolean = true,
    ) {
        val acted = sessions.withLock {
            if (isCurrentSession(sessionId) &&
                currentControl?.generation == sessionId
            ) {
                cancelSession(notifyEnd)
                _state.value = State.Error(message)
                true
            } else {
                false
            }
        }
        if (!acted) {
            Log.w(
                "FunctionKeyboardVoice",
                "failure for superseded session $sessionId: $message",
            )
        }
    }

    fun clearError() {
        if (_state.value is State.Error) _state.value = State.Idle
    }

    /** Cleans final text: whitespace only; punctuation/casing are the model's. */
    internal fun normalize(raw: String): String =
        raw.replace(Regex(" *\n *"), "\n").trim()

    private data class SessionResult(
        val tail: String,
        val capReached: Boolean,
        val droppedChunks: Int = 0,
        val error: String? = null,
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

        var models = 0L
        var loadedPackId: String? = null
        var loadedCodes: List<String> = emptyList()
        var session = 0L
        var lid = 0L
        var recorder: AudioRecord? = null
        val readerThread = AtomicReference<Thread?>(null)
        var labelId = request.labelId
        var notice: String? = null
        var warned = false
        var capReached = false
        var totalSamples = 0L
        var lastStatePartial = ""
        var pendingErrorNotice: String? = null
        var droppedChunksAtEnd = 0
        // Error-salvage state (gate round 4 M1): audio buffered
        // for language ID / a segment, kept outside the segment
        // loop so a failure with no native session can still
        // decode it with the fallback pack / best-guess language.
        val salvage = VoiceSalvageState()
        var recorderOwner: VoiceRecorderOwnership.Owner? = null
        val readerStopRequested = AtomicBoolean(false)

        /**
         * Publishes listening state. A notice (cap warning, dropped
         * audio) never wipes the partial from state (gate round 3
         * low): [preservePartial] keeps the last partial in sync
         * under the notice.
         */
        fun publishState(text: String, preservePartial: Boolean = false) {
            val shown = if (preservePartial && text.isBlank()) {
                lastStatePartial
            } else {
                text
            }
            if (!preservePartial || text.isNotBlank()) {
                lastStatePartial = text
            }
            if (isCurrent(control.generation) && !control.cancelled &&
                !control.detachedFinalize
            ) {
                _state.value = State.Listening(labelId, shown, notice)
            }
        }

        fun result(tail: String, error: String? = pendingErrorNotice) =
            SessionResult(
                tail, capReached, droppedChunksAtEnd, error,
            )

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
                publishState("", preservePartial = true)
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

        // Every native call registers with the watchdog
        // (gate round 10 H1): no TinyASR entry point can
        // wedge this session invisibly.
        fun <T> nativeCall(
            kind: VoiceNativeCallTracker.Kind,
            block: () -> T,
        ): T {
            val token = nativeCalls.begin(
                control.generation, kind,
                SystemClock.elapsedRealtime(),
            )
            try {
                return block()
            } finally {
                nativeCalls.end(token)
            }
        }


        try {
            ensureActive()
            check(!control.cancelled) { throw CancellationException() }
            if (control.stopRequested) return result("")
            // Recorder ownership (M5): claim before creating, so
            // a wedged previous reader blocks this microphone
            // instead of two recorders racing.
            awaitRecorderOwnership(control)
            if (control.cancelled) throw CancellationException()
            if (control.stopRequested) return result("")
            // Verified-hash cache for this session only (gate
            // fix): pack switches re-hash each file once, not on
            // every utterance.
            val verifiedCache = VoiceVerifiedCache()

            fun loadPackInternal(
                model: VoiceLanguageModel,
                updateLabel: Boolean,
            ): List<String> {
                // Verify the new pack + used helpers BEFORE freeing
                // the current model (gate fix): a failed verify
                // must leave the working model loaded, not kill the
                // session with nothing to fall back to. Re-hash
                // before native parsing (v1.5.4): marker trust
                // alone is not enough.
                VoiceModelStore.verifyPackOrThrow(
                    context, model, verifiedCache,
                )
                VoiceModelStore.verifyHelpersOrThrow(
                    context, verifiedCache,
                )
                if (models != 0L) {
                    nativeCall(VoiceNativeCallTracker.Kind.FREE) {
                        TinyAsrNative.freeModels(models)
                    }
                    models = 0L
                    loadedPackId = null
                    loadedCodes = emptyList()
                }
                val packDir = VoiceModelStore.modelDir(context, model)
                val asrPath = File(packDir, model.file.installedName).absolutePath
                // v1.5.3 ANR fix: paragraph model not loaded. It ran an
                // extra model pass over every segment for formatting
                // only; listening must stay light. Punctuation and
                // casing still come from the ASR pack itself.
                models = nativeCall(VoiceNativeCallTracker.Kind.LOAD) {
                    TinyAsrNative.loadModels(asrPath, vadPath, null)
                }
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
                val modelLanguages = nativeCall(VoiceNativeCallTracker.Kind.LOAD) {
                    (0 until TinyAsrNative.langCount(models))
                        .mapNotNull { TinyAsrNative.lang(models, it) }
                }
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

            /** Loads one pack (cached) and resolves its catalog codes. */
            fun loadPack(
                model: VoiceLanguageModel,
                updateLabel: Boolean = true,
            ): List<String> {
                if (models != 0L && loadedPackId == model.packId) {
                    return loadedCodes
                }
                // Async switch with visible loading state; the
                // load itself is on the voice thread, never main.
                if (isCurrent(control.generation) &&
                    !control.cancelled && !control.detachedFinalize
                ) {
                    _state.value = State.Loading(labelId)
                }
                return loadPackInternal(model, updateLabel)
            }

            // Pre-load before the microphone opens (v1.5.3 ANR
            // fix): the old order opened the mic first, queued
            // seconds of audio while the pack loaded, then decoded
            // the backlog flat-out with no yield, saturating the
            // phone. Now the first pack (and language ID, when the
            // first utterance needs it) loads while the bar shows
            // Loading, and listening starts in real time.
            val preloadModel = when (request) {
                is Request.Single -> request.model
                is Request.Bundle -> VoiceCatalog.featuredBundlePackFor(
                    request.preferredLanguage?.lowercase()
                        ?.takeIf {
                            it in VoiceCatalog.featuredBundleAllLanguages
                        } ?: "en",
                )
            }
            if (preloadModel != null && !control.stopRequested) {
                loadPack(
                    preloadModel,
                    updateLabel = request is Request.Single,
                )
            }
            val needsLidFirst = when (request) {
                is Request.Single ->
                    request.preferredCode == null &&
                        request.model.languageCodes.size > 1 &&
                        request.model.packId !in
                        VoiceCatalog.featuredBundlePackIds
                is Request.Bundle ->
                    request.preferredLanguage?.lowercase() !in
                        VoiceCatalog.featuredBundleAllLanguages
            }
            if (needsLidFirst && lid == 0L && !control.stopRequested) {
                lid = runCatching {
                    nativeCall(VoiceNativeCallTracker.Kind.LID_LOAD) {
                        TinyAsrNative.lidLoad(lidPath, vadPath)
                    }
                }.getOrDefault(0L)
            }
            if (control.cancelled) throw CancellationException()
            if (control.stopRequested) return result("")
            val owner = VoiceRecorderOwnership.Owner(
                isReaderAlive = { readerThread.get()?.isAlive == true },
                releaseRecorder = { recorder?.release() },
            )
            check(recorderOwnership.claim(owner)) {
                "Microphone is still releasing"
            }
            recorderOwner = owner
            control.recorderOwner = owner
            recorder = createRecorder()
            control.recorder = recorder
            sessionStartedElapsedMs = SystemClock.elapsedRealtime()
            recorder.startRecording()
            // Stop/cancel during recorder startup (gate round 4
            // H1): requestStop could not stop a recorder that did
            // not exist yet, so recheck after startRecording and
            // stop the just-opened microphone immediately. The
            // reader below drains what was captured, then exits.
            if (control.cancelled) {
                runCatching { recorder.stop() }
                throw CancellationException()
            }
            if (control.stopRequested) {
                runCatching { recorder.stop() }
            } else {
                check(
                    recorder.recordingState ==
                        AudioRecord.RECORDSTATE_RECORDING,
                ) {
                    "Microphone could not be opened"
                }
            }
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
            val activeRecorder = recorder!!
            readerThread.set(Thread({
                runCatching {
                    Process.setThreadPriority(
                        Process.THREAD_PRIORITY_BACKGROUND,
                    )
                }
                var zeroReads = 0
                var drainChunksAfterStop = 0
                // Cumulative capture-time estimate (round 7 low):
                // buffered drain chunks carry pre-stop audio, so
                // their capture start comes from samples read,
                // never from the wall clock at drain time.
                var nextCaptureStartMs = sessionStartedElapsedMs
                try {
                    while (true) {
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
                            publishState("", preservePartial = true)
                        }
                        if (VoiceSessionLimit.shouldStopElapsed(elapsedMs()) &&
                            !control.stopRequested
                        ) {
                            control.requestStop()
                        }
                        val chunk = ShortArray(VoiceRecorderBuffer.CHUNK_SAMPLES)
                        val read = activeRecorder.read(chunk, 0, chunk.size)
                        val chunkStartedAtMs =
                            VoiceMicRead.captureStartEstimateMs(
                                cumulativeStartMs = nextCaptureStartMs,
                                readReturnedAtMs =
                                    SystemClock.elapsedRealtime(),
                                samplesRead = read,
                            )
                        nextCaptureStartMs =
                            VoiceMicRead.nextCaptureStartMs(
                                chunkStartedAtMs, read,
                            )
                        val stopping = control.stopRequested ||
                            readerStopRequested.get()
                        if (stopping) drainChunksAfterStop++
                        val outcome = VoiceMicRead.classify(
                            read = read,
                            stopRequested = stopping,
                            cancelled = control.cancelled,
                            zeroReads = zeroReads,
                            maxZeroReads = MAX_ZERO_READS,
                            drainChunksAfterStop = drainChunksAfterStop,
                            chunkStartedAtMs = chunkStartedAtMs,
                            stopRequestedAtMs =
                                control.stopRequestedAtMs,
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
                            }
                            VoiceMicRead.Kind.STOPPED,
                            VoiceMicRead.Kind.CANCELLED -> Unit
                        }
                        // Exit after drain (H1): a stop the
                        // recorder did not honour can never keep
                        // this reader (and microphone) alive.
                        if (outcome.exitAfter) break
                    }
                } catch (e: Throwable) {
                    if (!control.stopRequested && !control.cancelled &&
                        !readerStopRequested.get()
                    ) {
                        readerError.set("Microphone read failed: ${e.message}")
                    }
                } finally {
                    readerDone.set(true)
                }
            }, "FunctionKeyboardVoiceReader").apply {
                isDaemon = true
                start()
            })

            /**
             * Next chunk from the reader queue into [buffer].
             * Returns samples read, or 0 when stopping/cancelled and
             * the queue has drained: audio already buffered when the
             * user tapped stop is always consumed into the tail,
             * never dropped. Polls briefly so the wall-clock cap and
             * stop/cancel are honoured promptly even in silence.
             */
            var reportedDroppedChunks = 0

            /**
             * Queue drops are surfaced, never silent (gate round 3):
             * logged, shown as a bar notice under the partial, and
             * reported again as a plain end notice via the result.
             */
            fun reportDroppedChunks() {
                val dropped = chunkQueue.droppedChunks
                droppedChunksAtEnd = dropped
                if (dropped <= reportedDroppedChunks) return
                reportedDroppedChunks = dropped
                Log.w(
                    "FunctionKeyboardVoice",
                    "voice chunk queue dropped $dropped chunks",
                )
                if (notice == null) {
                    notice = DROP_NOTICE_TEXT
                    publishState("", preservePartial = true)
                }
            }

            fun readChunk(): Int {
                while (true) {
                    checkLimit()
                    reportDroppedChunks()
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

            // Partial throttle (v1.5.3): tracker updates every
            // chunk, but the main thread (composing text, bar
            // recomposition) is touched at most about 3x/second.
            var lastPartialPublishMs = 0L
            var pendingComposing: String? = null

            suspend fun deliverPartial(composing: String) {
                lastPartialPublishMs = SystemClock.elapsedRealtime()
                pendingComposing = null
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

            /** Sends the newest throttled partial now, if any. */
            suspend fun flushPartial() {
                pendingComposing?.let { deliverPartial(it) }
            }

            suspend fun publish(partialWords: List<TinyAsrEvents.Word>) {
                val text = normalize(
                    TinyAsrEvents.joinWords(committed + partialWords),
                ).removeSuffix("...").trim()
                val composing = tracker.onPartial(text) ?: return
                pendingComposing = composing
                if (VoiceInferencePacing.shouldPublishPartial(
                        SystemClock.elapsedRealtime(),
                        lastPartialPublishMs,
                        force = false,
                    )
                ) {
                    deliverPartial(composing)
                }
            }

            // Push perf counters for logcat proof (no audio or
            // text content): count, average and worst native push.
            var perfPushCount = 0L
            var perfPushTotalMs = 0L
            var perfPushMaxMs = 0L
            var perfLastLogMs = 0L

            fun push(samples: FloatArray): TinyAsrEvents.Parsed {
                // Bounded slices (v1.5.3): buffered audio after
                // language ID or a pack switch can be seconds
                // long; one giant native call monopolised a core.
                var parsed: TinyAsrEvents.Parsed? = null
                var offset = 0
                val sliceSizes = VoiceInferencePacing
                    .pushSliceSizes(samples.size)
                for ((sliceIndex, sliceSize) in
                    sliceSizes.withIndex()) {
                    val slice = if (offset == 0 &&
                        sliceSize == samples.size
                    ) {
                        samples
                    } else {
                        samples.copyOfRange(offset, offset + sliceSize)
                    }
                    offset += sliceSize
                    val pushStartedMs =
                        SystemClock.elapsedRealtime()
                    val json = try {
                        nativeCall(VoiceNativeCallTracker.Kind.PUSH) {
                            TinyAsrNative.sessionPush(session, slice)
                        }
                    } finally {
                        val durationMs =
                            SystemClock.elapsedRealtime() -
                                pushStartedMs
                        perfPushCount++
                        perfPushTotalMs += durationMs
                        if (durationMs > perfPushMaxMs) {
                            perfPushMaxMs = durationMs
                        }
                        if (SystemClock.elapsedRealtime() -
                            perfLastLogMs >= 5_000
                        ) {
                            perfLastLogMs =
                                SystemClock.elapsedRealtime()
                            Log.i(
                                "FunctionKeyboardVoice",
                                "voice perf pushes=$perfPushCount " +
                                    "avgMs=" +
                                    (perfPushTotalMs /
                                        perfPushCount.coerceAtLeast(1)) +
                                    " maxMs=$perfPushMaxMs " +
                                    "nativeThreads=" +
                                    VoiceInferencePacing.NATIVE_THREADS,
                            )
                        }
                        // Yield only when caught up (round 10
                        // M2): no queued chunks and no slices of
                        // this buffered utterance remaining.
                        val caughtUp =
                            sliceIndex == sliceSizes.lastIndex &&
                                chunkQueue.isEmpty()
                        val yieldMs = VoiceInferencePacing
                            .yieldAfterPushMs(durationMs, caughtUp)
                        if (yieldMs > 0 && !control.stopRequested &&
                            !control.cancelled
                        ) {
                            runCatching { Thread.sleep(yieldMs) }
                        }
                    }
                    val current = TinyAsrEvents.apply(
                        json ?: throw IllegalStateException(
                            "voice recognition stopped " +
                                "(${TinyAsrNative.lastError()})",
                        ),
                        parsed?.committed ?: committed,
                    )
                    parsed = current
                }
                return parsed ?: TinyAsrEvents.apply("[]", committed)
            }

            /**
             * Buffers one utterance and detects its language.
             * Detection attempts run by elapsed audio after onset
             * (gate round 3), on the silence ending a short
             * utterance, on a stop tap with however much audio was
             * spoken, or at the buffer cap; a finished utterance
             * accepts the best guess instead of losing its words.
             * Silence before speech is rolled, not buffered forever,
             * so pausing between sentences keeps listening, and
             * speech-like audio is never rolled. A language-ID
             * failure decodes the buffered/queued audio with the
             * fallback language and reports a plain end notice,
             * instead of discarding the utterance. Returns null
             * when nothing was spoken.
             */
            suspend fun detectLanguage(
                candidates: List<String>,
                fallbackCode: String,
                firstSegment: Boolean,
            ): Detected? {
                salvage.fallbackCode = fallbackCode
                // LID handle cached for the session (ANR fix):
                // loading/freeing it per utterance was repeated
                // heavy native work. Freed once in finally.
                if (lid == 0L) {
                    lid = runCatching {
                        nativeCall(VoiceNativeCallTracker.Kind.LID_LOAD) {
                        TinyAsrNative.lidLoad(lidPath, vadPath)
                    }
                    }.getOrDefault(0L)
                }
                if (lid == 0L) {
                    // Decode queued audio with the fallback language
                    // rather than losing the utterance to a helper
                    // failure; the plain notice rides the result.
                    Log.w(
                        "FunctionKeyboardVoice",
                        "language detection unavailable, using " +
                            fallbackCode,
                    )
                    if (pendingErrorNotice == null) {
                        pendingErrorNotice =
                            "Language detection failed. Voice used " +
                                "the selected language."
                    }
                    return Detected(
                        fallbackCode, FloatArray(0),
                        endedWithSilence = false,
                    )
                }
                val buffered = ArrayDeque<FloatArray>()
                var bufferedSamples = 0
                try {
                    val onset = VoiceSpeechOnset()
                    var silenceChunks = 0
                    var elapsedSamples = 0L
                    var nextDetectAtElapsed = Long.MAX_VALUE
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
                            elapsedSamples += read
                            buffered.addLast(
                                FloatArray(read) { buffer[it] / 32768f },
                            )
                            bufferedSamples += read
                            val rms = VoiceSilenceEndpoint.rms(buffer, read)
                            val wasSpeechSeen = onset.speechSeen
                            if (onset.feed(rms)) {
                                silenceChunks = 0
                                if (!wasSpeechSeen) {
                                    nextDetectAtElapsed = elapsedSamples +
                                        VoiceLidBuffer
                                            .FIRST_ATTEMPT_AFTER_ONSET_SAMPLES
                                }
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
                                bufferedSamples, onset.speechSeen,
                                silenceChunks, control.stopRequested,
                                elapsedSamples, nextDetectAtElapsed,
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
                        val result = runCatching {
                            LidResult.parse(
                                nativeCall(VoiceNativeCallTracker.Kind.DETECT) {
                                    TinyAsrNative.lidDetect(
                                        lid, audio,
                                        candidates.joinToString(","),
                                    )
                                },
                            )
                        }.getOrElse { error ->
                            Log.w(
                                "FunctionKeyboardVoice",
                                "language detection failed, using " +
                                    fallbackCode,
                                error,
                            )
                            if (pendingErrorNotice == null) {
                                pendingErrorNotice =
                                    "Language detection failed. Voice " +
                                        "used the selected language."
                            }
                            return Detected(
                                fallbackCode, audio,
                                endedWithSilence = onset.speechSeen &&
                                    silenceChunks >=
                                    VoiceLidBuffer.SILENCE_CHUNKS,
                            )
                        }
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
                            nextDetectAtElapsed =
                                VoiceLidBuffer.nextAttemptAt(elapsedSamples)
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
                } catch (e: Throwable) {
                    // Keep the buffered utterance for error
                    // salvage (M1) instead of losing it with the
                    // failure that interrupted detection.
                    if (e !is CancellationException &&
                        bufferedSamples > 0
                    ) {
                        salvage.bufferedAudio = flatten(
                            buffered.toList(), bufferedSamples,
                        )
                    }
                    throw e
                }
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
                flushPartial()
                val finishJson = nativeCall(VoiceNativeCallTracker.Kind.FINISH) {
                    TinyAsrNative.sessionFinish(session)
                }
                    ?: throw IllegalStateException(
                        "voice recognition stopped (${TinyAsrNative.lastError()})",
                    )
                val finished = TinyAsrEvents.apply(finishJson, committed)
                committed = finished.committed
                val finalText = normalize(TinyAsrEvents.joinWords(committed))
                nativeCall(VoiceNativeCallTracker.Kind.FREE) {
                    TinyAsrNative.sessionFree(session)
                }
                session = 0L
                committed = emptyList()
                segmentSamples = 0L
                endpoint.reset()
                val text = if (deliver) {
                    tracker.onEndpoint(finalText)
                } else {
                    tracker.onStop(finalText)
                }
                if (deliver && notice == DROP_NOTICE_TEXT) {
                    notice = null
                }
                if (deliver && text != null) {
                    // Delivered (or held detached) exactly once:
                    // a later error must never re-decode this
                    // segment's audio into a duplicate (round 5).
                    salvage.clearAfterDelivery()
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

            /**
             * Error salvage decode (gate round 4 M1): decode
             * buffered/queued audio from scratch with candidate
             * languages in order (detected, LID best guess,
             * fallback pack), so a failure before/without a native
             * session never discards the utterance. Returns the
             * decoded tail, or null when every candidate fails.
             */
            suspend fun salvageDecode(
                audio: FloatArray,
                candidateCodes: List<String>,
            ): String? {
                if (audio.isEmpty()) return null
                for (code in candidateCodes.distinct()) {
                    val model = when (request) {
                        is Request.Single -> request.model
                        is Request.Bundle ->
                            VoiceCatalog.featuredBundlePackFor(code)
                                ?: continue
                    }
                    val text = runCatching {
                        val resolved = loadPack(
                            model, updateLabel = false,
                        )
                        val language = VoiceLanguageResolver.resolve(
                            code, resolved,
                        ) ?: resolved.first()
                        if (session != 0L) {
                            nativeCall(VoiceNativeCallTracker.Kind.FREE) {
                                TinyAsrNative.sessionFree(session)
                            }
                            session = 0L
                        }
                        session = nativeCall(VoiceNativeCallTracker.Kind.SESSION_NEW) {
                            TinyAsrNative.sessionNew(models, language)
                        }
                        check(session != 0L) {
                            "voice session could not start"
                        }
                        tracker.beginSegment()
                        committed = emptyList()
                        val parsed = push(audio)
                        committed = parsed.committed
                        finishSegment(deliver = false)
                    }.getOrNull()
                    if (!text.isNullOrBlank()) {
                        salvage.clearAfterDelivery()
                        return text
                    }
                    if (session != 0L) {
                        runCatching {
                            nativeCall(VoiceNativeCallTracker.Kind.FREE) {
                                TinyAsrNative.sessionFree(session)
                            }
                        }
                        session = 0L
                    }
                }
                return null
            }

            var segmentIndex = 0
            var lastSpokenLanguage: String? = null
            try {
                while (isActive && !control.cancelled) {
                    if (checkLimit()) break
                    // Choose this utterance's language and pack.
                    val model: VoiceLanguageModel
                    val language: String
                    var bufferedAudio: FloatArray? = null
                    var endedWithSilence = false
                    salvage.clearAfterDelivery()
                    when (request) {
                        is Request.Single -> {
                            model = request.model
                            val resolvedCodes = loadPack(model)
                            when (
                                val plan =
                                    VoiceUtterancePlanner.singlePlan(
                                        resolvedCodes, model.packId,
                                        request.preferredCode,
                                    )
                            ) {
                                is VoiceUtterancePlanner.Plan.Direct -> {
                                    language = plan.code
                                    salvage.detectedCode = plan.code
                                    salvage.fallbackCode = plan.code
                                }
                                is VoiceUtterancePlanner.Plan.Detect -> {
                                    val detected = detectLanguage(
                                        plan.candidates,
                                        fallbackCode = resolvedCodes.first(),
                                        firstSegment = segmentIndex == 0,
                                    ) ?: return result(detachedSegmentText)
                                    language = detected.code
                                    bufferedAudio = detected.audio
                                    salvage.bufferedAudio = detected.audio
                                    salvage.detectedCode = detected.code
                                    // Preserve the detect fallback
                                    // for error salvage (round 6 low).
                                    salvage.fallbackCode =
                                        resolvedCodes.first()
                                    endedWithSilence = detected.endedWithSilence
                                }
                            }
                        }
                        is Request.Bundle -> {
                            val candidates =
                                VoiceCatalog.featuredBundleAllLanguages
                            val detectFallbackCode =
                                request.preferredLanguage
                                    ?.lowercase()
                                    ?.takeIf { it in candidates }
                                    ?: "en"
                            val code: String
                            when (
                                val plan = VoiceUtterancePlanner.bundlePlan(
                                    segmentIndex,
                                    request.preferredLanguage,
                                    candidates,
                                    lastSpokenLanguage,
                                )
                            ) {
                                is VoiceUtterancePlanner.Plan.Direct -> {
                                    code = plan.code
                                    salvage.detectedCode = plan.code
                                    salvage.fallbackCode = plan.code
                                }
                                is VoiceUtterancePlanner.Plan.Detect -> {
                                    val detected = detectLanguage(
                                        plan.candidates,
                                        fallbackCode = detectFallbackCode,
                                        firstSegment = segmentIndex == 0,
                                    ) ?: return result(detachedSegmentText)
                                    code = detected.code
                                    bufferedAudio = detected.audio
                                    salvage.bufferedAudio = detected.audio
                                    salvage.detectedCode = detected.code
                                    salvage.fallbackCode =
                                        detectFallbackCode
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
                    lastSpokenLanguage = language
                        .substringBefore('-').lowercase()
                    publishState(tracker.currentPartial)
                    session = nativeCall(VoiceNativeCallTracker.Kind.SESSION_NEW) {
                        TinyAsrNative.sessionNew(models, language)
                    }
                    check(session != 0L) {
                        "voice session could not start (${TinyAsrNative.lastError()})"
                    }
                    // Explicit new-segment boundary (H2): this
                    // segment delivers even if it produces no
                    // partial at all.
                    tracker.beginSegment()
                    committed = emptyList()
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
                        !capReached
                    ) {
                        // Finish even with no partial yet (H2): the
                        // finish pass may hold the only words.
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
                    reportDroppedChunks()
                    return result(
                        listOf(detachedSegmentText, tail)
                            .filter { it.isNotBlank() }
                            .joinToString(" "),
                    )
                }
                if (control.cancelled) throw CancellationException()
                reportDroppedChunks()
                return result(
                    listOf(detachedSegmentText, tracker.currentPartial)
                        .filter { it.isNotBlank() }
                        .joinToString(" "),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: VoiceRecorderWedgedException) {
                // No recorder ever opened: nothing to salvage,
                // plain error to the caller (round 5).
                throw e
            } catch (e: Throwable) {
                // Error salvage (gate round 3 + round 4 M1):
                // decode audio still queued, and when no native
                // session exists decode buffered/queued audio
                // with the fallback pack / LID best guess instead
                // of discarding the utterance. The visible
                // partial is the last-resort tail. The caller
                // delivers the tail first; the error is
                // identity-guarded so it never overwrites a newer
                // session.
                Log.w("FunctionKeyboardVoice", "voice session failed", e)
                reportDroppedChunks()
                val visiblePartial = tracker.currentPartial
                val queuedChunks = generateSequence {
                    chunkQueue.poll(0)
                }.toList()
                val queuedAudio = flatten(
                    queuedChunks.map { chunk ->
                        FloatArray(chunk.size) { chunk[it] / 32768f }
                    },
                    queuedChunks.sumOf { it.size },
                )
                var salvaged: String? = null
                val hadNativeSession = session != 0L
                if (hadNativeSession) {
                    if (queuedAudio.isNotEmpty()) {
                        runCatching {
                            val parsed = push(queuedAudio)
                            committed = parsed.committed
                        }
                    }
                    salvaged = runCatching {
                        finishSegment(deliver = false)
                    }.getOrNull()
                }
                // Re-decode only with no native session (M1):
                // with one, buffered+queued is missing the chunks
                // already consumed into it, and the visible
                // partial is the honest tail.
                if (salvaged.isNullOrBlank() && !hadNativeSession) {
                    val buffered = salvage.bufferedAudio
                    val audio = when {
                        buffered == null -> queuedAudio
                        queuedAudio.isEmpty() -> buffered
                        else -> buffered + queuedAudio
                    }
                    val fallbackCode = salvage.fallbackCode
                        ?: when (request) {
                            is Request.Single ->
                                request.model.languageCodes.first()
                            is Request.Bundle ->
                                request.preferredLanguage?.lowercase()
                                    ?.takeIf {
                                        it in VoiceCatalog
                                            .featuredBundleAllLanguages
                                    } ?: "en"
                        }
                    // LID best guess when detection never ran or
                    // failed before naming a language.
                    var lidBest: String? = null
                    if (salvage.detectedCode == null &&
                        audio.isNotEmpty()
                    ) {
                        val candidates = when (request) {
                            is Request.Single ->
                                request.model.languageCodes
                            is Request.Bundle ->
                                VoiceCatalog.featuredBundleAllLanguages
                        }
                        if (candidates.size > 1) {
                            lidBest = runCatching {
                                val handle = nativeCall(VoiceNativeCallTracker.Kind.LID_LOAD) {
                                    TinyAsrNative.lidLoad(
                                        lidPath, vadPath,
                                    )
                                }
                                if (handle == 0L) {
                                    null
                                } else {
                                    try {
                                        LidResult.bestForShortUtterance(
                                            LidResult.parse(
                                                nativeCall(VoiceNativeCallTracker.Kind.DETECT) {
                                                    TinyAsrNative.lidDetect(
                                                        handle, audio,
                                                        candidates
                                                            .joinToString(","),
                                                    )
                                                },
                                            ),
                                            candidates,
                                        )
                                    } finally {
                                        nativeCall(VoiceNativeCallTracker.Kind.FREE) {
                                            TinyAsrNative.lidFree(handle)
                                        }
                                    }
                                }
                            }.getOrNull()
                        }
                    }
                    val plan = VoiceSalvagePlanner.plan(
                        hasNativeSession = hadNativeSession,
                        bufferedSamples = buffered?.size ?: 0,
                        queuedSamples = queuedAudio.size,
                        detectedCode = salvage.detectedCode,
                        fallbackCode = fallbackCode,
                        lidBestGuess = lidBest,
                    )
                    if (plan is VoiceSalvagePlanner.Plan.Decode) {
                        salvaged = salvageDecode(
                            audio, plan.candidateCodes,
                        )
                    }
                }
                val tail = listOf(
                    detachedSegmentText,
                    salvaged?.takeIf { it.isNotBlank() }
                        ?: visiblePartial,
                ).filter { it.isNotBlank() }.joinToString(" ")
                return result(
                    tail,
                    error = "Voice recognition failed: " +
                        (e.message ?: "unknown error"),
                )
            }
        } finally {
            readerStopRequested.set(true)
            runCatching { recorder?.stop() }
            // Join the reader before releasing the recorder (gate
            // round 3): releasing while the reader is parked in or
            // about to enter read() is a native use-after-release
            // race. Wedged reader (gate round 4 M5, stop-only
            // round 11): after the bounded join, stop the
            // recorder again and join once more, but release only
            // if the reader actually died. If it still lives,
            // ownership stays registered unreleased and the next
            // session waits in awaitRecorderOwnership under the
            // session mutex instead of opening a second
            // microphone or releasing under the reader.
            val reader = readerThread.get()
            if (reader != null) {
                runCatching { reader.join(2_000) }
            }
            val owner = recorderOwner
            if (reader?.isAlive == true) {
                Log.e(
                    "FunctionKeyboardVoice",
                    "voice reader wedged; stopping recorder only",
                )
                runCatching { recorder?.stop() }
                runCatching { reader.join(1_000) }
                if (reader.isAlive) {
                    Log.e(
                        "FunctionKeyboardVoice",
                        "voice reader still alive after stop; " +
                            "recorder stays owned, next session " +
                            "waits for it",
                    )
                }
            }
            // No release-while-read (round 11): refused while
            // the reader lives, exactly once after it dies.
            owner?.releaseIfReaderDead()
            if (owner != null) {
                recorderOwnership.clearIfDone(owner)
            }
            if (control.recorder === recorder) control.recorder = null
            if (session != 0L) nativeCall(VoiceNativeCallTracker.Kind.FREE) {
                TinyAsrNative.sessionFree(session)
            }
            if (lid != 0L) nativeCall(VoiceNativeCallTracker.Kind.FREE) {
                TinyAsrNative.lidFree(lid)
            }
            if (models != 0L) nativeCall(VoiceNativeCallTracker.Kind.FREE) {
                TinyAsrNative.freeModels(models)
            }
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
    private const val DROPPED_AUDIO_TEXT =
        "Some voice audio was missed. Please check the text."
    private const val DROP_NOTICE_TEXT =
        "Some voice audio was missed. Keep speaking or tap stop."

    /**
     * Scoped download/delete wait ceiling (round 5): past the
     * ten-minute dictation cap plus final decode, so only a
     * wedged or leaked session ever reaches it.
     */
    private const val AWAIT_VOICE_IDLE_TIMEOUT_MS = 12 * 60_000L
}

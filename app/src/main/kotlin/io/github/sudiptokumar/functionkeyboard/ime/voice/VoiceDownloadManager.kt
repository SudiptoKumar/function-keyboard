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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Per-pack download/delete locks (unit-tested).
 *
 * Gate round 2 root causes: the featured bundle and a single pack
 * used different job keys, so the same pack could download twice at
 * once; delete could run during a download of the same pack (and
 * the reverse), corrupting install state. Every job now claims the
 * unified set of pack ids it touches (plus the shared helpers), and
 * any overlapping download or delete is refused until it finishes.
 *
 * Claim scope split (gate round 8): the claim above is the
 * delete/download exclusion scope. A bundle claim covers every
 * bundle pack plus the helpers, installed or not, so no delete can
 * race its completeness recheck. The dictation-busy scope is
 * narrower: only packs actually downloading (plus the helpers
 * only while they download) refuse a dictation start. An installed
 * English pack therefore stays usable while the bundle downloads
 * the missing Bangla/Hindi packs around it.
 */
internal class VoiceDownloadRegistry {
    /** Exclusion scope: overlapping download/delete refused. */
    private val downloading = mutableSetOf<String>()

    /** Busy scope: dictation for these packs is refused. */
    private val downloadingBusy = mutableSetOf<String>()
    private val deleting = mutableSetOf<String>()

    @Synchronized
    fun tryStartDownload(
        keys: Set<String>,
        busyKeys: Set<String> = keys,
    ): Boolean {
        if (keys.any { it in downloading || it in deleting }) return false
        downloading.addAll(keys)
        // Busy is always a subset of the exclusion claim.
        downloadingBusy.addAll(busyKeys.intersect(keys))
        return true
    }

    @Synchronized
    fun finishDownload(
        keys: Set<String>,
        busyKeys: Set<String> = keys,
    ) {
        downloading.removeAll(keys)
        // Mirror tryStartDownload (gate round 9): busy was
        // only ever added for busyKeys inside the exclusion
        // claim, so only that intersection may be cleared.
        // Clearing all of busyKeys could un-busy a pack whose
        // own download is still running.
        downloadingBusy.removeAll(busyKeys.intersect(keys))
    }

    @Synchronized
    fun tryStartDelete(keys: Set<String>): Boolean {
        if (keys.any { it in downloading || it in deleting }) return false
        deleting.addAll(keys)
        return true
    }

    @Synchronized
    fun finishDelete(keys: Set<String>) {
        deleting.removeAll(keys)
    }

    /**
     * Dictation-busy scope (round 8): only packs actually
     * downloading, or deleting, refuse dictation. A pack merely
     * inside a bundle exclusion claim (installed, not
     * downloading) is not busy.
     */
    @Synchronized
    fun isBusy(keys: Set<String>): Boolean =
        keys.any { it in downloadingBusy || it in deleting }

    /** Exclusion scope: a download/delete claim covers [keys]. */
    @Synchronized
    fun isClaimed(keys: Set<String>): Boolean =
        keys.any { it in downloading || it in deleting }

    companion object {
        const val HELPERS_KEY = "tinyasr-helpers"

        fun keysForSingle(packId: String, helpersNeeded: Boolean): Set<String> =
            if (helpersNeeded) setOf(HELPERS_KEY, packId) else setOf(packId)

        fun keysForBundle(
            packIds: List<String>,
            helpersNeeded: Boolean,
        ): Set<String> =
            packIds.toSet() + if (helpersNeeded) setOf(HELPERS_KEY) else emptySet()
    }
}

/**
 * A finished download selects its language only when the user has
 * not changed the selection since tapping Download (unit-tested):
 * a slow download must never overwrite a newer choice.
 */
internal object VoiceDownloadSelection {
    fun shouldApply(startSelection: String, currentSelection: String): Boolean =
        startSelection == currentSelection
}

/**
 * Download progress throttle (v1.5.4 hang fix, unit-tested).
 * The downloader reports every 64 KB chunk; on fast Wi-Fi that
 * was 100+ StateFlow updates a second, each recomposing the
 * voice list on the main thread. Progress now publishes at most
 * every [MIN_INTERVAL_MS] or when it moves by [MIN_FRACTION],
 * whichever comes first. Verifying, deleting, waiting and
 * completion states are never throttled.
 */
internal object VoiceProgressThrottle {
    const val MIN_INTERVAL_MS = 200L
    const val MIN_FRACTION = 0.01f

    fun shouldPublish(
        lastProgress: Float?,
        lastPublishedMs: Long,
        newProgress: Float,
        nowMs: Long,
    ): Boolean {
        if (lastProgress == null) return true
        if (newProgress >= 1f) return true
        if (kotlin.math.abs(newProgress - lastProgress) >= MIN_FRACTION) {
            return true
        }
        return nowMs - lastPublishedMs >= MIN_INTERVAL_MS
    }
}

/**
 * Application-scope voice download jobs.
 *
 * Jobs live here, not in the settings composition, so rotating the
 * phone or leaving the voice screen does not kill a download;
 * progress state is a StateFlow the screen re-collects after
 * rotation, and partial files resume as before. One entry per UI
 * key (pack id, or the featured bundle id); the registry above
 * locks the underlying packs so bundle/single/delete races refuse
 * instead of corrupting each other.
 */
object VoiceDownloadManager {

    data class Entry(
        val progress: Float,
        val verifying: Boolean,
        /** Delete in progress: visible, cancellable (round 6 M3). */
        val deleting: Boolean = false,
        /** Delete waiting for a detached voice tail to finish. */
        val waiting: Boolean = false,
    )

    // Off Main (v1.5.4 hang fix): download jobs, progress reports
    // and delete work must never queue on the IME main thread.
    // Entries are atomic StateFlow updates, safe from any thread;
    // setSelection writes a preference (suspend, thread-safe).
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val registry = VoiceDownloadRegistry()
    private val jobs = VoiceJobRegistry<String>()

    // Atomic holders (round 6 low): progress, delete entries
    // and revision mutate only through StateFlow.update.
    private val entriesStore =
        VoiceAtomicState<Map<String, Entry>>(emptyMap())
    val entries: StateFlow<Map<String, Entry>> = entriesStore.flow

    /** Bumped whenever install state may have changed. */
    private val revisionStore = VoiceAtomicState(0)
    val revision: StateFlow<Int> = revisionStore.flow

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    /** One-shot user messages (installed / failed) for toasts. */
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events

    fun clearError() {
        _error.value = null
    }

    /**
     * True while any of [keys] is actually downloading or
     * deleting (dictation-busy scope, round 8). A pack inside a
     * bundle exclusion claim but already installed is not busy.
     */
    fun isBusy(keys: Set<String>): Boolean = registry.isBusy(keys)

    fun cancel(uiKey: String) {
        jobs.get(uiKey)?.cancel()
    }

    /**
     * Starts one pack download. Returns false when the pack (or the
     * shared helpers it needs) is already downloading or deleting.
     */
    fun startSingle(
        context: Context,
        model: VoiceLanguageModel,
        wifiOnly: () -> Boolean,
        getSelection: () -> String,
        setSelection: suspend (String) -> Unit,
        selectionId: String = model.id,
    ): Boolean {
        val appContext = context.applicationContext
        val helpersNeeded = !VoiceModelStore.helpersInstalled(appContext)
        val keys = VoiceDownloadRegistry.keysForSingle(
            model.packId, helpersNeeded,
        )
        if (!registry.tryStartDownload(keys)) return false
        val startSelection = getSelection()
        if (OfflineVoiceManager.isVoiceBusyFor(keys)) {
            _events.tryEmit(
                "Download will start after voice finishes",
            )
        }
        launchJob(model.packId, keys) {
            // Never change model files under a live or detached
            // dictation tail using the claimed packs (gate round
            // 3 + round 4 M4): wait only for those sessions.
            // Unrelated dictation neither blocks nor is cancelled,
            // and the claim refuses new dictation for claimed
            // packs, so the waited set only shrinks (no starvation).
            OfflineVoiceManager.awaitVoiceIdleFor(keys)
            if (helpersNeeded) {
                VoiceModelDownloader.downloadFiles(
                    files = VoiceCatalog.helperFiles,
                    targetDir = VoiceModelStore.helpersDir(appContext),
                    shouldContinue = {
                        !wifiOnly() || VoiceModelDownloader.isOnWifi(appContext)
                    },
                ) { progress ->
                    report(model.packId, progress, base = 0f, span = 0.15f)
                }
            }
            VoiceModelDownloader.download(
                model = model,
                targetDir = VoiceModelStore.modelDir(appContext, model),
                shouldContinue = {
                    !wifiOnly() || VoiceModelDownloader.isOnWifi(appContext)
                },
            ) { progress ->
                report(
                    model.packId, progress,
                    base = VoiceSingleProgress.base(helpersNeeded),
                    span = VoiceSingleProgress.span(helpersNeeded),
                )
            }
            if (VoiceDownloadSelection.shouldApply(
                    startSelection, getSelection(),
                )
            ) {
                setSelection(selectionId)
            }
            _events.tryEmit("${model.englishName} voice installed")
            true
        }
        return true
    }

    /** Starts the featured bundle download (missing packs only). */
    fun startBundle(
        context: Context,
        wifiOnly: () -> Boolean,
        getSelection: () -> String,
        setSelection: suspend (String) -> Unit,
    ): Boolean {
        val appContext = context.applicationContext
        val helpersNeeded = !VoiceModelStore.helpersInstalled(appContext)
        // Freeze the missing set at claim time (gate round 5):
        // the job downloads exactly that frozen set and never
        // expands past it. The exclusion claim covers every
        // bundle pack plus the helpers (round 7), installed or
        // not, so a delete in flight refuses this claim and a
        // delete starting later refuses against it; no delete
        // can race the completeness recheck below. The voice
        // wait and dictation-busy scope is narrower (round 8):
        // only the packs actually downloading, plus the helpers
        // only while they download, so dictation with an
        // installed bundle pack is neither waited for nor
        // refused while the missing packs download.
        val bundleModels = VoiceCatalog.featuredBundleModels()
        val installedPackIds = bundleModels
            .filter { VoiceModelStore.isPackInstalled(appContext, it) }
            .map { it.packId }
            .toSet()
        val plan = VoiceBundleFreeze.freeze(
            bundleModels, installedPackIds, helpersNeeded,
        )
        val keys = plan.keys
        if (!registry.tryStartDownload(keys, plan.busyKeys)) {
            return false
        }
        val startSelection = getSelection()
        val uiKey = VoiceCatalog.FEATURED_BUNDLE_ID
        if (OfflineVoiceManager.isVoiceBusyFor(plan.busyKeys)) {
            _events.tryEmit(
                "Download will start after voice finishes",
            )
        }
        launchJob(uiKey, keys, plan.busyKeys) {
            OfflineVoiceManager.awaitVoiceIdleFor(plan.busyKeys)
            // Frozen set only (round 5): no recompute, no
            // expansion past the claim, whatever changed while
            // waiting for voice to finish.
            val missing = plan.models
            val totalBytes = VoiceCatalog.featuredBundleTotalBytes(
                helpersInstalled = !helpersNeeded,
            ).toDouble()
            var doneBytes = plan.installedBytesAtClaim.toDouble()
            fun reportBundle(fraction: Float, currentBytes: Long) {
                setEntry(
                    uiKey,
                    Entry(
                        progress = ((doneBytes + fraction * currentBytes) /
                            totalBytes).toFloat().coerceIn(0f, 1f),
                        verifying = false,
                    ),
                )
            }
            if (helpersNeeded) {
                val helperBytes =
                    VoiceCatalog.helperFiles.sumOf { it.sizeBytes }
                VoiceModelDownloader.downloadFiles(
                    files = VoiceCatalog.helperFiles,
                    targetDir = VoiceModelStore.helpersDir(appContext),
                    shouldContinue = {
                        !wifiOnly() || VoiceModelDownloader.isOnWifi(appContext)
                    },
                ) { progress ->
                    when (progress) {
                        is VoiceModelDownloader.Progress.Downloading ->
                            reportBundle(progress.fraction, helperBytes)
                        VoiceModelDownloader.Progress.Verifying ->
                            setVerifying(uiKey)
                    }
                }
                doneBytes += helperBytes
            }
            for (model in missing) {
                VoiceModelDownloader.download(
                    model = model,
                    targetDir = VoiceModelStore.modelDir(appContext, model),
                    shouldContinue = {
                        !wifiOnly() || VoiceModelDownloader.isOnWifi(appContext)
                    },
                ) { progress ->
                    when (progress) {
                        is VoiceModelDownloader.Progress.Downloading ->
                            reportBundle(progress.fraction, model.totalBytes)
                        VoiceModelDownloader.Progress.Verifying ->
                            setVerifying(uiKey)
                    }
                }
                doneBytes += model.totalBytes
                setEntry(
                    uiKey,
                    Entry(
                        progress = (doneBytes / totalBytes)
                            .toFloat().coerceIn(0f, 1f),
                        verifying = false,
                    ),
                )
            }
            // Completeness recheck (round 6 M1, round 7): runs
            // inside the job, before the completion cleanup
            // releases the all-bundle exclusion claim, so the
            // installed set it reads cannot change under it.
            // A pack or the helpers missing now (including an
            // empty plan)
            // means a plain notice, no selection change and no
            // false installed.
            val installedNow = bundleModels
                .filter {
                    VoiceModelStore.isPackInstalled(appContext, it)
                }
                .map { it.packId }
                .toSet()
            if (!VoiceBundleCompleteness.isComplete(
                    requiredPackIds =
                        bundleModels.map { it.packId },
                    installedPackIds = installedNow,
                    helpersInstalled =
                        VoiceModelStore.helpersInstalled(appContext),
                )
            ) {
                _error.value =
                    VoiceBundleCompleteness.INCOMPLETE_TEXT
                _events.tryEmit(
                    VoiceBundleCompleteness.INCOMPLETE_TEXT,
                )
                return@launchJob false
            }
            if (VoiceDownloadSelection.shouldApply(
                    startSelection, getSelection(),
                )
            ) {
                setSelection(VoiceCatalog.FEATURED_BUNDLE_ID)
            }
            _events.tryEmit("English + Bangla + Hindi voice installed")
            true
        }
        return true
    }

    /**
     * Deletes packs, refusing while any of them is downloading (or
     * already deleting). Returns false when refused.
     *
     * Round 6 M3: the delete is visible and cancellable. Its job
     * is published in the same registry as downloads under
     * [uiKey] before it starts, a waiting/progress entry shows in
     * the row while it waits for a detached voice tail and while
     * it deletes, and the row's Cancel button cancels it through
     * [cancel]. The wait is short and plain ([VoiceDeleteWait]):
     * a live session using the packs is cancelled first, so only
     * a detached tail can still be decoding.
     */
    fun deletePacks(
        context: Context,
        models: List<VoiceLanguageModel>,
        uiKey: String,
    ): Boolean {
        if (models.isEmpty()) return false
        val appContext = context.applicationContext
        val keys = models.map { it.packId }.toSet()
        if (!registry.tryStartDelete(keys)) return false
        // Cancel only a live session using the deleted packs
        // (gate round 4 M4): unrelated dictation keeps listening.
        // A stopped tail decodes detached and is never cancelled:
        // delete waits only for sessions using these packs before
        // touching model files. The delete claim refuses new
        // dictation for these packs meanwhile, so no new session
        // can starve the delete.
        OfflineVoiceManager.cancelSessionIfUsing(keys)
        val waiting =
            OfflineVoiceManager.isDetachedFinalizePendingFor(keys)
        if (waiting) {
            _events.tryEmit(VoiceDeleteWait.WAITING_TEXT)
        }
        // Visible waiting/progress entry from the first moment,
        // so the row shows the delete and its Cancel button
        // instead of looking idle for the whole wait.
        setEntry(
            uiKey,
            Entry(
                progress = 0f, verifying = false,
                deleting = true, waiting = waiting,
            ),
        )
        // Lazy + published before start + completion cleanup
        // (round 5/6): cancelled before start, cancelled while
        // waiting, timed out or finished, the delete claim, the
        // job-map entry and the progress entry all clean up
        // exactly once, identity-guarded.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                OfflineVoiceManager.awaitVoiceIdleFor(
                    keys,
                    timeoutMs = VoiceDeleteWait.TIMEOUT_MS,
                )
                // Cancel check before any file is touched
                // (round 7 low): a Cancel tapped while waiting
                // stops the delete here, files untouched.
                ensureActive()
                setEntry(
                    uiKey,
                    Entry(
                        progress = 0f, verifying = false,
                        deleting = true, waiting = false,
                    ),
                )
                ensureActive()
                withContext(Dispatchers.IO) {
                    models.forEach { model ->
                        // Cancel check immediately before each
                        // file delete (round 7 low): cancel
                        // between packs stops the rest; files
                        // already deleted stay deleted and the
                        // revision bump below refreshes rows.
                        ensureActive()
                        VoiceModelStore.delete(appContext, model)
                    }
                }
            } catch (e: VoiceAwaitTimeoutException) {
                // Plain error, claim released by cleanup below;
                // files untouched under a live tail.
                _events.tryEmit(VoiceDeleteWait.TIMEOUT_TEXT)
            }
        }
        jobs.publish(uiKey, job) {
            registry.finishDelete(keys)
            if (jobs.get(uiKey) == null) {
                entriesStore.update { it - uiKey }
            }
            revisionStore.update { it + 1 }
        }
        job.start()
        return true
    }

    /**
     * Deletes the shared helper models (legacy storage reclaim):
     * same claim/cancel/wait rules as pack delete, keyed on the
     * helpers so no download or dictation races the removal.
     */
    fun deleteLegacyHelpers(context: Context): Boolean {
        val appContext = context.applicationContext
        val keys = setOf(VoiceDownloadRegistry.HELPERS_KEY)
        if (!registry.tryStartDelete(keys)) return false
        OfflineVoiceManager.cancelSessionIfUsing(keys)
        val uiKey = VoiceDownloadRegistry.HELPERS_KEY
        setEntry(
            uiKey,
            Entry(progress = 0f, verifying = false, deleting = true),
        )
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                OfflineVoiceManager.awaitVoiceIdleFor(
                    keys,
                    timeoutMs = VoiceDeleteWait.TIMEOUT_MS,
                )
                ensureActive()
                withContext(Dispatchers.IO) {
                    VoiceModelStore.deleteHelpers(appContext)
                }
            } catch (e: VoiceAwaitTimeoutException) {
                _events.tryEmit(VoiceDeleteWait.TIMEOUT_TEXT)
            }
        }
        jobs.publish(uiKey, job) {
            registry.finishDelete(keys)
            if (jobs.get(uiKey) == null) {
                entriesStore.update { it - uiKey }
            }
            revisionStore.update { it + 1 }
        }
        job.start()
        return true
    }

    private fun launchJob(
        uiKey: String,
        keys: Set<String>,
        busyKeys: Set<String> = keys,
        block: suspend () -> Boolean,
    ) {
        setEntry(uiKey, Entry(progress = 0f, verifying = false))
        // Lazy, published before start, cleanup on completion
        // (round 5): a job cancelled before start never runs
        // its body or finally, yet its registry claim, job-map
        // entry and progress entry still clean up exactly once,
        // and a fast job can never publish a stale completed
        // entry over a restarted download.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val completed = block()
                // Final flush (gate fix): publish the completed
                // state, verifying cleared, instead of leaving a
                // throttled progress or a stuck Verifying row as
                // the last thing the screen saw.
                if (completed) publishFinal(uiKey)
            } catch (e: CancellationException) {
                throw e
            } catch (e: VoiceAwaitTimeoutException) {
                val message = e.message ?: VoiceScopedAwait.TIMEOUT_TEXT
                _error.value = message
                _events.tryEmit(message)
            } catch (e: Exception) {
                val message =
                    "Download failed: ${e.message ?: "check connection and retry"}"
                _error.value = message
                _events.tryEmit(message)
            }
        }
        jobs.publish(uiKey, job) {
            registry.finishDownload(keys, busyKeys)
            // Only our own progress entry: a restarted download
            // for the same key keeps its entry.
            if (jobs.get(uiKey) == null) {
                entriesStore.update { it - uiKey }
            }
            revisionStore.update { it + 1 }
        }
        job.start()
    }

    private fun report(
        uiKey: String,
        progress: VoiceModelDownloader.Progress,
        base: Float,
        span: Float,
    ) {
        when (progress) {
            is VoiceModelDownloader.Progress.Downloading -> setEntry(
                uiKey,
                Entry(
                    progress = base + progress.fraction * span,
                    verifying = false,
                ),
            )
            VoiceModelDownloader.Progress.Verifying -> setVerifying(uiKey)
        }
    }

    // Atomic StateFlow updates (round 6 low): progress reports
    // arrive on download threads while the screen and cleanup
    // touch the same map; a read-modify-write on .value could
    // drop a concurrent entry or resurrect a removed one.
    private val lastProgressPublish =
        java.util.concurrent.ConcurrentHashMap<String, Pair<Float, Long>>()

    // Throttled progress is held, not dropped (gate fix): the
    // latest held value flushes after the throttle interval, on
    // Verifying, and at completion, so the bar never stalls at a
    // stale fraction and Verifying never sticks.
    private val pendingProgress =
        java.util.concurrent.ConcurrentHashMap<String, Entry>()
    private val flushJobs =
        java.util.concurrent.ConcurrentHashMap<String, Job>()

    private fun publishEntry(uiKey: String, entry: Entry) {
        if (!entry.verifying && !entry.deleting && !entry.waiting) {
            lastProgressPublish[uiKey] =
                entry.progress to System.currentTimeMillis()
        }
        entriesStore.update { it + (uiKey to entry) }
    }

    private fun scheduleFlush(uiKey: String) {
        if (flushJobs.containsKey(uiKey)) return
        val job = scope.launch {
            delay(VoiceProgressThrottle.MIN_INTERVAL_MS)
            flushJobs.remove(uiKey)
            val pending = pendingProgress.remove(uiKey)
                ?: return@launch
            val current = entriesStore.flow.value[uiKey]
                ?: return@launch
            // A state change since the hold (verifying, deleting)
            // already flushed or superseded this value.
            if (current.verifying || current.deleting ||
                current.waiting
            ) {
                return@launch
            }
            publishEntry(uiKey, pending)
        }
        if (flushJobs.putIfAbsent(uiKey, job) != null) {
            job.cancel()
        }
    }

    private fun setEntry(uiKey: String, entry: Entry) {
        // Throttle plain downloading progress only; every other
        // state (verifying/deleting/waiting/final) publishes now.
        val plainProgress = !entry.verifying && !entry.deleting &&
            !entry.waiting && entry.progress in 0f..1f
        if (!plainProgress) {
            pendingProgress.remove(uiKey)
            publishEntry(uiKey, entry)
            return
        }
        val current = entriesStore.flow.value[uiKey]
        // Clearing a verifying/deleting/waiting state publishes
        // immediately (gate fix): throttling this transition left
        // "Verifying..." stuck after the next phase had started.
        if (current != null && (current.verifying ||
                current.deleting || current.waiting)
        ) {
            pendingProgress.remove(uiKey)
            publishEntry(uiKey, entry)
            return
        }
        val now = System.currentTimeMillis()
        val last = lastProgressPublish[uiKey]
        if (!VoiceProgressThrottle.shouldPublish(
                last?.first, last?.second ?: 0L,
                entry.progress, now,
            )
        ) {
            pendingProgress[uiKey] = entry
            scheduleFlush(uiKey)
            return
        }
        pendingProgress.remove(uiKey)
        publishEntry(uiKey, entry)
    }

    private fun setVerifying(uiKey: String) {
        // Flush held progress into the verifying state so the bar
        // shows the true fraction while verification runs.
        val pending = pendingProgress.remove(uiKey)
        entriesStore.update { entries ->
            val current = entries[uiKey] ?: Entry(0f, false)
            entries + (uiKey to current.copy(
                progress = pending?.progress ?: current.progress,
                verifying = true,
            ))
        }
    }

    /** Completion: full progress, verifying cleared, no hold. */
    private fun publishFinal(uiKey: String) {
        pendingProgress.remove(uiKey)
        flushJobs.remove(uiKey)?.cancel()
        if (entriesStore.flow.value.containsKey(uiKey)) {
            publishEntry(
                uiKey,
                Entry(progress = 1f, verifying = false),
            )
        }
    }
}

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

package io.github.sudiptokumar.functionkeyboard.app.settings.voice

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardVoice
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.datastore.ui.SwitchPreference
import io.github.sudiptokumar.functionkeyboard.R
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.app.components.FlorisScreenNg
import io.github.sudiptokumar.functionkeyboard.app.components.ScrollableScreenColumn
import io.github.sudiptokumar.functionkeyboard.app.components.SegmentedListColumn
import io.github.sudiptokumar.functionkeyboard.app.components.SegmentedRadioListItem
import io.github.sudiptokumar.functionkeyboard.ime.voice.OfflineVoiceManager
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceCatalog
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceLanguageModel
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceMode
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceModelDownloader
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceModelStore
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceText
import io.github.sudiptokumar.functionkeyboard.lib.compose.stringRes
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings > Voice input.
 *
 * System voice is the default and needs no permission from this app.
 * Offline voice is opt-in: explain first, then the microphone runtime
 * permission, then a language list where each language downloads only
 * when the user taps Download (the app's only network use).
 */
@Composable
fun VoiceScreen() {
    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val mode by prefs.voice.mode.collectAsState()
    val selectedLanguage by prefs.voice.language.collectAsState()
    val wifiOnly by prefs.voice.downloadWifiOnly.collectAsState()
    val voiceState by OfflineVoiceManager.state.collectAsState()

    var micGranted by remember { mutableStateOf(OfflineVoiceManager.hasMicPermission(context)) }
    var showExplain by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableStateOf(0) }
    var downloadError by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<VoiceLanguageModel?>(null) }
    var deleteBundleModels by remember {
        mutableStateOf<List<VoiceLanguageModel>?>(null)
    }
    var testText by remember { mutableStateOf<String?>(null) }
    var testPartial by remember { mutableStateOf("") }
    var testAccumulated by remember { mutableStateOf("") }

    val downloadJobs = remember { mutableStateMapOf<String, Job>() }
    val downloadProgress = remember { mutableStateMapOf<String, Float>() }
    val verifying = remember { mutableStateMapOf<String, Boolean>() }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        micGranted = granted
        if (granted) {
            scope.launch { prefs.voice.mode.set(VoiceMode.OFFLINE) }
        } else {
            Toast.makeText(
                context,
                "Microphone permission is off. Offline voice needs it to hear you.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    DisposableEffect(Unit) {
        onDispose { OfflineVoiceManager.cancelSession() }
    }

    LifecycleResumeEffect(Unit) {
        micGranted = OfflineVoiceManager.hasMicPermission(context)
        onPauseOrDispose { }
    }

    // v1.5.0 migration: remove old sherpa-onnx model files and map the
    // previously selected language to its TinyASR pack. Settings and
    // clipboard are not touched. If no pack covers the old language,
    // the old value stays and the list below prompts a download.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            VoiceModelStore.cleanupLegacyModels(context)
        }
        val migrated = VoiceCatalog.migrateSelectedId(selectedLanguage)
        if (migrated != null && migrated != selectedLanguage) {
            prefs.voice.language.set(migrated)
        }
        refreshTick++
    }

    val onDownload: (VoiceLanguageModel) -> Unit = download@{ model ->
        if (downloadJobs.containsKey(model.packId)) return@download
        if (wifiOnly && !VoiceModelDownloader.isOnWifi(context)) {
            Toast.makeText(
                context,
                "Wi-Fi only is on. Connect to Wi-Fi or turn it off below.",
                Toast.LENGTH_LONG,
            ).show()
            return@download
        }
        downloadProgress[model.packId] = 0f
        lateinit var job: Job
        job = scope.launch {
            try {
                // Shared helper models (VAD, language ID, paragraph)
                // download once, with the first pack.
                if (!VoiceModelStore.helpersInstalled(context)) {
                    VoiceModelDownloader.downloadFiles(
                        files = VoiceCatalog.helperFiles,
                        targetDir = VoiceModelStore.helpersDir(context),
                        shouldContinue = {
                            !wifiOnly || VoiceModelDownloader.isOnWifi(context)
                        },
                    ) { progress ->
                        when (progress) {
                            is VoiceModelDownloader.Progress.Downloading -> {
                                verifying[model.packId] = false
                                downloadProgress[model.packId] = progress.fraction * 0.15f
                            }
                            VoiceModelDownloader.Progress.Verifying -> {
                                verifying[model.packId] = true
                            }
                        }
                    }
                }
                VoiceModelDownloader.download(
                    model = model,
                    targetDir = VoiceModelStore.modelDir(context, model),
                    shouldContinue = {
                        !wifiOnly || VoiceModelDownloader.isOnWifi(context)
                    },
                ) { progress ->
                    when (progress) {
                        is VoiceModelDownloader.Progress.Downloading -> {
                            verifying[model.packId] = false
                            downloadProgress[model.packId] = 0.15f + progress.fraction * 0.85f
                        }
                        VoiceModelDownloader.Progress.Verifying -> {
                            verifying[model.packId] = true
                        }
                    }
                }
                prefs.voice.language.set(model.id)
                Toast.makeText(
                    context,
                    "${model.englishName} voice installed",
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (e: CancellationException) {
                // User cancelled: no failure toast, no error row.
                throw e
            } catch (e: Exception) {
                downloadError =
                    "Download failed: ${e.message ?: "check connection and retry"}"
                Toast.makeText(
                    context,
                    "Download failed: ${e.message ?: "check connection and retry"}",
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                // Only clean up our own entries: a restarted download for
                // the same pack must not lose its progress/job to us.
                if (downloadJobs[model.packId] === job) {
                    downloadProgress.remove(model.packId)
                    verifying.remove(model.packId)
                    downloadJobs.remove(model.packId)
                }
                refreshTick++
            }
        }
        downloadJobs[model.packId] = job
    }
    val onCancelDownload: (VoiceLanguageModel) -> Unit = { model ->
        // Entries are removed by the job's finally once it has actually
        // stopped, so an immediate restart cannot share its .part file.
        downloadJobs[model.packId]?.cancel()
    }

    // Featured bundle: one Download button fetches the helpers (once)
    // and every missing bundle pack in order, with one overall
    // progress bar weighted by size. Already-installed packs are
    // skipped, so a partly installed bundle only downloads the rest.
    val onDownloadBundle: (Set<String>) -> Unit = downloadBundle@{ installedIds ->
        val bundleKey = VoiceCatalog.FEATURED_BUNDLE_ID
        if (downloadJobs.containsKey(bundleKey)) return@downloadBundle
        if (wifiOnly && !VoiceModelDownloader.isOnWifi(context)) {
            Toast.makeText(
                context,
                "Wi-Fi only is on. Connect to Wi-Fi or turn it off below.",
                Toast.LENGTH_LONG,
            ).show()
            return@downloadBundle
        }
        val missing = VoiceCatalog.featuredBundleMissing(installedIds)
        if (missing.isEmpty()) return@downloadBundle
        downloadProgress[bundleKey] =
            VoiceCatalog.featuredBundleProgress(installedIds, emptyMap())
        lateinit var job: Job
        job = scope.launch {
            try {
                val helpersMissing = !VoiceModelStore.helpersInstalled(context)
                val totalBytes = VoiceCatalog.featuredBundleTotalBytes(
                    helpersInstalled = !helpersMissing,
                ).toDouble()
                var doneBytes = VoiceCatalog.featuredBundleModels()
                    .filter { it.id in installedIds }
                    .sumOf { it.totalBytes }.toDouble()
                fun report(fraction: Float, currentBytes: Long) {
                    verifying[bundleKey] = false
                    downloadProgress[bundleKey] =
                        ((doneBytes + fraction * currentBytes) / totalBytes)
                            .toFloat().coerceIn(0f, 1f)
                }
                if (helpersMissing) {
                    val helperBytes =
                        VoiceCatalog.helperFiles.sumOf { it.sizeBytes }
                    VoiceModelDownloader.downloadFiles(
                        files = VoiceCatalog.helperFiles,
                        targetDir = VoiceModelStore.helpersDir(context),
                        shouldContinue = {
                            !wifiOnly || VoiceModelDownloader.isOnWifi(context)
                        },
                    ) { progress ->
                        when (progress) {
                            is VoiceModelDownloader.Progress.Downloading ->
                                report(progress.fraction, helperBytes)
                            VoiceModelDownloader.Progress.Verifying ->
                                verifying[bundleKey] = true
                        }
                    }
                    doneBytes += helperBytes
                }
                for (model in missing) {
                    VoiceModelDownloader.download(
                        model = model,
                        targetDir = VoiceModelStore.modelDir(context, model),
                        shouldContinue = {
                            !wifiOnly || VoiceModelDownloader.isOnWifi(context)
                        },
                    ) { progress ->
                        when (progress) {
                            is VoiceModelDownloader.Progress.Downloading ->
                                report(progress.fraction, model.totalBytes)
                            VoiceModelDownloader.Progress.Verifying ->
                                verifying[bundleKey] = true
                        }
                    }
                    doneBytes += model.totalBytes
                    downloadProgress[bundleKey] =
                        (doneBytes / totalBytes).toFloat().coerceIn(0f, 1f)
                }
                prefs.voice.language.set(VoiceCatalog.FEATURED_BUNDLE_ID)
                Toast.makeText(
                    context,
                    "English + Bangla + Hindi voice installed",
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                downloadError =
                    "Download failed: ${e.message ?: "check connection and retry"}"
                Toast.makeText(
                    context,
                    "Download failed: ${e.message ?: "check connection and retry"}",
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                if (downloadJobs[bundleKey] === job) {
                    downloadProgress.remove(bundleKey)
                    verifying.remove(bundleKey)
                    downloadJobs.remove(bundleKey)
                }
                refreshTick++
            }
        }
        downloadJobs[bundleKey] = job
    }
    val onCancelBundleDownload: () -> Unit = {
        downloadJobs[VoiceCatalog.FEATURED_BUNDLE_ID]?.cancel()
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete ${target.englishName} voice?") },
            text = {
                Text(
                    "The downloaded ${target.englishName} model " +
                        "(${target.sizeLabel}) will be removed from this phone.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    OfflineVoiceManager.cancelSession()
                    deleteTarget = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            VoiceModelStore.delete(context, target)
                        }
                        refreshTick++
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            },
        )
    }

    deleteBundleModels?.let { targets ->
        AlertDialog(
            onDismissRequest = { deleteBundleModels = null },
            title = { Text("Delete English + Bangla + Hindi voice?") },
            text = {
                Text(
                    "The downloaded English, Bangla and Hindi models " +
                        "will be removed from this phone together.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    OfflineVoiceManager.cancelSession()
                    deleteBundleModels = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            targets.forEach { VoiceModelStore.delete(context, it) }
                        }
                        refreshTick++
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteBundleModels = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showExplain) {
        AlertDialog(
            onDismissRequest = { showExplain = false },
            title = { Text(stringRes(R.string.pref__voice__explain__title)) },
            text = { Text(stringRes(R.string.pref__voice__explain__body)) },
            confirmButton = {
                Button(onClick = {
                    showExplain = false
                    micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }) { Text(stringRes(R.string.pref__voice__allow_mic)) }
            },
            dismissButton = {
                TextButton(onClick = { showExplain = false }) {
                    Text(stringRes(R.string.pref__voice__not_now))
                }
            },
        )
    }

    FlorisScreenNg(
        title = stringRes(R.string.settings__voice__title),
        previewFieldVisible = true,
    ) { contentPadding ->
        ScrollableScreenColumn(contentPadding) {
            SegmentedListColumn {
                val count = 2
                SegmentedRadioListItem(
                    onClick = { scope.launch { prefs.voice.mode.set(VoiceMode.SYSTEM) } },
                    selected = mode == VoiceMode.SYSTEM,
                    shapes = ListItemDefaults.segmentedShapes(0, count),
                    content = { Text(stringRes(R.string.pref__voice__mode_system__label)) },
                    supportingContent = {
                        Text(stringRes(R.string.pref__voice__mode_system__summary))
                    },
                )
                SegmentedRadioListItem(
                    onClick = {
                        if (micGranted) {
                            scope.launch { prefs.voice.mode.set(VoiceMode.OFFLINE) }
                        } else {
                            showExplain = true
                        }
                    },
                    selected = mode == VoiceMode.OFFLINE,
                    shapes = ListItemDefaults.segmentedShapes(1, count),
                    content = { Text(stringRes(R.string.pref__voice__mode_offline__label)) },
                    supportingContent = {
                        Text(stringRes(R.string.pref__voice__mode_offline__summary))
                    },
                )
            }

            if (mode == VoiceMode.OFFLINE && !micGranted) {
                SegmentedListColumn {
                    Preference(
                        shapes = ListItemDefaults.segmentedShapes(0, 1),
                        icon = Icons.Default.KeyboardVoice,
                        title = stringRes(R.string.pref__voice__mic_off),
                        summary = stringRes(R.string.pref__voice__explain__body),
                        onClick = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                ),
                            )
                        },
                    )
                }
            }

            // Install state is file IO: read it off the main thread,
            // refreshed after install/delete, never in composition.
            var installedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
            var helpersInstalled by remember { mutableStateOf(false) }
            LaunchedEffect(refreshTick) {
                val (ids, helpers) = withContext(Dispatchers.IO) {
                    VoiceCatalog.models
                        .filter { VoiceModelStore.isInstalled(context, it) }
                        .map { it.id }
                        .toSet() to VoiceModelStore.helpersInstalled(context)
                }
                installedIds = ids
                helpersInstalled = helpers
            }
            // Bundle member packs live in the featured section
            // above, never as separate messy rows below, except a
            // search for an extra pack language (Spanish, Urdu...)
            // shows that pack row so nothing is hidden.
            val ordered = VoiceCatalog.visibleModels(
                installedIds, searchQuery,
            )
            val installedModels = ordered.filter { it.id in installedIds }
            val availableModels = ordered.filter { it.id !in installedIds }

            if (VoiceCatalog.featuredBundleMatches(searchQuery)) {
                FeaturedBundleSection(
                    installedIds = installedIds,
                    selected = selectedLanguage ==
                        VoiceCatalog.FEATURED_BUNDLE_ID,
                    progress = downloadProgress[
                        VoiceCatalog.FEATURED_BUNDLE_ID
                    ],
                    verifying = verifying[
                        VoiceCatalog.FEATURED_BUNDLE_ID
                    ] == true,
                    helpersInstalled = helpersInstalled,
                    onSelect = {
                        scope.launch {
                            prefs.voice.language.set(
                                VoiceCatalog.FEATURED_BUNDLE_ID,
                            )
                        }
                    },
                    onDownload = { onDownloadBundle(installedIds) },
                    onCancel = onCancelBundleDownload,
                    onDelete = {
                        deleteBundleModels =
                            VoiceCatalog.featuredBundleDeleteModels(
                                installedIds,
                            )
                    },
                )
            }

            TextField(
                modifier = Modifier.fillMaxWidth(),
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search voice languages") },
                leadingIcon = {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                    )
                },
                singleLine = true,
                shape = RectangleShape,
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
            )

            if (installedModels.isNotEmpty()) {
                VoiceLanguageGroup(
                    title = "Installed",
                    models = installedModels,
                    installedIds = installedIds,
                    selectedLanguage = selectedLanguage,
                    downloadProgress = downloadProgress,
                    verifying = verifying,
                    onSelect = { model ->
                        scope.launch { prefs.voice.language.set(model.id) }
                    },
                    onDownload = onDownload,
                    onCancel = onCancelDownload,
                    onDelete = { model -> deleteTarget = model },
                )
            }
            if (availableModels.isNotEmpty()) {
                VoiceLanguageGroup(
                    title = if (installedModels.isEmpty()) {
                        stringRes(R.string.pref__voice__languages__title)
                    } else {
                        "Available to download"
                    },
                    models = availableModels,
                    installedIds = installedIds,
                    selectedLanguage = selectedLanguage,
                    downloadProgress = downloadProgress,
                    verifying = verifying,
                    onSelect = { model ->
                        scope.launch { prefs.voice.language.set(model.id) }
                    },
                    onDownload = onDownload,
                    onCancel = onCancelDownload,
                    onDelete = { model -> deleteTarget = model },
                )
            }
            if (ordered.isEmpty() &&
                !VoiceCatalog.featuredBundleMatches(searchQuery)
            ) {
                SegmentedListColumn {
                    Preference(
                        shapes = ListItemDefaults.segmentedShapes(0, 1),
                        title = "No voice language matches your search",
                        onClick = { searchQuery = "" },
                    )
                }
            }

            downloadError?.let { err ->
                SegmentedListColumn {
                    Preference(
                        shapes = ListItemDefaults.segmentedShapes(0, 1),
                        title = err,
                        onClick = { downloadError = null },
                    )
                }
            }

            SegmentedListColumn {
                var storageMb by remember { mutableStateOf(0L) }
                LaunchedEffect(refreshTick) {
                    storageMb = withContext(Dispatchers.IO) {
                        VoiceModelStore.storageUsedBytes(context) / 1_000_000
                    }
                }
                val count = 3
                SwitchPreference(
                    prefs.voice.downloadWifiOnly,
                    shapes = ListItemDefaults.segmentedShapes(0, count),
                    title = stringRes(R.string.pref__voice__wifi_only__label),
                    summary = stringRes(R.string.pref__voice__wifi_only__summary),
                )
                Preference(
                    shapes = ListItemDefaults.segmentedShapes(1, count),
                    title = stringRes(
                        R.string.pref__voice__storage,
                        "size" to storageMb.toString(),
                    ),
                    onClick = {},
                )
                val listening = voiceState is OfflineVoiceManager.State.Listening ||
                    voiceState is OfflineVoiceManager.State.Loading
                Preference(
                    shapes = ListItemDefaults.segmentedShapes(2, count),
                    icon = Icons.Default.KeyboardVoice,
                    title = stringRes(R.string.pref__voice__test__label),
                    summary = when {
                        listening -> (voiceState as?
                            OfflineVoiceManager.State.Listening)
                            ?.notice ?: testPartial.ifBlank {
                            stringRes(R.string.pref__voice__test_listening)
                        }
                        testText != null -> testText
                        else -> stringRes(R.string.pref__voice__test__summary)
                    },
                    onClick = {
                        if (listening) {
                            OfflineVoiceManager.stop()
                            return@Preference
                        }
                        val isBundle = selectedLanguage ==
                            VoiceCatalog.FEATURED_BUNDLE_ID
                        val selected = VoiceCatalog.models
                            .firstOrNull { it.id == selectedLanguage }
                        val model = selected?.takeIf { it.id in installedIds }
                        val bundleReady = isBundle &&
                            VoiceCatalog.featuredBundleInstalled(installedIds)
                        if (!bundleReady && model == null) {
                            Toast.makeText(
                                context,
                                when {
                                    isBundle ->
                                        "Download English + Bangla + Hindi " +
                                            "voice first"
                                    selected != null ->
                                        "Download ${selected.englishName} voice first"
                                    else ->
                                        "Download a voice language first"
                                },
                                Toast.LENGTH_LONG,
                            ).show()
                            return@Preference
                        }
                        if (!micGranted) {
                            showExplain = true
                            return@Preference
                        }
                        testText = null
                        testPartial = ""
                        testAccumulated = ""
                        // Segments auto-append while listening continues,
                        // same as dictation into a field; stop appends
                        // the pending tail, cancel keeps finished
                        // segments and drops only the partial.
                        fun appendTest(segment: String) {
                            val prepared = VoiceText.prepare(
                                listOf(segment),
                                testAccumulated.lastOrNull(),
                            ) ?: return
                            testAccumulated += prepared
                            testPartial = testAccumulated
                        }
                        val onTestPartial: (String) -> Unit = { partial ->
                            val prepared = VoiceText.prepare(
                                listOf(partial),
                                testAccumulated.lastOrNull(),
                            )
                            testPartial = if (prepared == null) {
                                testAccumulated
                            } else {
                                testAccumulated + prepared
                            }
                        }
                        val onTestFinal: (String) -> Unit = { text ->
                            appendTest(text)
                            testText = testAccumulated
                                .ifBlank { "(nothing heard)" }
                            testPartial = ""
                        }
                        val onTestError: (String) -> Unit = { message ->
                            testText = message
                            testPartial = ""
                        }
                        // Stop-then-leave: the visible partial is
                        // the finished tail, kept exactly once.
                        val onTestFinalize: () -> Unit = {
                            testAccumulated = testPartial
                            testText = testAccumulated
                                .ifBlank { "(nothing heard)" }
                            testPartial = ""
                        }
                        if (bundleReady) {
                            OfflineVoiceManager.startBundle(
                                context = context,
                                preferredLanguage = null,
                                onPartial = onTestPartial,
                                onSegment = ::appendTest,
                                onFinal = onTestFinal,
                                onCancelled = {
                                    testPartial = testAccumulated
                                },
                                onError = onTestError,
                                onFinalize = onTestFinalize,
                            )
                        } else {
                            OfflineVoiceManager.start(
                                context = context,
                                model = model!!,
                                onPartial = onTestPartial,
                                onSegment = ::appendTest,
                                onFinal = onTestFinal,
                                onCancelled = {
                                    testPartial = testAccumulated
                                },
                                onError = onTestError,
                                onFinalize = onTestFinalize,
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun VoiceLanguageRow(
    model: VoiceLanguageModel,
    shapes: androidx.compose.material3.ListItemShapes,
    installed: Boolean,
    selected: Boolean,
    progress: Float?,
    verifying: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    SegmentedListItem(
        onClick = { if (installed) onSelect() },
        shapes = shapes,
        verticalAlignment = Alignment.CenterVertically,
        leadingContent = {
            androidx.compose.material3.RadioButton(
                selected = installed && selected,
                onClick = if (installed) onSelect else null,
                enabled = installed,
            )
        },
        content = {
            Text("${model.nativeName} · ${model.englishName}")
        },
        supportingContent = {
            Column {
                Text(
                    when {
                        verifying -> "Verifying…"
                        progress != null -> "Downloading ${(progress * 100).toInt()}%"
                        installed -> "Installed · ${model.sizeLabel}"
                        else -> model.sizeLabel
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                    )
                }
            }
        },
        trailingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when {
                    progress != null -> {
                        TextButton(onClick = onCancel) { Text("Cancel") }
                    }
                    installed -> {
                        androidx.compose.material3.Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Installed",
                        )
                        TextButton(onClick = onDelete) {
                            androidx.compose.material3.Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete",
                            )
                        }
                    }
                    else -> {
                        Button(onClick = onDownload) {
                            androidx.compose.material3.Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = null,
                            )
                            Text(
                                text = "Download",
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun VoiceLanguageGroup(
    title: String,
    models: List<VoiceLanguageModel>,
    installedIds: Set<String>,
    selectedLanguage: String,
    downloadProgress: Map<String, Float>,
    verifying: Map<String, Boolean>,
    onSelect: (VoiceLanguageModel) -> Unit,
    onDownload: (VoiceLanguageModel) -> Unit,
    onCancel: (VoiceLanguageModel) -> Unit,
    onDelete: (VoiceLanguageModel) -> Unit,
) {
    SegmentedListColumn(title = title) {
        models.forEachIndexed { index, model ->
            VoiceLanguageRow(
                model = model,
                shapes = ListItemDefaults.segmentedShapes(index, models.size),
                installed = model.id in installedIds,
                selected = selectedLanguage == model.id,
                progress = downloadProgress[model.packId],
                verifying = verifying[model.packId] == true,
                onSelect = { onSelect(model) },
                onDownload = { onDownload(model) },
                onCancel = { onCancel(model) },
                onDelete = { onDelete(model) },
            )
        }
    }
}

/**
 * Featured "English + Bangla + Hindi" section, pinned at the top of
 * the voice list (Karn v1.5.1). One row, one Download button for all
 * three packs together, total size, one overall progress bar, and
 * Installed/Delete together. Same segmented design as every row.
 */
@Composable
private fun FeaturedBundleSection(
    installedIds: Set<String>,
    selected: Boolean,
    progress: Float?,
    verifying: Boolean,
    helpersInstalled: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val installed = VoiceCatalog.featuredBundleInstalled(installedIds)
    val partlyInstalled = !installed &&
        VoiceCatalog.featuredBundleDeleteModels(installedIds).isNotEmpty()
    val sizeLabel = VoiceCatalog.featuredBundleSizeLabel(helpersInstalled)
    SegmentedListColumn(title = "Recommended") {
        SegmentedListItem(
            onClick = { if (installed) onSelect() },
            shapes = ListItemDefaults.segmentedShapes(0, 1),
            verticalAlignment = Alignment.CenterVertically,
            leadingContent = {
                androidx.compose.material3.RadioButton(
                    selected = installed && selected,
                    onClick = if (installed) onSelect else null,
                    enabled = installed,
                )
            },
            content = {
                Text(VoiceCatalog.FEATURED_BUNDLE_TITLE)
            },
            supportingContent = {
                Column {
                    Text(
                        when {
                            verifying -> "Verifying…"
                            progress != null ->
                                "Downloading ${(progress * 100).toInt()}%"
                            installed -> "Installed · $sizeLabel"
                            partlyInstalled -> "Partly installed · $sizeLabel"
                            else -> sizeLabel
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        VoiceCatalog.FEATURED_BUNDLE_ALSO_TEXT,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                        )
                    }
                }
            },
            trailingContent = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    when {
                        progress != null -> {
                            TextButton(onClick = onCancel) { Text("Cancel") }
                        }
                        installed -> {
                            androidx.compose.material3.Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Installed",
                            )
                            TextButton(onClick = onDelete) {
                                androidx.compose.material3.Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Delete",
                                )
                            }
                        }
                        else -> {
                            Button(onClick = onDownload) {
                                androidx.compose.material3.Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = null,
                                )
                                Text(
                                    text = "Download",
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            }
                            if (partlyInstalled) {
                                TextButton(onClick = onDelete) {
                                    androidx.compose.material3.Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Delete",
                                    )
                                }
                            }
                        }
                    }
                }
            },
        )
    }
}

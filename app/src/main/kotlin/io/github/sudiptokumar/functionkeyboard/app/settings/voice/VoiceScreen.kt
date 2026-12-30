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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardVoice
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathData
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.datastore.ui.SwitchPreference
import io.github.sudiptokumar.functionkeyboard.R
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.app.components.FlorisScreenNg
import io.github.sudiptokumar.functionkeyboard.app.apptheme.ScreenHorizontalPadding
import io.github.sudiptokumar.functionkeyboard.app.apptheme.SegmentedListColumnVerticalPadding
import io.github.sudiptokumar.functionkeyboard.app.components.SegmentedListTitle
import io.github.sudiptokumar.functionkeyboard.app.components.SegmentedListColumn
import io.github.sudiptokumar.functionkeyboard.app.components.SegmentedRadioListItem
import io.github.sudiptokumar.functionkeyboard.ime.voice.OfflineVoiceManager
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceCatalog
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceLanguageModel
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceMode
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceDownloadManager
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceModelDownloader
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceModelStore
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceDetachedTail
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceSelectGate
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceText
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceTestLeaveDecision
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceTestSessionGuard
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceTranscriptGate
import io.github.sudiptokumar.functionkeyboard.lib.compose.stringRes
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Test-voice UI state, hoisted out of the composition so rotation
 * preserves it and detached-final callbacks captured before a
 * rotation still update the visible screen (gate round 3).
 */
private object VoiceTestUiState {
    val text = MutableStateFlow<String?>(null)
    val partial = MutableStateFlow("")
    val accumulated = MutableStateFlow("")
    val visiblePartial = MutableStateFlow("")
    val finalized = MutableStateFlow(false)

    /**
     * Transcript gate (gate round 4 low): leaving the screen for
     * good clears the transcript and rejects every callback the
     * left session still delivers, including a detached final;
     * rotation preserves both transcript and running test.
     */
    val gate = VoiceTranscriptGate()

    /**
     * Session tail guard (round 5 low): a detached tail from
     * an older test never appends into a newer test.
     */
    val sessionGuard = VoiceTestSessionGuard()

    fun clearTranscript() {
        gate.clear()
        sessionGuard.clear()
        text.value = null
        partial.value = ""
        accumulated.value = ""
        visiblePartial.value = ""
        finalized.value = false
    }
}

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
    // Expand/search survive rotation and process recreation
    // (gate fix): rememberSaveable, not plain remember.
    var searchQuery by rememberSaveable { mutableStateOf("") }
    // Voice list opens with top 10 only (Karn v1.5.4); Show all
    // expands to all 73, search always searches all 73.
    var showAllLanguages by rememberSaveable { mutableStateOf(false) }
    val voiceListState = rememberLazyListState()
    var legacyNote by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<VoiceLanguageModel?>(null) }
    var deleteBundleModels by remember {
        mutableStateOf<List<VoiceLanguageModel>?>(null)
    }
    val testText by VoiceTestUiState.text.collectAsState()
    val testPartial by VoiceTestUiState.partial.collectAsState()
    val testAccumulated by VoiceTestUiState.accumulated.collectAsState()
    val testVisiblePartial by
        VoiceTestUiState.visiblePartial.collectAsState()
    val testFinalized by VoiceTestUiState.finalized.collectAsState()

    // Download jobs live in VoiceDownloadManager (application
    // scope): rotation or leaving this screen does not kill them,
    // and this screen simply re-collects their progress.
    val downloadEntries by VoiceDownloadManager.entries.collectAsState()
    val downloadRevision by VoiceDownloadManager.revision.collectAsState()
    val downloadError by VoiceDownloadManager.error.collectAsState()
    val downloadProgress = downloadEntries.mapValues { it.value.progress }
    val verifying = downloadEntries.mapValues { it.value.verifying }
    // Delete waiting/progress entries (round 6 M3): the row
    // shows Waiting/Deleting with a Cancel button, same entry
    // map and cancel path as downloads.
    val deleting = downloadEntries.mapValues { it.value.deleting }
    val deleteWaiting = downloadEntries.mapValues { it.value.waiting }
    LaunchedEffect(downloadRevision) {
        if (downloadRevision > 0) refreshTick++
    }
    LaunchedEffect(Unit) {
        VoiceDownloadManager.events.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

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
        onDispose {
            // Rotation preserves the transcript and the running
            // test (callbacks update the hoisted state); leaving
            // for good cancels and clears the transcript so it
            // never greets the user on return (gate round 4 low).
            var unwrapped: android.content.Context? = context
            while (unwrapped is android.content.ContextWrapper &&
                unwrapped !is android.app.Activity
            ) {
                unwrapped = unwrapped.baseContext
            }
            val activity = unwrapped as? android.app.Activity
            when (
                VoiceTestLeaveDecision.decide(
                    changingConfigurations =
                        activity?.isChangingConfigurations == true,
                )
            ) {
                VoiceTestLeaveDecision.Action.PRESERVE_ROTATION ->
                    Unit
                VoiceTestLeaveDecision.Action.CLEAR_AND_CANCEL -> {
                    OfflineVoiceManager.cancelSession()
                    VoiceTestUiState.clearTranscript()
                }
            }
        }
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
        val migration = withContext(Dispatchers.IO) {
            VoiceModelStore.cleanupLegacyModels(context)
            // Legacy v1 markers upgrade in place (hash the file
            // already on disk, no re-download). Failures surface
            // as an in-app note with a delete path below.
            VoiceModelStore.migrateAllLegacyMarkers(context)
        }
        legacyNote = when {
            migration.failedPackIds.isNotEmpty() ||
                migration.helpersFailed ->
                "An old voice file could not be upgraded. " +
                    "Delete it below to free space, or download " +
                    "the language again."
            else -> null
        }
        val migrated = VoiceCatalog.migrateSelectedId(selectedLanguage)
        if (migrated != null && migrated != selectedLanguage) {
            prefs.voice.language.set(migrated)
        }
        refreshTick++
    }

    val onDownload: (VoiceLanguageModel, String) -> Unit =
        download@{ model, selectionId ->
        if (wifiOnly && !VoiceModelDownloader.isOnWifi(context)) {
            Toast.makeText(
                context,
                "Wi-Fi only is on. Connect to Wi-Fi or turn it off below.",
                Toast.LENGTH_LONG,
            ).show()
            return@download
        }
        val started = VoiceDownloadManager.startSingle(
            context = context,
            model = model,
            wifiOnly = { prefs.voice.downloadWifiOnly.get() },
            getSelection = { prefs.voice.language.get() },
            setSelection = { prefs.voice.language.set(it) },
            selectionId = selectionId,
        )
        if (!started) {
            Toast.makeText(
                context,
                "That voice is already downloading",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    val onCancelDownload: (VoiceLanguageModel) -> Unit = { model ->
        VoiceDownloadManager.cancel(model.packId)
    }

    // Featured bundle: one Download button fetches the helpers
    // (once) and every missing bundle pack, in the application-
    // scope manager so rotation cannot kill it.
    val onDownloadBundle: (Set<String>) -> Unit = downloadBundle@{ _ ->
        if (wifiOnly && !VoiceModelDownloader.isOnWifi(context)) {
            Toast.makeText(
                context,
                "Wi-Fi only is on. Connect to Wi-Fi or turn it off below.",
                Toast.LENGTH_LONG,
            ).show()
            return@downloadBundle
        }
        val started = VoiceDownloadManager.startBundle(
            context = context,
            wifiOnly = { prefs.voice.downloadWifiOnly.get() },
            getSelection = { prefs.voice.language.get() },
            setSelection = { prefs.voice.language.set(it) },
        )
        if (!started) {
            Toast.makeText(
                context,
                "That voice is already downloading",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    val onCancelBundleDownload: () -> Unit = {
        VoiceDownloadManager.cancel(VoiceCatalog.FEATURED_BUNDLE_ID)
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
                    deleteTarget = null
                    if (!VoiceDownloadManager.deletePacks(
                            context, listOf(target), target.packId,
                        )
                    ) {
                        Toast.makeText(
                            context,
                            "Wait for the download to finish first",
                            Toast.LENGTH_SHORT,
                        ).show()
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
                    deleteBundleModels = null
                    if (!VoiceDownloadManager.deletePacks(
                            context, targets,
                            VoiceCatalog.FEATURED_BUNDLE_ID,
                        )
                    ) {
                        Toast.makeText(
                            context,
                            "Wait for the download to finish first",
                            Toast.LENGTH_SHORT,
                        ).show()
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

    // Install state is file IO: read it off the main thread,
    // refreshed after install/delete, never in composition.
    var installedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var helpersInstalled by remember { mutableStateOf(false) }
    var orphanIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var helpersOrphan by remember { mutableStateOf(false) }
    LaunchedEffect(refreshTick) {
        val state = withContext(Dispatchers.IO) {
            Triple(
                VoiceCatalog.models
                    .filter {
                        VoiceModelStore.isInstalled(context, it)
                    }
                    .map { it.id }
                    .toSet(),
                VoiceModelStore.helpersInstalled(context),
                VoiceCatalog.models
                    .filter {
                        VoiceModelStore.hasOrphanPackFiles(
                            context, it,
                        )
                    }
                    .map { it.id }
                    .toSet() to
                    VoiceModelStore.hasOrphanHelperFiles(context),
            )
        }
        installedIds = state.first
        helpersInstalled = state.second
        orphanIds = state.third.first
        helpersOrphan = state.third.second
    }

    // Every language individual (Karn v1.5.2), top 10 by
    // default (Karn v1.5.4): English, Bangla, Hindi, installed
    // and popular languages first. Show all expands to all 73;
    // search always searches all 73. Computed here, in the
    // composable, never inside the LazyColumn content lambda.
    val searching = searchQuery.isNotBlank()
    val searchedOptions = VoiceCatalog.singleLanguageOptions
        .filter { VoiceCatalog.singleLanguageMatches(it, searchQuery) }
    // Selected language always inside the top 10 (gate fix).
    val selectedCode = VoiceCatalog
        .individualOptionForSelection(selectedLanguage)?.code
        ?: VoiceCatalog.modelForSelection(selectedLanguage)
            ?.languageCodes?.firstOrNull()
    val singleOptions = if (searching || showAllLanguages) {
        searchedOptions
    } else {
        VoiceCatalog.topLanguageOptions(
            installedIds,
            selectedCode = selectedCode,
        )
    }
    val installedOptions = singleOptions.filter { option ->
        VoiceCatalog.singleLanguageModel(option)?.id in installedIds
    }
    val availableOptions = singleOptions.filter { option ->
        VoiceCatalog.singleLanguageModel(option)?.id !in installedIds
    }

    // Keyed lazy rows (v1.5.4 hang fix): only visible language
    // rows compose, however many are expanded or searched.
    fun LazyListScope.individualGroup(
        title: String,
        options: List<VoiceCatalog.SingleLanguageOption>,
    ) {
        item(key = "voice-title-$title") {
            SegmentedListTitle(title)
        }
        itemsIndexed(
            options,
            key = { _, option -> option.code },
        ) { index, option ->
                        val model =
                            VoiceCatalog.singleLanguageModel(option)
                        if (model != null) {
                        Box(
                            Modifier.padding(
                                top = if (index == 0) {
                                    SegmentedListColumnVerticalPadding
                                } else {
                                    ListItemDefaults.SegmentedGap
                                },
                            ),
                        ) {
                            VoiceLanguageRow(
                                model = model,
                                shapes = ListItemDefaults
                                    .segmentedShapes(
                                        index, options.size,
                                    ),
                                installed = model.id in installedIds,
                                orphan = model.id in orphanIds,
                                selected = selectedLanguage ==
                                    VoiceCatalog
                                        .selectionIdFor(option.code),
                                progress =
                                    downloadProgress[model.packId]
                                        ?: if (model.packId in
                                            VoiceCatalog
                                                .featuredBundlePackIds
                                        ) {
                                            downloadProgress[
                                                VoiceCatalog
                                                    .FEATURED_BUNDLE_ID
                                            ]
                                        } else {
                                            null
                                        },
                                verifying =
                                    verifying[model.packId] == true ||
                                        (model.packId in VoiceCatalog
                                            .featuredBundlePackIds &&
                                            verifying[
                                                VoiceCatalog
                                                    .FEATURED_BUNDLE_ID
                                            ] == true),
                                deleting = VoiceSelectGate
                                    .memberSelectBlocked(
                                        deletingKeys = deleting
                                            .filterValues { it }.keys,
                                        packId = model.packId,
                                        bundleId = VoiceCatalog
                                            .FEATURED_BUNDLE_ID,
                                        bundlePackIds = VoiceCatalog
                                            .featuredBundlePackIds,
                                    ),
                                deleteWaiting =
                                    deleteWaiting[model.packId] ==
                                        true ||
                                        (deleteWaiting[
                                            VoiceCatalog
                                                .FEATURED_BUNDLE_ID
                                        ] == true &&
                                            model.packId in VoiceCatalog
                                                .featuredBundlePackIds),
                                displayTitle = option.title,
                                onSelect = {
                                    scope.launch {
                                        prefs.voice.language.set(
                                            VoiceCatalog
                                                .selectionIdFor(
                                                    option.code,
                                                ),
                                        )
                                    }
                                },
                                onDownload = {
                                    onDownload(
                                        model,
                                        VoiceCatalog
                                            .selectionIdFor(
                                                option.code,
                                            ),
                                    )
                                },
                                onCancel = {
                                    if (downloadProgress[
                                            model.packId
                                        ] == null &&
                                        downloadProgress[
                                            VoiceCatalog
                                                .FEATURED_BUNDLE_ID
                                        ] != null
                                    ) {
                                        onCancelBundleDownload()
                                    } else {
                                        onCancelDownload(model)
                                    }
                                },
                                onDelete = {
                                    deleteTarget = model
                                },
                            )
                        }
                        }
        }
        item(key = "voice-end-$title") {
            Spacer(Modifier.height(SegmentedListColumnVerticalPadding))
        }
    }

    FlorisScreenNg(
        title = stringRes(R.string.settings__voice__title),
        previewFieldVisible = true,
    ) { contentPadding ->
        // LazyColumn (v1.5.4 hang fix): the old plain Column
        // composed all 73 rows on every search keystroke,
        // download progress tick and voice-test partial, on the
        // same main thread as the keyboard itself.
        LazyColumn(
            state = voiceListState,
            modifier = Modifier
                .padding(contentPadding)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = ScreenHorizontalPadding,
                vertical = SegmentedListColumnVerticalPadding,
            ),
        ) {
            item(key = "voice-mode") {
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
            }

            if (mode == VoiceMode.OFFLINE && !micGranted) {
                item(key = "voice-mic-off") {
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
            }

            // Bundle member packs live in the featured section
            // above, never as separate messy rows below, except a
            // search for an extra pack language (Spanish, Urdu...)
            // shows that pack row so nothing is hidden.

            if (VoiceCatalog.featuredBundleMatches(searchQuery)) {
                item(key = "voice-bundle") {
                FeaturedBundleSection(
                    installedIds = installedIds,
                    orphanIds = orphanIds,
                    selected = selectedLanguage ==
                        VoiceCatalog.FEATURED_BUNDLE_ID,
                    progress = downloadProgress[
                        VoiceCatalog.FEATURED_BUNDLE_ID
                    ] ?: VoiceCatalog.featuredBundlePackIds
                        .mapNotNull { downloadProgress[it] }
                        .maxOrNull(),
                    verifying = verifying[
                        VoiceCatalog.FEATURED_BUNDLE_ID
                    ] == true || VoiceCatalog.featuredBundlePackIds
                        .any { verifying[it] == true },
                    // Cross-row (round 8 low): a member pack
                    // deleting blocks bundle select too, and
                    // the bundle row shows the delete.
                    deleting = VoiceSelectGate.bundleSelectBlocked(
                        deletingKeys = deleting
                            .filterValues { it }.keys,
                        bundleId = VoiceCatalog.FEATURED_BUNDLE_ID,
                        bundlePackIds =
                            VoiceCatalog.featuredBundlePackIds,
                    ),
                    deleteWaiting = deleteWaiting[
                        VoiceCatalog.FEATURED_BUNDLE_ID
                    ] == true ||
                        VoiceCatalog.featuredBundlePackIds.any {
                            deleteWaiting[it] == true
                        },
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
                        deleteBundleModels = VoiceCatalog
                            .featuredBundleModels()
                            .filter {
                                it.id in installedIds ||
                                    it.id in orphanIds
                            }
                    },
                )
                }
            }

            legacyNote?.let { note ->
                item(key = "voice-legacy-note") {
                    SegmentedListColumn {
                        Preference(
                            shapes = ListItemDefaults
                                .segmentedShapes(0, 1),
                            title = note,
                            onClick = {},
                        )
                    }
                }
            }

            item(key = "voice-search") {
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

            }

            if (installedOptions.isNotEmpty()) {
                individualGroup("Installed", installedOptions)
            }
            if (availableOptions.isNotEmpty()) {
                individualGroup(
                    when {
                        installedOptions.isNotEmpty() ->
                            "Available to download"
                        searching || showAllLanguages ->
                            "All languages"
                        else -> "Top languages"
                    },
                    availableOptions,
                )
            }
            if (!searching) {
                item(key = "voice-show-all") {
                    SegmentedListColumn {
                        SegmentedListItem(
                            onClick = {
                                if (showAllLanguages) {
                                    // Collapse scrolls back to this
                                    // button (gate fix): shrinking
                                    // 73 rows to 10 otherwise left
                                    // the list clamped at a random
                                    // offset with the button lost.
                                    val collapsed = VoiceCatalog
                                        .topLanguageOptions(
                                            installedIds,
                                            selectedCode =
                                                selectedCode,
                                        )
                                    val inst = collapsed.count {
                                        VoiceCatalog
                                            .singleLanguageModel(it)
                                            ?.id in installedIds
                                    }
                                    val avail =
                                        collapsed.size - inst
                                    var index = 1 // mode
                                    if (mode == VoiceMode.OFFLINE &&
                                        !micGranted
                                    ) {
                                        index++
                                    }
                                    index++ // bundle
                                    if (legacyNote != null) index++
                                    index++ // search
                                    if (inst > 0) index += 2 + inst
                                    if (avail > 0) {
                                        index += 2 + avail
                                    }
                                    showAllLanguages = false
                                    scope.launch {
                                        voiceListState
                                            .animateScrollToItem(
                                                index,
                                            )
                                    }
                                } else {
                                    showAllLanguages = true
                                }
                            },
                            shapes = ListItemDefaults
                                .segmentedShapes(0, 1),
                            content = {
                                Text(
                                    if (showAllLanguages) {
                                        "Show top " +
                                            VoiceCatalog
                                                .TOP_LANGUAGE_COUNT +
                                            " only"
                                    } else {
                                        "Show all " +
                                            VoiceCatalog
                                                .singleLanguageOptions
                                                .size +
                                            " languages"
                                    },
                                )
                            },
                            trailingContent = {
                                androidx.compose.material3.Icon(
                                    imageVector = if (showAllLanguages) {
                                        LucideChevronUp
                                    } else {
                                        LucideChevronDown
                                    },
                                    contentDescription = null,
                                )
                            },
                        )
                    }
                }
            }
            if (searchedOptions.isEmpty() &&
                !VoiceCatalog.featuredBundleMatches(searchQuery)
            ) {
                item(key = "voice-no-match") {
                SegmentedListColumn {
                    Preference(
                        shapes = ListItemDefaults.segmentedShapes(0, 1),
                        title = "No voice language matches your search",
                        onClick = { searchQuery = "" },
                    )
                }
                }
            }

            downloadError?.let { err ->
                item(key = "voice-download-error") {
                SegmentedListColumn {
                    Preference(
                        shapes = ListItemDefaults.segmentedShapes(0, 1),
                        title = err,
                        onClick = { VoiceDownloadManager.clearError() },
                    )
                }
                }
            }

            item(key = "voice-storage-test") {
            SegmentedListColumn {
                var storageMb by remember { mutableStateOf(0L) }
                LaunchedEffect(refreshTick) {
                    storageMb = withContext(Dispatchers.IO) {
                        VoiceModelStore.storageUsedBytes(context) / 1_000_000
                    }
                }
                val count = if (helpersOrphan) 4 else 3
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
                        val selectedOption = VoiceCatalog
                            .individualOptionForSelection(
                                selectedLanguage,
                            )
                        val selected = VoiceCatalog
                            .modelForSelection(selectedLanguage)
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
                                        "Download " +
                                            (selectedOption
                                                ?.englishName
                                                ?: selected.englishName) +
                                            " voice first"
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
                        if (testFinalized &&
                            OfflineVoiceManager.isDetachedFinalizePending
                        ) {
                            Toast.makeText(
                                context,
                                "Finishing previous voice test",
                                Toast.LENGTH_SHORT,
                            ).show()
                            return@Preference
                        }
                        VoiceTestUiState.text.value = null
                        VoiceTestUiState.partial.value = ""
                        VoiceTestUiState.accumulated.value = ""
                        VoiceTestUiState.visiblePartial.value = ""
                        VoiceTestUiState.finalized.value = false
                        var testSessionId = -1
                        val transcriptGate =
                            VoiceTestUiState.gate.capture()
                        fun transcriptCurrent(): Boolean =
                            VoiceTestUiState.gate.isCurrent(
                                transcriptGate,
                            ) && VoiceTestUiState.sessionGuard
                                .isCurrent(testSessionId)
                        // Segments auto-append while listening continues,
                        // same as dictation into a field; stop appends
                        // the pending tail, cancel keeps finished
                        // segments and drops only the partial.
                        fun appendTest(segment: String) {
                            if (!transcriptCurrent()) return
                            val prepared = VoiceText.prepare(
                                listOf(segment),
                                VoiceTestUiState.accumulated.value.lastOrNull(),
                            ) ?: return
                            VoiceTestUiState.accumulated.value += prepared
                            VoiceTestUiState.partial.value = VoiceTestUiState.accumulated.value
                            VoiceTestUiState.visiblePartial.value = ""
                        }
                        val onTestPartial: (String) -> Unit = onPartial@{ partial ->
                            if (!transcriptCurrent()) {
                                return@onPartial
                            }
                            VoiceTestUiState.visiblePartial.value = partial
                            val prepared = VoiceText.prepare(
                                listOf(partial),
                                VoiceTestUiState.accumulated.value.lastOrNull(),
                            )
                            VoiceTestUiState.partial.value = if (prepared == null) {
                                VoiceTestUiState.accumulated.value
                            } else {
                                VoiceTestUiState.accumulated.value + prepared
                            }
                        }
                        val onTestFinal: (String) -> Unit = onFinal@{ text ->
                            if (!transcriptCurrent()) return@onFinal
                            if (VoiceTestUiState.finalized.value &&
                                VoiceTestUiState.visiblePartial.value.isNotBlank()
                            ) {
                                // Detached tail revises the visible
                                // partial already kept at finalize:
                                // suffix/revision only, never a
                                // duplicate append (gate round 3).
                                VoiceTestUiState.accumulated.value =
                                    VoiceDetachedTail.applyToAccumulated(
                                        VoiceTestUiState.accumulated.value,
                                        VoiceTestUiState.visiblePartial.value,
                                        text,
                                    )
                                VoiceTestUiState.partial.value = VoiceTestUiState.accumulated.value
                            } else {
                                appendTest(text)
                            }
                            VoiceTestUiState.finalized.value = false
                            VoiceTestUiState.visiblePartial.value = ""
                            VoiceTestUiState.text.value = VoiceTestUiState.accumulated.value
                                .ifBlank { "(nothing heard)" }
                            VoiceTestUiState.partial.value = ""
                        }
                        val onTestError: (String) -> Unit = onError@{ message ->
                            if (!transcriptCurrent()) return@onError
                            // Identity-guarded: a superseded test
                            // error never overwrites a newer test.
                            if (testSessionId < 0 ||
                                OfflineVoiceManager.isCurrentSession(
                                    testSessionId,
                                ) || VoiceTestUiState.finalized.value
                            ) {
                                // Keep the visible partial on error;
                                // it is what the user just said.
                                VoiceTestUiState.text.value = VoiceTestUiState.partial.value.ifBlank {
                                    VoiceTestUiState.accumulated.value.ifBlank { message }
                                }
                                VoiceTestUiState.partial.value = ""
                                VoiceTestUiState.finalized.value = false
                            }
                        }
                        // Stop-then-leave: the visible partial is
                        // the finished tail, kept exactly once; the
                        // detached final later revises it in place.
                        val onTestFinalize: () -> Unit = onFinalize@{
                            if (!transcriptCurrent()) return@onFinalize
                            VoiceTestUiState.accumulated.value = VoiceTestUiState.partial.value
                            VoiceTestUiState.finalized.value = true
                            VoiceTestUiState.text.value = VoiceTestUiState.accumulated.value
                                .ifBlank { "(nothing heard)" }
                            VoiceTestUiState.partial.value = ""
                        }
                        testSessionId = if (bundleReady) {
                            OfflineVoiceManager.startBundle(
                                context = context,
                                preferredLanguage = null,
                                onPartial = onTestPartial,
                                onSegment = ::appendTest,
                                onFinal = onTestFinal,
                                onCancelled = {
                                    if (transcriptCurrent()) {
                                        VoiceTestUiState.partial.value =
                                            VoiceTestUiState.accumulated.value
                                    }
                                },
                                onError = onTestError,
                                onFinalize = onTestFinalize,
                            )
                        } else {
                            OfflineVoiceManager.start(
                                context = context,
                                model = model!!,
                                preferredLanguage =
                                    selectedOption?.code,
                                onPartial = onTestPartial,
                                onSegment = ::appendTest,
                                onFinal = onTestFinal,
                                onCancelled = {
                                    if (transcriptCurrent()) {
                                        VoiceTestUiState.partial.value =
                                            VoiceTestUiState.accumulated.value
                                    }
                                },
                                onError = onTestError,
                                onFinalize = onTestFinalize,
                            )
                        }
                        VoiceTestUiState.sessionGuard.begin(
                            testSessionId,
                        )
                        if (testSessionId == -1) {
                            // Start refused without disturbing the
                            // live/detached session (validation
                            // before supersede, gate round 4 low).
                            Toast.makeText(
                                context,
                                "Voice is already listening",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                )
                if (helpersOrphan) {
                    Preference(
                        shapes = ListItemDefaults
                            .segmentedShapes(3, count),
                        icon = Icons.Default.Delete,
                        title = "Delete old voice helper files",
                        summary = "Frees the space used by helper " +
                            "models that are not installed. " +
                            "Downloading a language fetches " +
                            "them again.",
                        onClick = {
                            if (!VoiceDownloadManager
                                    .deleteLegacyHelpers(context)
                            ) {
                                Toast.makeText(
                                    context,
                                    "Wait for the download to " +
                                        "finish first",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                }
            }
            }
        }
    }
}

/**
 * Lucide chevron-down / chevron-up (ISC licence, lucide.dev),
 * drawn as inline vectors so no icon dependency is added:
 * 24x24, stroke 2, round caps and joins, paths
 * m6 9 6 6 6-6 and m18 15-6-6-6 6.
 */
private val LucideChevronDown: ImageVector by lazy {
    ImageVector.Builder(
        name = "lucide-chevron-down",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = PathData {
            moveTo(6f, 9f)
            lineTo(12f, 15f)
            lineTo(18f, 9f)
        },
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()
}

private val LucideChevronUp: ImageVector by lazy {
    ImageVector.Builder(
        name = "lucide-chevron-up",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = PathData {
            moveTo(18f, 15f)
            lineTo(12f, 9f)
            lineTo(6f, 15f)
        },
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()
}

/**
 * Compact row actions (Karn v1.5.3): icon buttons only, the same
 * 48 dp targets on the bundle card and every language row. The old
 * wide Download pill plus a wide delete button squeezed the text
 * column on phone width until each word sat on its own line.
 */
@Composable
private fun VoiceRowActions(
    // Language name for accessibility labels: 73 identical
    // "Download"/"Delete" buttons are indistinguishable to a
    // screen reader (gate round 10 low).
    label: String,
    progress: Float?,
    installed: Boolean,
    showDelete: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when {
            progress != null -> {
                IconButton(onClick = onCancel) {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Cancel $label voice download",
                    )
                }
            }
            installed -> {
                androidx.compose.material3.Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "$label voice installed",
                )
                IconButton(onClick = onDelete) {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete $label voice",
                    )
                }
            }
            else -> {
                FilledIconButton(onClick = onDownload) {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Download $label voice",
                    )
                }
                if (showDelete) {
                    IconButton(onClick = onDelete) {
                        androidx.compose.material3.Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete $label voice",
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceLanguageRow(
    model: VoiceLanguageModel,
    shapes: androidx.compose.material3.ListItemShapes,
    installed: Boolean,
    orphan: Boolean = false,
    selected: Boolean,
    progress: Float?,
    verifying: Boolean,
    deleting: Boolean = false,
    deleteWaiting: Boolean = false,
    displayTitle: String? = null,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    SegmentedListItem(
        // Select disabled while deleting (round 7/8 low): a pack
        // being removed must not become the selected voice.
        onClick = { if (installed && !deleting) onSelect() },
        shapes = shapes,
        verticalAlignment = Alignment.CenterVertically,
        leadingContent = {
            androidx.compose.material3.RadioButton(
                selected = installed && selected,
                onClick = if (installed && !deleting) {
                    onSelect
                } else {
                    null
                },
                enabled = installed && !deleting,
            )
        },
        content = {
            Text(
                displayTitle
                    ?: "${model.nativeName} · ${model.englishName}",
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            Column {
                Text(
                    when {
                        deleteWaiting -> "Waiting for voice to finish"
                        deleting -> "Deleting…"
                        verifying -> "Verifying…"
                        progress != null -> "Downloading ${(progress * 100).toInt()}%"
                        installed -> "Installed · ${model.sizeLabel}"
                        orphan -> "Old voice file found. Delete " +
                            "to free space, or download again · " +
                            model.sizeLabel
                        else -> model.sizeLabel
                    },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (deleting) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                    )
                } else if (progress != null) {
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
            VoiceRowActions(
                label = displayTitle ?: model.englishName,
                progress = progress,
                installed = installed,
                showDelete = orphan,
                onDownload = onDownload,
                onCancel = onCancel,
                onDelete = onDelete,
            )
        },
    )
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
    orphanIds: Set<String> = emptySet(),
    selected: Boolean,
    progress: Float?,
    verifying: Boolean,
    deleting: Boolean = false,
    deleteWaiting: Boolean = false,
    helpersInstalled: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val installed = VoiceCatalog.featuredBundleInstalled(installedIds)
    val partlyInstalled = !installed &&
        VoiceCatalog.featuredBundleDeleteModels(installedIds).isNotEmpty()
    val bundleOrphan = VoiceCatalog.featuredBundlePackIds
        .any { it in orphanIds }
    val sizeLabel = VoiceCatalog.featuredBundleSizeLabel(helpersInstalled)
    SegmentedListColumn(title = "Recommended") {
        SegmentedListItem(
            // Select disabled while deleting (round 7/8 low).
            onClick = { if (installed && !deleting) onSelect() },
            shapes = ListItemDefaults.segmentedShapes(0, 1),
            verticalAlignment = Alignment.CenterVertically,
            leadingContent = {
                androidx.compose.material3.RadioButton(
                    selected = installed && selected,
                    onClick = if (installed && !deleting) {
                        onSelect
                    } else {
                        null
                    },
                    enabled = installed && !deleting,
                )
            },
            content = {
                Text(
                    VoiceCatalog.FEATURED_BUNDLE_TITLE,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = {
                Column {
                    Text(
                        when {
                            deleteWaiting ->
                                "Waiting for voice to finish"
                            deleting -> "Deleting…"
                            verifying -> "Verifying…"
                            progress != null ->
                                "Downloading ${(progress * 100).toInt()}%"
                            installed -> "Installed · $sizeLabel"
                            partlyInstalled -> "Partly installed · $sizeLabel"
                            else -> sizeLabel
                        },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (deleting) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                        )
                    } else if (progress != null) {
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
                VoiceRowActions(
                    label = VoiceCatalog.FEATURED_BUNDLE_TITLE,
                    progress = progress,
                    installed = installed,
                    showDelete = partlyInstalled || bundleOrphan,
                    onDownload = onDownload,
                    onCancel = onCancel,
                    onDelete = onDelete,
                )
            },
        )
    }
}

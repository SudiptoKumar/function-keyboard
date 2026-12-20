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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import io.github.sudiptokumar.functionkeyboard.lib.compose.stringRes
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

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
    var testText by remember { mutableStateOf<String?>(null) }
    var testPartial by remember { mutableStateOf("") }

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

            SegmentedListColumn(
                title = stringRes(R.string.pref__voice__languages__title),
            ) {
                val models = VoiceCatalog.models
                // Reading refreshTick makes install/delete state recompose.
                @Suppress("UNUSED_EXPRESSION") refreshTick
                models.forEachIndexed { index, model ->
                    VoiceLanguageRow(
                        model = model,
                        shapes = ListItemDefaults.segmentedShapes(index, models.size),
                        installed = VoiceModelStore.isInstalled(context, model),
                        selected = selectedLanguage == model.id,
                        progress = downloadProgress[model.id],
                        verifying = verifying[model.id] == true,
                        onSelect = {
                            scope.launch { prefs.voice.language.set(model.id) }
                        },
                        onDownload = {
                            if (wifiOnly && model.totalBytes > 50_000_000 &&
                                !VoiceModelDownloader.isOnWifi(context)
                            ) {
                                Toast.makeText(
                                    context,
                                    "Wi-Fi only is on. Connect to Wi-Fi or turn it off below.",
                                    Toast.LENGTH_LONG,
                                ).show()
                                return@VoiceLanguageRow
                            }
                            downloadProgress[model.id] = 0f
                            downloadJobs[model.id] = scope.launch {
                                try {
                                    VoiceModelDownloader.download(
                                        model = model,
                                        targetDir = VoiceModelStore.modelDir(context, model),
                                    ) { progress ->
                                        when (progress) {
                                            is VoiceModelDownloader.Progress.Downloading -> {
                                                verifying[model.id] = false
                                                downloadProgress[model.id] = progress.fraction
                                            }
                                            VoiceModelDownloader.Progress.Verifying -> {
                                                verifying[model.id] = true
                                            }
                                        }
                                    }
                                    prefs.voice.language.set(model.id)
                                    Toast.makeText(
                                        context,
                                        "${model.englishName} voice installed",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                } catch (e: Exception) {
                                    downloadError =
                                        "Download failed: ${e.message ?: "check connection and retry"}"
                                    Toast.makeText(
                                        context,
                                        "Download failed: ${e.message ?: "check connection and retry"}",
                                        Toast.LENGTH_LONG,
                                    ).show()
                                } finally {
                                    downloadProgress.remove(model.id)
                                    verifying.remove(model.id)
                                    downloadJobs.remove(model.id)
                                    refreshTick++
                                }
                            }
                        },
                        onCancel = {
                            downloadJobs[model.id]?.cancel()
                            downloadJobs.remove(model.id)
                            downloadProgress.remove(model.id)
                            verifying.remove(model.id)
                        },
                        onDelete = {
                            VoiceModelStore.delete(context, model)
                            refreshTick++
                        },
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
                // Recompose storage total after install/delete.
                @Suppress("UNUSED_EXPRESSION") refreshTick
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
                        "size" to (VoiceModelStore.storageUsedBytes(context) / 1_000_000).toString(),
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
                        listening -> testPartial.ifBlank {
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
                        val model = VoiceCatalog.models
                            .firstOrNull { it.id == selectedLanguage }
                            ?.takeIf { VoiceModelStore.isInstalled(context, it) }
                            ?: VoiceCatalog.models.firstOrNull {
                                VoiceModelStore.isInstalled(context, it)
                            }
                        if (model == null) {
                            Toast.makeText(
                                context,
                                "Download a voice language first",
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
                        OfflineVoiceManager.start(
                            context = context,
                            model = model,
                            onPartial = { testPartial = it },
                            onFinal = { text ->
                                testText = text.ifBlank { "(nothing heard)" }
                                testPartial = ""
                            },
                            onError = { message ->
                                testText = message
                                testPartial = ""
                            },
                        )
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
                        installed -> "Installed · ${model.totalMb} MB · ${model.qualityLabel}"
                        else -> "${model.totalMb} MB · ${model.qualityLabel}"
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

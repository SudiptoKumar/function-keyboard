/*
 * Copyright (C) 2021-2026 The FlorisBoard Contributors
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

package io.github.sudiptokumar.functionkeyboard.app.settings.advanced

import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.core.app.ShareCompat
import androidx.core.content.FileProvider
import io.github.sudiptokumar.functionkeyboard.BuildConfig
import io.github.sudiptokumar.functionkeyboard.R
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceModel
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.app.LocalNavController
import io.github.sudiptokumar.functionkeyboard.app.components.FlorisBottomBar
import io.github.sudiptokumar.functionkeyboard.app.components.FlorisBottomBarPrimaryButton
import io.github.sudiptokumar.functionkeyboard.app.components.FlorisBottomBarSecondaryButton
import io.github.sudiptokumar.functionkeyboard.app.components.ScrollableScreenColumn
import io.github.sudiptokumar.functionkeyboard.app.components.SegmentedListColumn
import io.github.sudiptokumar.functionkeyboard.app.components.SegmentedRadioListItem
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ClipboardFileStorage
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ItemType
import io.github.sudiptokumar.functionkeyboard.ime.dictionary.DictionaryManager
import io.github.sudiptokumar.functionkeyboard.ime.extension.LocalExtensionController
import io.github.sudiptokumar.functionkeyboard.ime.io.FileRegistry
import io.github.sudiptokumar.functionkeyboard.ime.io.FlorisRef
import io.github.sudiptokumar.functionkeyboard.ime.io.LocalStorageController
import io.github.sudiptokumar.functionkeyboard.ime.io.createWorkspace
import io.github.sudiptokumar.functionkeyboard.ime.io.writeJson
import io.github.sudiptokumar.functionkeyboard.ime.io.zip
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction.LocalInteractionController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction.showLongToast
import io.github.sudiptokumar.functionkeyboard.inferFlorisApplication
import io.github.sudiptokumar.functionkeyboard.app.components.FlorisScreenNg
import dev.patrickgold.jetpref.datastore.runtime.AndroidAppDataStorage
import dev.patrickgold.jetpref.datastore.runtime.FileBasedStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import io.github.sudiptokumar.functionkeyboard.lib.android.writeFromFile
import io.github.sudiptokumar.functionkeyboard.lib.compose.stringRes

private enum class BackupDestination {
    FILE_SYS,
    SHARE_INTENT;
}

private data class BackupWorkspace(
    val workspaceRef: FlorisRef,
    val archiveRef: FlorisRef,
    val metadata: BackupArchiveMetadata,
)

@Composable
fun BackupScreen() {
    val context = LocalContext.current
    val extensionController = LocalExtensionController.current
    val interactionController = LocalInteractionController.current
    val navController = LocalNavController.current
    val storageController = LocalStorageController.current

    val scope = rememberCoroutineScope()
    val storage by storageController.activeStorage.collectAsState()

    var backupDestination by rememberSerializable { mutableStateOf(BackupDestination.FILE_SYS) }
    var backupFilesFilter by rememberSerializable { mutableStateOf(BackupArchiveFilter()) }

    val successMsg = stringRes(R.string.backup_and_restore__back_up__success)
    val failureMsg = stringRes(R.string.backup_and_restore__back_up__failure)
    var backupWorkspace by remember { mutableStateOf<BackupWorkspace?>(null) }

    // Sweep stale share workspaces on screen entry (gate fix):
    // no timer; the marked current share is kept until the next
    // sweep after its chooser result.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            ShareWorkspaceSweeper.sweep(
                File(context.cacheDir, "workspaces"),
            )
        }
    }

    // Chooser result unmarks the share; the file itself stays
    // until the next sweep, because the receiving app may read
    // it after the chooser returns.
    val shareChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = { ShareWorkspaceSweeper.clearCurrent() },
    )
    val backUpToFileSystemLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
        onResult = { uri ->
            if (uri == null) {
                return@rememberLauncherForActivityResult
            }
            val workspace = backupWorkspace ?: return@rememberLauncherForActivityResult
            backupWorkspace = null
            scope.launch {
                try {
                    val (_, archivePath) = storage.resolve(workspace.archiveRef)
                    context.contentResolver.writeFromFile(uri, archivePath.toFile())
                    interactionController.showLongToast(successMsg)
                    navController.popBackStack()
                } catch (e: Throwable) {
                    interactionController.showLongToast(failureMsg, "error_message" to e.message)
                    backupWorkspace = null
                } finally {
                    storage.deleteRecursively(workspace.workspaceRef)
                }
            }
        },
    )

    suspend fun prepareBackupWorkspace(filter: BackupArchiveFilter): BackupWorkspace {
        val workspaceRef = storage.createWorkspace()
        val backupDirRef = workspaceRef.subRef(BackupDefaults.ARCHIVE_DIR_NAME)
        if (filter.inclPrefs) {
            val prefRef = backupDirRef
                .subRef(AndroidAppDataStorage.JETPREF_DIR_NAME)
                .subRef("${FlorisPreferenceModel.NAME}.${AndroidAppDataStorage.JETPREF_FILE_EXT}")
            val (_, prefPath) = storage.resolve(prefRef)
            FlorisPreferenceStore.export(FileBasedStorage(prefPath.toString())).getOrThrow()
        }
        if (filter.inclPersonalDictionary) {
            // Personal dictionary lives in its own Room database, outside
            // the preference datastore, so export it explicitly using the
            // same combined-list format as the dictionary settings screen.
            // Skipped silently if the personal dictionary is disabled.
            val dictionaryManager = DictionaryManager.default()
            dictionaryManager.loadUserDictionariesIfNecessary()
            dictionaryManager.florisUserDictionaryDatabase()?.let { db ->
                val dictRef = backupDirRef.subRef(BackupDefaults.PERSONAL_DICTIONARY_FILE_NAME)
                val (_, dictPath) = storage.resolve(dictRef)
                db.exportCombinedList(context, Uri.fromFile(dictPath.toFile()))
            }
        }
        if (filter.includesAnyExtension()) {
            extensionController.backup(
                backupDirRef = backupDirRef,
                filter = filter,
            )
        }

        if (backupFilesFilter.inclClipboard() != ToggleableState.Off) {
            val clipboardManager = context.inferFlorisApplication().clipboardManager.value
            // Sensitive clips never enter a backup archive
            // (v1.5.4), even when clipboard history is ticked.
            val clipboardHistory = BackupExportSafety
                .excludeSensitive(
                    clipboardManager.currentHistory.all,
                ) { it.isSensitive }
            val clipboardFilesRef = backupDirRef.subRef("clipboard")
            storage.mkdirs(clipboardFilesRef)
            if (backupFilesFilter.inclClipboardTextItems) {
                val itemsRef = clipboardFilesRef.subRef(BackupDefaults.CLIPBOARD_TEXT_ITEMS_JSON_NAME)
                storage.writeJson(itemsRef, clipboardHistory.filter { it.type == ItemType.TEXT })
            }
            if (backupFilesFilter.inclClipboardImageItems) {
                val itemsRef = clipboardFilesRef.subRef(BackupDefaults.CLIPBOARD_IMAGES_JSON_NAME)
                storage.writeJson(itemsRef, clipboardHistory.filter { it.type == ItemType.IMAGE })
                for (item in clipboardHistory.filter { it.type == ItemType.IMAGE }) {
                    val id = ContentUris.parseId(item.uri!!)
                    ClipboardFileStorage.getFileForId(context, id).copyTo(
                        clipboardFilesRef.subRef("${ClipboardFileStorage.CLIPBOARD_FILES_PATH}/$id").let { ref ->
                            val (_, path) = storage.resolve(ref)
                            path.toFile()
                        }
                    )
                }
            }
            if (backupFilesFilter.inclClipboardVideoItems) {
                val itemsRef = clipboardFilesRef.subRef(BackupDefaults.CLIPBOARD_VIDEO_JSON_NAME)
                storage.writeJson(itemsRef, clipboardHistory.filter { it.type == ItemType.VIDEO })
                for (item in clipboardHistory.filter { it.type == ItemType.VIDEO }) {
                    val id = ContentUris.parseId(item.uri!!)
                    ClipboardFileStorage.getFileForId(context, id).copyTo(
                        clipboardFilesRef.subRef("${ClipboardFileStorage.CLIPBOARD_FILES_PATH}/$id").let { ref ->
                            val (_, path) = storage.resolve(ref)
                            path.toFile()
                        }
                    )
                }
            }
        }
        val metadata = BackupArchiveMetadata(
            packageName = BuildConfig.APPLICATION_ID,
            versionCode = BuildConfig.VERSION_CODE,
            versionName = BuildConfig.VERSION_NAME,
            timestamp = System.currentTimeMillis(),
        )
        val metadataRef = backupDirRef.subRef(BackupDefaults.METADATA_JSON_NAME)
        storage.writeJson(metadataRef, metadata)
        val archiveRef = workspaceRef.subRef(BackupDefaults.defaultFileName(metadata))
        storage.zip(backupDirRef, archiveRef)
        return BackupWorkspace(workspaceRef, archiveRef, metadata)
    }

    suspend fun prepareAndPerformBackup() {
        try {
            val workspace = prepareBackupWorkspace(backupFilesFilter)
            when (backupDestination) {
                BackupDestination.FILE_SYS -> {
                    backupWorkspace = workspace
                    backUpToFileSystemLauncher.launch(workspace.archiveRef.okioPathName)
                }
                BackupDestination.SHARE_INTENT -> {
                    val (_, path) = storage.resolve(workspace.archiveRef)
                    val uri =
                        FileProvider.getUriForFile(context, BackupDefaults.FILE_PROVIDER_AUTHORITY, path.toFile())
                    val shareIntent = ShareCompat.IntentBuilder(context)
                        .setStream(uri)
                        .setType(FileRegistry.BackupArchive.mediaType)
                        .createChooserIntent()
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    // No delete timer (gate fix): mark this share
                    // current and keep it until the next sweep
                    // (app start or backup-screen entry) after the
                    // chooser result. A slow receiver never loses
                    // the file mid-read.
                    val workspaceDir = storage
                        .resolve(workspace.workspaceRef)
                        .second.toFile()
                    ShareWorkspaceSweeper.markCurrent(workspaceDir)
                    shareChooserLauncher.launch(shareIntent)
                }
            }
        } catch (e: Throwable) {
            interactionController.showLongToast(failureMsg, "error_message" to e.message)
        }
    }

    FlorisScreenNg(
        title = stringRes(R.string.backup_and_restore__back_up__title),
        previewFieldVisible = false,
        bottomBar = {
            FlorisBottomBar {
                Spacer(Modifier.weight(1f))
                FlorisBottomBarSecondaryButton(
                    onClick = {
                        navController.popBackStack()
                    },
                    text = stringRes(R.string.action__cancel),
                )
                FlorisBottomBarPrimaryButton(
                    onClick = {
                        scope.launch { prepareAndPerformBackup() }
                    },
                    text = stringRes(R.string.action__back_up),
                    enabled = backupFilesFilter.atLeastOneSelected(),
                )
            }
        },
    ) { contentPadding ->
        ScrollableScreenColumn(contentPadding) {
            SegmentedListColumn(title = stringRes(R.string.backup_and_restore__back_up__destination)) {
                val count = 2
                SegmentedRadioListItem(
                    onClick = {
                        backupDestination = BackupDestination.FILE_SYS
                    },
                    selected = backupDestination == BackupDestination.FILE_SYS,
                    shapes = ListItemDefaults.segmentedShapes(0, count),
                    content = { Text(stringRes(R.string.backup_and_restore__back_up__destination_file_sys)) },
                )
                SegmentedRadioListItem(
                    onClick = {
                        backupDestination = BackupDestination.SHARE_INTENT
                    },
                    selected = backupDestination == BackupDestination.SHARE_INTENT,
                    shapes = ListItemDefaults.segmentedShapes(1, count),
                    content = { Text(stringRes(R.string.backup_and_restore__back_up__destination_share_intent)) },
                )
            }
            SegmentedListColumn {
                androidx.compose.material3.SegmentedListItem(
                    onClick = {},
                    shapes = ListItemDefaults.segmentedShapes(0, 1),
                    content = {
                        Text(BackupExportSafety.UNENCRYPTED_WARNING)
                    },
                )
            }
            BackupArchiveFilterColumn(
                filter = backupFilesFilter,
                onUpdateFilter = { backupFilesFilter = it },
                title = stringRes(R.string.backup_and_restore__back_up__files),
            )
        }
    }
}

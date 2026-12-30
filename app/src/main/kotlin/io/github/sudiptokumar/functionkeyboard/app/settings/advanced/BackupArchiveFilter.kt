/*
 * Copyright (C) 2026 The FlorisBoard Contributors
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

import androidx.compose.material3.ListItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.state.ToggleableState
import io.github.sudiptokumar.functionkeyboard.R
import io.github.sudiptokumar.functionkeyboard.app.components.CheckboxListItem
import io.github.sudiptokumar.functionkeyboard.app.components.SegmentedListColumn
import io.github.sudiptokumar.functionkeyboard.app.components.TriStateCheckboxListItem
import io.github.sudiptokumar.functionkeyboard.ime.extension.ExtensionType
import kotlinx.serialization.Serializable
import java.io.File
import io.github.sudiptokumar.functionkeyboard.lib.compose.stringRes

@Serializable
data class BackupArchiveFilter(
    val inclPrefs: Boolean = true,
    val inclThemeExtensions: Boolean = true,
    val inclKeyboard3Extensions: Boolean = true,
    val inclClipboardTextItems: Boolean = false,
    val inclClipboardImageItems: Boolean = false,
    val inclClipboardVideoItems: Boolean = false,
    val inclPersonalDictionary: Boolean = true,
) {
    fun inclClipboard(): ToggleableState {
        return when {
            inclClipboardTextItems && inclClipboardImageItems && inclClipboardVideoItems -> {
                ToggleableState.On
            }
            inclClipboardTextItems || inclClipboardImageItems || inclClipboardVideoItems -> {
                ToggleableState.Indeterminate
            }
            else -> {
                ToggleableState.Off
            }
        }
    }

    fun includesAnyExtension(): Boolean {
        return inclThemeExtensions || inclKeyboard3Extensions
    }

    fun includes(type: ExtensionType): Boolean {
        return when (type) {
            ExtensionType.THEME -> inclThemeExtensions
            ExtensionType.KEYBOARD3 -> inclKeyboard3Extensions
        }
    }

    fun atLeastOneSelected(): Boolean {
        return inclPrefs ||
            inclThemeExtensions ||
            inclKeyboard3Extensions ||
            inclClipboardTextItems ||
            inclClipboardImageItems ||
            inclClipboardVideoItems ||
            inclPersonalDictionary
    }
}

@Composable
fun BackupArchiveFilterColumn(
    filter: BackupArchiveFilter,
    onUpdateFilter: (BackupArchiveFilter) -> Unit,
    title: String,
) {
    SegmentedListColumn(title = title) {
        val count = 8
        CheckboxListItem(
            onClick = {
                val newFilter = filter.copy(
                    inclPrefs = !filter.inclPrefs,
                )
                onUpdateFilter(newFilter)
            },
            shapes = ListItemDefaults.segmentedShapes(0, count),
            checked = filter.inclPrefs,
            text = stringRes(R.string.backup_and_restore__back_up__files_jetpref_datastore),
        )
        CheckboxListItem(
            onClick = {
                val newFilter = filter.copy(
                    inclThemeExtensions = !filter.inclThemeExtensions,
                )
                onUpdateFilter(newFilter)
            },
            shapes = ListItemDefaults.segmentedShapes(2, count),
            checked = filter.inclThemeExtensions,
            text = stringRes(R.string.backup_and_restore__back_up__files_ime_theme),
        )
        CheckboxListItem(
            onClick = {
                val newFilter = filter.copy(
                    inclKeyboard3Extensions = !filter.inclKeyboard3Extensions,
                )
                onUpdateFilter(newFilter)
            },
            shapes = ListItemDefaults.segmentedShapes(1, count),
            checked = filter.inclKeyboard3Extensions,
            text = stringRes(R.string.backup_and_restore__back_up__files_ime_keyboard),
        )
        CheckboxListItem(
            onClick = {
                val newFilter = filter.copy(
                    inclPersonalDictionary = !filter.inclPersonalDictionary,
                )
                onUpdateFilter(newFilter)
            },
            shapes = ListItemDefaults.segmentedShapes(3, count),
            checked = filter.inclPersonalDictionary,
            text = stringRes(R.string.backup_and_restore__back_up__files_personal_dictionary),
        )
        TriStateCheckboxListItem(
            onClick = {
                val inclClipboard = filter.inclClipboard()
                val newFilter = if (inclClipboard == ToggleableState.On) {
                    filter.copy(
                        inclClipboardTextItems = false,
                        inclClipboardImageItems = false,
                        inclClipboardVideoItems = false,
                    )
                } else {
                    filter.copy(
                        inclClipboardTextItems = true,
                        inclClipboardImageItems = true,
                        inclClipboardVideoItems = true,
                    )
                }
                onUpdateFilter(newFilter)
            },
            shapes = ListItemDefaults.segmentedShapes(4, count),
            state = filter.inclClipboard(),
            text = stringRes(R.string.backup_and_restore__back_up__files_clipboard_history),
        )
        CheckboxListItem(
            onClick = {
                val newFilter = filter.copy(
                    inclClipboardTextItems = !filter.inclClipboardTextItems,
                )
                onUpdateFilter(newFilter)
            },
            shapes = ListItemDefaults.segmentedShapes(5, count),
            checked = filter.inclClipboardTextItems,
            text = stringRes(R.string.backup_and_restore__back_up__files_clipboard_history__clipboard_text_items),
            isSecondaryListItem = true,
        )
        CheckboxListItem(
            onClick = {
                val newFilter = filter.copy(
                    inclClipboardImageItems = !filter.inclClipboardImageItems,
                )
                onUpdateFilter(newFilter)
            },
            shapes = ListItemDefaults.segmentedShapes(6, count),
            checked = filter.inclClipboardImageItems,
            text = stringRes(R.string.backup_and_restore__back_up__files_clipboard_history__clipboard_image_items),
            isSecondaryListItem = true,
        )
        CheckboxListItem(
            onClick = {
                val newFilter = filter.copy(
                    inclClipboardVideoItems = !filter.inclClipboardVideoItems,
                )
                onUpdateFilter(newFilter)
            },
            shapes = ListItemDefaults.segmentedShapes(7, count),
            checked = filter.inclClipboardVideoItems,
            text = stringRes(R.string.backup_and_restore__back_up__files_clipboard_history__clipboard_video_items),
            isSecondaryListItem = true,
        )

    }
}

/**
 * Backup export safety (v1.5.4, unit-tested): sensitive clipboard
 * items (passwords and other clips Android or the user marked
 * sensitive) are never written into a backup archive, even when
 * the user ticks clipboard history. The archive itself is a plain
 * unencrypted zip, which the backup screen states plainly.
 */
object BackupExportSafety {
    const val UNENCRYPTED_WARNING =
        "This backup file is not encrypted. Anyone with the file " +
            "can read what is inside. Sensitive clipboard items " +
            "are left out."

    fun <T> excludeSensitive(
        items: List<T>,
        isSensitive: (T) -> Boolean,
    ): List<T> = items.filterNot(isSensitive)
}

/**
 * Share-workspace cleanup (gate fix, unit-tested).
 *
 * The old code deleted the shared backup zip on a 120 s timer:
 * a slow receiver (or a user who left the chooser open) lost the
 * file mid-read, and a killed process left it in cache forever.
 * Now there is no timer. The current share is marked and kept;
 * stale workspaces are swept on app start and on backup-screen
 * entry. The chooser result only unmarks the share (the receiver
 * may still be reading), so the next sweep reclaims it.
 */
object ShareWorkspaceSweeper {
    @Volatile
    private var currentName: String? = null

    fun markCurrent(workspaceDir: File) {
        currentName = workspaceDir.name
    }

    fun clearCurrent() {
        currentName = null
    }

    fun current(): String? = currentName

    /**
     * Deletes every child of [workspacesDir] except the marked
     * current share. Returns how many were removed.
     */
    fun sweep(workspacesDir: File): Int {
        val children = workspacesDir.listFiles() ?: return 0
        var removed = 0
        for (child in children) {
            if (child.name == currentName) continue
            if (child.deleteRecursively()) removed++
        }
        return removed
    }
}

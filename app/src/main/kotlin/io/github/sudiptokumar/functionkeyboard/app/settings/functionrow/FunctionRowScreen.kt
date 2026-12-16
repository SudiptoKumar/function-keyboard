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

package io.github.sudiptokumar.functionkeyboard.app.settings.functionrow

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.material.ui.JetPrefAlertDialog
import io.github.sudiptokumar.functionkeyboard.R
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.app.LocalNavController
import io.github.sudiptokumar.functionkeyboard.app.Routes
import io.github.sudiptokumar.functionkeyboard.app.components.FlorisScreenNg
import io.github.sudiptokumar.functionkeyboard.app.components.ScrollableScreenColumn
import io.github.sudiptokumar.functionkeyboard.app.components.SegmentedListColumn
import io.github.sudiptokumar.functionkeyboard.app.components.SpotlightSwitchPreference
import io.github.sudiptokumar.functionkeyboard.app.components.SpotlightText
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.FunctionKey
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.FunctionRowArrangement
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.MacroPresetPack
import io.github.sudiptokumar.functionkeyboard.lib.compose.FlorisIconButton
import io.github.sudiptokumar.functionkeyboard.lib.compose.stringRes
import kotlinx.coroutines.launch

/**
 * Function row settings, grouped so every item explains itself (Karn,
 * v1.2.0, circled the preset list and the reset icon: "What all this?"):
 * 1. Function keys — the core Esc/Tab/Ctrl/.../F1-F12 keys.
 * 2. Preset packs — optional insert-text keys (Git/Terminal/Markdown/
 *    Coding), off by default; individual keys only appear when the pack
 *    is expanded with "Show keys", never as one giant mystery list.
 * 3. Custom macros — the user's own keys.
 * Reset is a labeled text button with a confirm dialog saying exactly
 * what it does (custom macros are kept).
 */
@Composable
fun FunctionRowScreen() {
    val prefs by FlorisPreferenceStore
    val scope = rememberCoroutineScope()
    val navController = LocalNavController.current

    val functionRowEnabled by prefs.functionRow.enabled.collectAsState()
    val arrangement by prefs.functionRow.arrangement.collectAsState()
    val entries = arrangement.sanitized().entries
    val coreEntries = entries.withIndex().filter { it.value.key?.pack == null }
    val resetBtnEnabled by remember {
        derivedStateOf {
            !functionRowEnabled || arrangement != FunctionRowArrangement.Default
        }
    }
    var resetRequested by remember { mutableStateOf(false) }
    var expandedPack by remember { mutableStateOf<MacroPresetPack?>(null) }

    val title = stringRes(R.string.settings__function_row__title)
    val moveUpDescription = stringRes(R.string.function_row__move_up__content_description)
    val moveDownDescription = stringRes(R.string.function_row__move_down__content_description)

    @Composable
    fun KeyPreference(
        index: Int,
        entry: FunctionRowArrangement.Entry,
        functionKey: FunctionKey,
        shapeIndex: Int,
        shapeCount: Int,
    ) {
        Preference(
            shapes = ListItemDefaults.segmentedShapes(shapeIndex, shapeCount),
            title = functionKey.label,
            summary = functionKey.description,
            onClick = {
                scope.launch {
                    prefs.functionRow.arrangement.set(
                        arrangement.withVisibility(functionKey, !entry.visible),
                    )
                }
            },
            enabledIf = { functionRowEnabled },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FlorisIconButton(
                        modifier = Modifier.semantics {
                            contentDescription = moveUpDescription
                        },
                        onClick = {
                            scope.launch {
                                prefs.functionRow.arrangement.set(
                                    arrangement.moved(index, -1),
                                )
                            }
                        },
                        icon = Icons.Default.KeyboardArrowUp,
                        iconColor = MaterialTheme.colorScheme.primary,
                        iconModifier = Modifier.size(ButtonDefaults.IconSize),
                        enabled = functionRowEnabled && index > 0,
                    )
                    FlorisIconButton(
                        modifier = Modifier.semantics {
                            contentDescription = moveDownDescription
                        },
                        onClick = {
                            scope.launch {
                                prefs.functionRow.arrangement.set(
                                    arrangement.moved(index, 1),
                                )
                            }
                        },
                        icon = Icons.Default.KeyboardArrowDown,
                        iconColor = MaterialTheme.colorScheme.primary,
                        iconModifier = Modifier.size(ButtonDefaults.IconSize),
                        enabled = functionRowEnabled && index + 1 < entries.size,
                    )
                    Switch(
                        checked = entry.visible,
                        onCheckedChange = null,
                        enabled = functionRowEnabled,
                    )
                }
            },
        )
    }

    FlorisScreenNg(
        title = title,
        previewFieldVisible = true,
        actions = {
            TextButton(
                onClick = { resetRequested = true },
                enabled = resetBtnEnabled,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Text(text = stringRes(R.string.action__reset))
            }
        },
    ) { contentPadding ->
        ScrollableScreenColumn(contentPadding) {
            SpotlightText(
                text = stringRes(R.string.settings__function_row__spotlight_text),
            )

            SpotlightSwitchPreference(
                prefs.functionRow.enabled,
                title = stringRes(R.string.pref__function_row__enabled__label),
            )

            SegmentedListColumn(
                title = stringRes(R.string.pref__function_row__keys_group__label),
            ) {
                Text(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    text = stringRes(R.string.pref__function_row__keys_group__summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                for ((shapeIndex, indexedEntry) in coreEntries.withIndex()) {
                    val (index, entry) = indexedEntry
                    val functionKey = entry.key ?: continue
                    key(entry.id) {
                        KeyPreference(index, entry, functionKey, shapeIndex, coreEntries.size)
                    }
                }
            }

            SegmentedListColumn(
                title = stringRes(R.string.pref__function_row__macro_packs_group__label),
            ) {
                Text(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    text = stringRes(R.string.pref__function_row__macro_packs_group__summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                for ((index, pack) in MacroPresetPack.entries.withIndex()) {
                    val packVisible = arrangement.isPackVisible(pack)
                    val expanded = expandedPack == pack
                    key(pack) {
                        Preference(
                            shapes = ListItemDefaults.segmentedShapes(
                                index,
                                MacroPresetPack.entries.size,
                            ),
                            title = pack.title,
                            summary = pack.summary,
                            onClick = {
                                scope.launch {
                                    prefs.functionRow.arrangement.set(
                                        arrangement.withPackVisibility(pack, !packVisible),
                                    )
                                }
                            },
                            enabledIf = { functionRowEnabled },
                            trailing = {
                                Switch(
                                    checked = packVisible,
                                    onCheckedChange = null,
                                    enabled = functionRowEnabled,
                                )
                            },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = {
                                    expandedPack = if (expanded) null else pack
                                },
                                modifier = Modifier.semantics {
                                    contentDescription =
                                        if (expanded) {
                                            "Hide ${pack.title} keys"
                                        } else {
                                            "Show ${pack.title} keys"
                                        }
                                },
                            ) {
                                Text(
                                    text = stringRes(
                                        if (expanded) {
                                            R.string.pref__function_row__pack_hide_keys
                                        } else {
                                            R.string.pref__function_row__pack_show_keys
                                        },
                                    ),
                                )
                                Icon(
                                    imageVector = if (expanded) {
                                        Icons.Default.KeyboardArrowUp
                                    } else {
                                        Icons.Default.KeyboardArrowDown
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(ButtonDefaults.IconSize),
                                )
                            }
                        }
                        if (expanded) {
                            val packEntries = entries.withIndex()
                                .filter { it.value.key?.pack == pack }
                            for ((shapeIndex, indexedEntry) in packEntries.withIndex()) {
                                val (entryIndex, entry) = indexedEntry
                                val functionKey = entry.key ?: continue
                                key(entry.id) {
                                    KeyPreference(
                                        entryIndex,
                                        entry,
                                        functionKey,
                                        shapeIndex,
                                        packEntries.size,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            SegmentedListColumn(
                title = stringRes(R.string.pref__function_row__custom_macros_group__label),
            ) {
                Preference(
                    shapes = ListItemDefaults.segmentedShapes(0, 1),
                    title = stringRes(R.string.settings__custom_macros__title),
                    summary = stringRes(R.string.pref__function_row__custom_macros__summary),
                    onClick = {
                        navController.navigate(Routes.Settings.FunctionRow.CustomMacros)
                    },
                    enabledIf = { functionRowEnabled },
                )
            }

            if (resetRequested) {
                JetPrefAlertDialog(
                    title = stringRes(R.string.pref__function_row__reset_confirm_title),
                    confirmLabel = stringRes(R.string.action__reset),
                    confirmColors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    onConfirm = {
                        scope.launch {
                            prefs.functionRow.enabled.reset()
                            prefs.functionRow.arrangement.reset()
                            resetRequested = false
                        }
                    },
                    dismissLabel = stringRes(R.string.action__cancel),
                    onDismiss = { resetRequested = false },
                ) {
                    Text(text = stringRes(R.string.pref__function_row__reset_confirm_message))
                }
            }
        }
    }
}

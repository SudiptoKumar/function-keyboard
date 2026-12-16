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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.Preference
import io.github.sudiptokumar.functionkeyboard.R
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.app.components.FlorisScreenNg
import io.github.sudiptokumar.functionkeyboard.app.components.ScrollableScreenColumn
import io.github.sudiptokumar.functionkeyboard.app.components.SegmentedListColumn
import io.github.sudiptokumar.functionkeyboard.app.components.SpotlightText
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.CustomMacro
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.CustomMacroError
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.CustomMacroStep
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.CustomMacros
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.MacroStepKey
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.MacroStepKeys
import io.github.sudiptokumar.functionkeyboard.ime.functionrow.ModifierKey
import io.github.sudiptokumar.functionkeyboard.lib.compose.stringRes
import java.util.UUID
import kotlinx.coroutines.launch

/**
 * Editor for custom macros: list of the user's macros with enable
 * toggle, edit and delete, plus the create/edit form (label, insert
 * text or modifier checkboxes + key dropdown + add step, removable
 * steps, save). Enabled macros appear at the end of the function row.
 */
@Composable
fun CustomMacrosScreen() {
    val prefs by FlorisPreferenceStore
    val scope = rememberCoroutineScope()

    val customMacros by prefs.functionRow.customMacros.collectAsState()
    val macros = customMacros.sanitized().macros

    // Form state. editingId == null creates a new macro; otherwise the
    // macro with that id is replaced in place on save.
    var editingId by remember { mutableStateOf<String?>(null) }
    var label by remember { mutableStateOf("") }
    var insertText by remember { mutableStateOf("") }
    val steps = remember { mutableStateListOf<CustomMacroStep>() }
    var selectedModifiers by remember { mutableStateOf<Set<ModifierKey>>(emptySet()) }
    var selectedKey by remember { mutableStateOf(MacroStepKeys.all.first()) }
    var errorRes by remember { mutableStateOf<Int?>(null) }

    fun resetForm() {
        editingId = null
        label = ""
        insertText = ""
        steps.clear()
        selectedModifiers = emptySet()
        errorRes = null
    }

    fun startEditing(macro: CustomMacro) {
        editingId = macro.id
        label = macro.label
        insertText = macro.insertText.orEmpty()
        steps.clear()
        steps.addAll(macro.steps)
        selectedModifiers = emptySet()
        errorRes = null
    }

    fun saveMacro() {
        if (insertText.isNotEmpty() && steps.isNotEmpty()) {
            errorRes = R.string.custom_macros__error__both_actions
            return
        }
        val existing = macros.firstOrNull { it.id == editingId }
        val macro = CustomMacro(
            id = editingId ?: UUID.randomUUID().toString(),
            label = label.trim(),
            insertText = insertText.takeIf { it.isNotEmpty() },
            steps = steps.toList(),
            enabled = existing?.enabled ?: true,
        )
        val error = customMacros.validate(macro)
        if (error != null) {
            errorRes = when (error) {
                CustomMacroError.LABEL_EMPTY -> R.string.custom_macros__error__label_empty
                CustomMacroError.LABEL_TOO_LONG -> R.string.custom_macros__error__label_too_long
                CustomMacroError.INSERT_TEXT_TOO_LONG ->
                    R.string.custom_macros__error__insert_text_too_long
                CustomMacroError.NO_ACTION -> R.string.custom_macros__error__no_action
                CustomMacroError.TOO_MANY_STEPS -> R.string.custom_macros__error__too_many_steps
                CustomMacroError.UNKNOWN_KEY -> R.string.custom_macros__error__unknown_key
                CustomMacroError.TOO_MANY_MACROS -> R.string.custom_macros__error__too_many_macros
            }
            return
        }
        scope.launch {
            prefs.functionRow.customMacros.set(customMacros.withSaved(macro))
        }
        resetForm()
    }

    FlorisScreenNg(
        title = stringRes(R.string.settings__custom_macros__title),
        previewFieldVisible = true,
    ) { contentPadding ->
        ScrollableScreenColumn(contentPadding) {
            SpotlightText(
                text = stringRes(R.string.settings__custom_macros__spotlight_text),
            )

            SegmentedListColumn(
                title = stringRes(R.string.custom_macros__your_macros__label),
            ) {
                if (macros.isEmpty()) {
                    Text(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                        text = stringRes(R.string.custom_macros__empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                for ((index, macro) in macros.withIndex()) {
                    key(macro.id) {
                        Preference(
                            shapes = ListItemDefaults.segmentedShapes(index, macros.size),
                            title = macro.label,
                            summary = macro.summaryText(),
                            onClick = { startEditing(macro) },
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { startEditing(macro) }) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = stringRes(
                                                R.string.custom_macros__edit,
                                            ),
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            if (editingId == macro.id) resetForm()
                                            scope.launch {
                                                prefs.functionRow.customMacros.set(
                                                    customMacros.without(macro.id),
                                                )
                                            }
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = stringRes(
                                                R.string.custom_macros__delete,
                                            ),
                                        )
                                    }
                                    Switch(
                                        checked = macro.enabled,
                                        onCheckedChange = { enabled ->
                                            scope.launch {
                                                prefs.functionRow.customMacros.set(
                                                    customMacros.withEnabled(macro.id, enabled),
                                                )
                                            }
                                        },
                                    )
                                }
                            },
                        )
                    }
                }
            }

            SegmentedListColumn(
                title = stringRes(
                    if (editingId == null) {
                        R.string.custom_macros__create__label
                    } else {
                        R.string.custom_macros__edit__label
                    },
                ),
            ) {
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = label,
                    onValueChange = {
                        label = it.take(CustomMacros.MAX_LABEL_LENGTH)
                        errorRes = null
                    },
                    label = { Text(text = stringRes(R.string.custom_macros__label__label)) },
                    supportingText = {
                        Text(text = stringRes(R.string.custom_macros__label__hint))
                    },
                    singleLine = true,
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = insertText,
                    onValueChange = {
                        insertText = it
                        errorRes = null
                    },
                    label = {
                        Text(text = stringRes(R.string.custom_macros__insert_text__label))
                    },
                    supportingText = {
                        Text(text = stringRes(R.string.custom_macros__insert_text__hint))
                    },
                    minLines = 2,
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = stringRes(R.string.custom_macros__steps__label),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringRes(R.string.custom_macros__steps__hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                for ((index, step) in steps.withIndex()) {
                    key(index, step) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                modifier = Modifier.weight(1f),
                                text = "${index + 1}. ${step.displayText()}",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            IconButton(
                                onClick = {
                                    steps.removeAt(index)
                                    errorRes = null
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringRes(
                                        R.string.custom_macros__remove_step,
                                    ),
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                // Modifier checkboxes, two per row so the four stay
                // symmetrical on narrow screens.
                for (rowModifiers in ModifierKey.entries.chunked(2)) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        for (modifier in rowModifiers) {
                            val checked = modifier in selectedModifiers
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(role = Role.Checkbox) {
                                        selectedModifiers = if (checked) {
                                            selectedModifiers - modifier
                                        } else {
                                            selectedModifiers + modifier
                                        }
                                    }
                                    .semantics {
                                        contentDescription = modifier.displayName()
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isChecked ->
                                        selectedModifiers = if (isChecked) {
                                            selectedModifiers + modifier
                                        } else {
                                            selectedModifiers - modifier
                                        }
                                    },
                                )
                                Text(text = modifier.displayName())
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MacroKeyDropdown(
                        modifier = Modifier.weight(1f),
                        selectedKey = selectedKey,
                        onKeySelected = { selectedKey = it },
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            if (steps.size >= CustomMacros.MAX_STEPS) {
                                errorRes = R.string.custom_macros__error__too_many_steps
                            } else {
                                steps.add(
                                    CustomMacroStep.of(selectedModifiers, selectedKey),
                                )
                                errorRes = null
                            }
                        },
                    ) {
                        Icon(
                            modifier = Modifier.size(18.dp),
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = stringRes(R.string.custom_macros__add_step))
                    }
                }
                val currentErrorRes = errorRes
                if (currentErrorRes != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringRes(currentErrorRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = { saveMacro() },
                    ) {
                        Text(text = stringRes(R.string.custom_macros__save))
                    }
                    if (editingId != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(onClick = { resetForm() }) {
                            Text(text = stringRes(R.string.custom_macros__cancel_edit))
                        }
                    }
                }
            }
        }
    }
}

private fun ModifierKey.displayName(): String {
    return when (this) {
        ModifierKey.CTRL -> "Ctrl"
        ModifierKey.ALT -> "Alt"
        ModifierKey.SHIFT -> "Shift"
        ModifierKey.META -> "Meta"
    }
}

@Composable
private fun MacroKeyDropdown(
    modifier: Modifier = Modifier,
    selectedKey: MacroStepKey,
    onKeySelected: (MacroStepKey) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { expanded = true },
        ) {
            Text(
                modifier = Modifier.weight(1f),
                text = "${stringRes(R.string.custom_macros__key__label)}: ${selectedKey.label}",
            )
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = null,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            for (stepKey in MacroStepKeys.all) {
                DropdownMenuItem(
                    text = { Text(text = stepKey.label) },
                    onClick = {
                        onKeySelected(stepKey)
                        expanded = false
                    },
                )
            }
        }
    }
}

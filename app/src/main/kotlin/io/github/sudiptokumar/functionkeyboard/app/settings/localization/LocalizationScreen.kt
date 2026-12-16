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

package io.github.sudiptokumar.functionkeyboard.app.settings.localization

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.sudiptokumar.functionkeyboard.R
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.app.components.FlorisScreen
import io.github.sudiptokumar.functionkeyboard.app.enumDisplayEntriesOf
import io.github.sudiptokumar.functionkeyboard.ime.core.DisplayLanguageNamesIn
import io.github.sudiptokumar.functionkeyboard.ime.core.LanguageCatalog
import io.github.sudiptokumar.functionkeyboard.ime.core.LanguageOption
import io.github.sudiptokumar.functionkeyboard.ime.core.Subtype
import io.github.sudiptokumar.functionkeyboard.lib.FlorisLocale
import io.github.sudiptokumar.functionkeyboard.lib.compose.stringRes
import io.github.sudiptokumar.functionkeyboard.subtypeManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.ListPreference
import dev.patrickgold.jetpref.datastore.ui.PreferenceGroup
import dev.patrickgold.jetpref.datastore.ui.SwitchPreference
import dev.patrickgold.jetpref.material.ui.JetPrefAlertDialog
import dev.patrickgold.jetpref.material.ui.JetPrefListItem

/**
 * Languages & layouts, Gboard-style: your added languages at the top (tap one
 * for its layout choices), then a searchable "+ Add language" list backed by
 * [LanguageCatalog]. Internally an added language is still a [Subtype]; that
 * word never reaches the UI. English/QWERTY is pre-added on a fresh install
 * (see SubtypeManager), so this screen is never empty and needs no warning.
 */
@Composable
fun LocalizationScreen() = FlorisScreen {
    title = stringRes(R.string.settings__localization__title)
    previewFieldVisible = true
    iconSpaceReserved = false

    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val subtypeManager by context.subtypeManager()
    val subtypes by subtypeManager.subtypesFlow.collectAsState()
    val activeSubtype by subtypeManager.activeSubtypeFlow.collectAsState()
    val displayLanguageNamesIn by prefs.localization.displayLanguageNamesIn.collectAsState()

    var expandedSubtypeId by remember { mutableStateOf<Long?>(null) }
    var subtypeToRemove by remember { mutableStateOf<Subtype?>(null) }
    var showAddLanguage by remember { mutableStateOf(false) }
    var searchTermValue by remember { mutableStateOf(TextFieldValue()) }

    fun languageName(locale: FlorisLocale): String = when (displayLanguageNamesIn) {
        DisplayLanguageNamesIn.SYSTEM_LOCALE -> locale.displayName()
        DisplayLanguageNamesIn.NATIVE_LOCALE -> locale.displayName(locale)
    }

    // Locale equality, not tag comparison: some tags alias (he/iw).
    fun isAdded(language: LanguageOption): Boolean = subtypes.any { subtype ->
        subtype.primaryLocale == language.locale
    }

    content {
        PreferenceGroup(title = stringRes(R.string.settings__localization__your_languages__label)) {
            for (subtype in subtypes) {
                val isActive = subtype.id == activeSubtype.id
                val expanded = expandedSubtypeId == subtype.id
                val layout = LanguageCatalog.layoutFor(subtype)
                JetPrefListItem(
                    modifier = Modifier.clickable {
                        expandedSubtypeId = if (expanded) null else subtype.id
                    },
                    text = languageName(subtype.primaryLocale),
                    secondaryText = if (isActive) {
                        stringRes(
                            R.string.settings__localization__language_active_summary,
                            "layout_name" to layout.label,
                        )
                    } else {
                        layout.label
                    },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isActive) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = stringRes(
                                        R.string.settings__localization__language_active__label
                                    ),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Icon(
                                imageVector = if (expanded) {
                                    Icons.Default.ExpandLess
                                } else {
                                    Icons.Default.ExpandMore
                                },
                                contentDescription = null,
                            )
                            if (subtypes.size > 1) {
                                IconButton(onClick = { subtypeToRemove = subtype }) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = stringRes(
                                            R.string.settings__localization__language_remove__label
                                        ),
                                    )
                                }
                            }
                        }
                    },
                )
                if (expanded) {
                    Column(modifier = Modifier.padding(start = 16.dp)) {
                        val language = LanguageCatalog.languageForLocale(subtype.primaryLocale)
                        if (language != null) {
                            Text(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                text = stringRes(R.string.settings__localization__choose_layout__label),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            for (option in language.layouts) {
                                JetPrefListItem(
                                    modifier = Modifier.clickable {
                                        if (option.layoutId != layout.layoutId) {
                                            subtypeManager.modifySubtypeWithSameId(
                                                subtype.copy(layoutId = option.layoutId)
                                            )
                                        }
                                    },
                                    text = option.label,
                                    trailing = {
                                        RadioButton(
                                            selected = option.layoutId == layout.layoutId,
                                            onClick = null,
                                        )
                                    },
                                )
                            }
                        }
                        if (!isActive) {
                            TextButton(
                                modifier = Modifier.padding(start = 8.dp),
                                onClick = { subtypeManager.switchToSubtypeById(subtype.id) },
                            ) {
                                Text(stringRes(R.string.settings__localization__language_use_now__label))
                            }
                        }
                    }
                }
            }

            JetPrefListItem(
                modifier = Modifier.clickable { showAddLanguage = !showAddLanguage },
                text = stringRes(R.string.settings__localization__language_add__label),
                trailing = {
                    Icon(
                        imageVector = if (showAddLanguage) {
                            Icons.Default.ExpandLess
                        } else {
                            Icons.Default.Add
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
            )

            if (showAddLanguage) {
                TextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = searchTermValue,
                    onValueChange = { searchTermValue = it },
                    placeholder = {
                        Text(stringRes(R.string.settings__localization__language_search_placeholder))
                    },
                    leadingIcon = {
                        Icon(imageVector = Icons.Default.Search, contentDescription = null)
                    },
                    singleLine = true,
                    shape = RectangleShape,
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                    ),
                )
                val term = searchTermValue.text.trim().lowercase()
                val matchingLanguages = remember(term, subtypes) {
                    LanguageCatalog.languages.filter { language ->
                        term.isBlank() ||
                            language.locale.displayName().lowercase().contains(term) ||
                            language.locale.displayName(language.locale).lowercase().contains(term) ||
                            language.locale.displayName(FlorisLocale.ENGLISH).lowercase().contains(term) ||
                            language.localeTag.lowercase().startsWith(term) ||
                            language.aliases.any { it.lowercase().contains(term) } ||
                            language.layouts.any { it.label.lowercase().contains(term) }
                    }
                }
                if (matchingLanguages.isEmpty()) {
                    Text(
                        modifier = Modifier.padding(16.dp),
                        text = stringRes(
                            R.string.settings__localization__language_search_not_found,
                            "search_term" to searchTermValue.text,
                        ),
                    )
                }
                for (language in matchingLanguages) {
                    val added = isAdded(language)
                    JetPrefListItem(
                        modifier = Modifier.clickable(enabled = !added) {
                            subtypeManager.addSubtype(
                                Subtype(
                                    id = 0,
                                    primaryLocale = language.locale,
                                    secondaryLocales = emptyList(),
                                    layoutId = language.defaultLayout.layoutId,
                                )
                            )
                        },
                        text = languageName(language.locale),
                        secondaryText = language.layouts.joinToString(" · ") { it.label },
                        trailing = {
                            if (added) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = stringRes(
                                        R.string.settings__localization__language_added__label
                                    ),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = stringRes(
                                        R.string.settings__localization__language_add__label
                                    ),
                                )
                            }
                        },
                    )
                }
            }
        }

        PreferenceGroup(title = stringRes(R.string.settings__localization__group_display__label)) {
            ListPreference(
                prefs.localization.displayLanguageNamesIn,
                title = stringRes(R.string.settings__localization__display_language_names_in__label),
                entries = enumDisplayEntriesOf(DisplayLanguageNamesIn::class),
            )
            SwitchPreference(
                prefs.localization.displayKeyboardLabelsInSubtypeLanguage,
                title = stringRes(R.string.settings__localization__display_keyboard_labels_in_subtype_language),
            )
        }
    }

    subtypeToRemove?.let { subtype ->
        JetPrefAlertDialog(
            title = stringRes(R.string.settings__localization__language_remove_title),
            confirmLabel = stringRes(R.string.settings__localization__language_remove__label),
            dismissLabel = stringRes(R.string.action__cancel),
            onDismiss = { subtypeToRemove = null },
            onConfirm = {
                subtypeManager.removeSubtype(subtype)
                if (expandedSubtypeId == subtype.id) {
                    expandedSubtypeId = null
                }
                subtypeToRemove = null
            },
        ) {
            Text(
                stringRes(
                    R.string.settings__localization__language_remove_warning,
                    "language_name" to languageName(subtype.primaryLocale),
                )
            )
        }
    }
}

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

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Preview
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material3.ListItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import io.github.sudiptokumar.functionkeyboard.R
import io.github.sudiptokumar.functionkeyboard.app.AppTheme
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.app.LocalNavController
import io.github.sudiptokumar.functionkeyboard.app.Routes
import io.github.sudiptokumar.functionkeyboard.app.components.ScrollableScreenColumn
import io.github.sudiptokumar.functionkeyboard.app.components.SegmentedListColumn
import io.github.sudiptokumar.functionkeyboard.app.enumDisplayEntriesOf
import io.github.sudiptokumar.functionkeyboard.ime.core.DisplayLanguageNamesIn
import io.github.sudiptokumar.functionkeyboard.lib.FlorisLocale
import io.github.sudiptokumar.functionkeyboard.app.components.FlorisScreenNg
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.ColorPickerPreference
import dev.patrickgold.jetpref.datastore.ui.ListPreference
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.datastore.ui.SwitchPreference
import dev.patrickgold.jetpref.datastore.ui.isMaterialYou
import dev.patrickgold.jetpref.datastore.ui.listPrefEntries
import io.github.sudiptokumar.functionkeyboard.lib.android.AndroidVersion
import io.github.sudiptokumar.functionkeyboard.lib.compose.stringRes
import io.github.sudiptokumar.functionkeyboard.lib.snygg.color.ColorMappings

@Composable
fun OtherScreen() {
    val prefs by FlorisPreferenceStore
    val navController = LocalNavController.current
    val context = LocalContext.current

    FlorisScreenNg(
        title = stringRes(R.string.settings__other__title),
        previewFieldVisible = true,
    ) { contentPadding ->
        ScrollableScreenColumn(contentPadding) {
            SegmentedListColumn {
                // No Devtools row in user settings (debug routes only). The show-app-icon
                // row only where it can still work (API 28 and below). Users
                // never see raw internal or permanently disabled rows.
                val showAppIconRow = AndroidVersion.ATMOST_API28_P
                val count = 4 + (if (showAppIconRow) 1 else 0)
                var rowIndex = 0
                ListPreference(
                    prefs.other.settingsTheme,
                    shapes = ListItemDefaults.segmentedShapes(rowIndex++, count),
                    icon = Icons.Default.Palette,
                    title = stringRes(R.string.pref__other__settings_theme__label),
                    entries = enumDisplayEntriesOf(AppTheme::class),
                )
                ColorPickerPreference(
                    pref = prefs.other.accentColor,
                    shapes = ListItemDefaults.segmentedShapes(rowIndex++, count),
                    title = stringRes(R.string.pref__other__settings_accent_color__label),
                    defaultValueLabel = stringRes(R.string.action__default),
                    icon = Icons.Default.FormatColorFill,
                    defaultColors = ColorMappings.colors,
                    showAlphaSlider = false,
                    enableAdvancedLayout = true,
                    colorOverride = {
                        if (it.isMaterialYou(context)) {
                            Color.Unspecified
                        } else {
                            it
                        }
                    },
                )
                ListPreference(
                    prefs.other.settingsLanguage,
                    shapes = ListItemDefaults.segmentedShapes(rowIndex++, count),
                    icon = Icons.Default.Language,
                    title = stringRes(R.string.pref__other__settings_language__label),
                    entries = listPrefEntries {
                        listOf(
                            "auto",
                            "ar",
                            "bg",
                            "bs",
                            "ca",
                            "ckb",
                            "cs",
                            "da",
                            "de",
                            "el",
                            "en",
                            "eo",
                            "es",
                            "fa",
                            "fi",
                            "fr",
                            "hr",
                            "hu",
                            "in",
                            "it",
                            "iw",
                            "ja",
                            "ko-KR",
                            "ku",
                            "lv-LV",
                            "mk",
                            "nds-DE",
                            "nl",
                            "no",
                            "pl",
                            "pt",
                            "pt-BR",
                            "ru",
                            "sk",
                            "sl",
                            "sr",
                            "sv",
                            "tr",
                            "uk",
                            "zgh",
                            "zh-CN",
                        ).map { languageTag ->
                            if (languageTag == "auto") {
                                entry(
                                    key = "auto",
                                    label = stringRes(R.string.settings__system_default),
                                )
                            } else {
                                val displayLanguageNamesIn by prefs.localization.displayLanguageNamesIn.collectAsState()
                                val locale = FlorisLocale.fromTag(languageTag)
                                entry(
                                    locale.languageTag(), when (displayLanguageNamesIn) {
                                        DisplayLanguageNamesIn.SYSTEM_LOCALE -> locale.displayName()
                                        DisplayLanguageNamesIn.NATIVE_LOCALE -> locale.displayName(locale)
                                    }
                                )
                            }
                        }
                    },
                )
                if (showAppIconRow) SwitchPreference(
                    prefs.other.showAppIcon,
                    shapes = ListItemDefaults.segmentedShapes(rowIndex++, count),
                    icon = Icons.Default.Preview,
                    title = stringRes(R.string.pref__other__show_app_icon__label),
                    summary = when {
                        AndroidVersion.ATLEAST_API29_Q -> stringRes(R.string.pref__other__show_app_icon__summary_atleast_q)
                        else -> null
                    },
                    enabledIf = { AndroidVersion.ATMOST_API28_P },
                )
                Preference(
                    shapes = ListItemDefaults.segmentedShapes(rowIndex++, count),
                    icon = ImageVector.vectorResource(R.drawable.ic_keyboard_keys),
                    title = stringRes(R.string.physical_keyboard__title),
                    onClick = { navController.navigate(Routes.Settings.PhysicalKeyboard) },
                )
            }

            SegmentedListColumn(title = stringRes(R.string.backup_and_restore__title)) {
                val count = 2
                Preference(
                    onClick = { navController.navigate(Routes.Settings.Backup) },
                    shapes = ListItemDefaults.segmentedShapes(0, count),
                    icon = Icons.Default.Archive,
                    title = stringRes(R.string.backup_and_restore__back_up__title),
                    summary = stringRes(R.string.backup_and_restore__back_up__summary),
                )
                Preference(
                    onClick = { navController.navigate(Routes.Settings.Restore()) },
                    shapes = ListItemDefaults.segmentedShapes(1, count),
                    icon = Icons.Default.SettingsBackupRestore,
                    title = stringRes(R.string.backup_and_restore__restore__title),
                    summary = stringRes(R.string.backup_and_restore__restore__summary),
                )
            }
        }
    }
}

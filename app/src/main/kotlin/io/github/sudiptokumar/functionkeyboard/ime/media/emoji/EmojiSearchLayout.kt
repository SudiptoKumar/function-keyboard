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

package io.github.sudiptokumar.functionkeyboard.ime.media.emoji

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.sudiptokumar.functionkeyboard.R
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.ime.keyboard.FlorisImeSizing
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeActions
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.LocalImeController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ui.ImeKeyButton
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ui.rememberInImeSearchState
import io.github.sudiptokumar.functionkeyboard.ime.theme.FlorisImeUi
import io.github.sudiptokumar.functionkeyboard.lib.FlorisLocale
import io.github.sudiptokumar.functionkeyboard.lib.compose.stringRes
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggColumn
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggIcon
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggIconButton
import org.k3lp.lib.text.asK3String

/**
 * Emoji search: type a name or keyword on the keyboard below, tap a
 * result to insert it. The query is typed into a private in-IME field
 * (see rememberInImeSearchState), never into the real editor.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EmojiSearchLayout(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val imeController = LocalImeController.current
    val prefs by FlorisPreferenceStore
    val preferredSkinTone = prefs.emoji.preferredSkinTone.get()

    var emojiData by remember { mutableStateOf(EmojiData.Fallback) }
    LaunchedEffect(Unit) {
        emojiData = EmojiData.get(context, FlorisLocale.ENGLISH)
    }
    val emojis = remember(emojiData, preferredSkinTone) {
        emojiData.bySkinTone[preferredSkinTone] ?: emptyList()
    }

    val search = rememberInImeSearchState()
    var searchResults by remember { mutableStateOf(emptyList<Emoji>()) }
    LaunchedEffect(emojiData, search.query) {
        searchResults = if (search.query.isBlank()) {
            emptyList()
        } else {
            emojis.searchByInput(search.query, 24)
        }
    }

    SnyggColumn(
        elementName = FlorisImeUi.Media.elementName,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(FlorisImeSizing.smartbarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SnyggIconButton(
                elementName = FlorisImeUi.MediaBottomRowButton.elementName,
                onClick = onClose,
            ) {
                SnyggIcon(imageVector = Icons.AutoMirrored.Filled.ArrowBack)
            }
            search.Field(
                placeholder = stringRes(R.string.emoji__search_hint),
                modifier = Modifier.weight(1f),
            )
            ImeKeyButton(
                elementName = FlorisImeUi.MediaBottomRowButton.elementName,
                output = ImeActions.Backspace,
            )
        }
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.Start,
        ) {
            searchResults.forEach { emoji ->
                EmojiText(
                    modifier = Modifier
                        .clickable {
                            imeController.updateStateBlocking {
                                emitText(emoji.value.asK3String())
                            }
                        }
                        .padding(6.dp),
                    text = emoji.value,
                    emojiCompatInstance = null,
                )
            }
        }
        search.Keyboard()
    }
}

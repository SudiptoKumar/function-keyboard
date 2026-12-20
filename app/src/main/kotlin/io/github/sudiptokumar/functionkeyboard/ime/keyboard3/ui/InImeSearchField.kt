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

package io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.getSelectedText
import androidx.compose.ui.text.input.getTextAfterSelection
import androidx.compose.ui.text.input.getTextBeforeSelection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.sudiptokumar.functionkeyboard.ime.editor.FlorisEditorInfo
import io.github.sudiptokumar.functionkeyboard.ime.io.LocalStorageController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeEditor
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeState
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.LocalImeController
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggText
import java.lang.ref.WeakReference
import kotlinx.coroutines.launch
import org.k3lp.runtime.K3SurroundingText
import org.k3lp.runtime.K3TextRange

/**
 * A search query typed on the keyboard itself, for panels (emoji,
 * clipboard) that replace the text keyboard. The query lives in a
 * private [ImeEditor] driven by a second [ImeController] sharing the
 * active keyboard model, so typing never touches the real editor and
 * nothing is learned or committed from the query.
 */
class InImeSearchState internal constructor(
    private val editor: SearchEditor,
    private val inputMethod: ImeController,
) {
    val query: String
        get() = editor.value.text

    /** Prefills the field (clipboard inline edit / tag editing). */
    fun setText(text: String) {
        editor.value = TextFieldValue(text, TextRange(text.length))
    }

    internal class SearchEditor : ImeEditor(WeakReference(null), FlorisEditorInfo.Unspecified) {
        var value by mutableStateOf(TextFieldValue())

        override fun replaceSelection(text: String, newComposition: K3TextRange?) {
            replaceText(
                range = K3TextRange(value.selection.min, value.selection.max).asRange(),
                text = text,
                newSelection = K3TextRange(value.selection.min + text.length),
                newComposition = newComposition,
            )
        }

        override fun replaceText(
            range: IntRange,
            text: String,
            newSelection: K3TextRange,
            newComposition: K3TextRange?,
        ) {
            value = value.copy(
                text = value.text.replaceRange(range, text),
                selection = newSelection.let { TextRange(it.start, it.end) },
                composition = newComposition?.let { TextRange(it.start, it.end) },
            )
        }

        override fun setComposition(newComposition: K3TextRange?) {
            value = value.copy(
                composition = newComposition?.let { TextRange(it.start, it.end) },
            )
        }
    }

    /** The query text field. Color is inherited from the IME theme. */
    @Composable
    fun Field(
        placeholder: String,
        modifier: Modifier = Modifier,
        singleLine: Boolean = true,
    ) {
        val scope = rememberCoroutineScope()
        Box(modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (editor.value.text.isEmpty()) {
                SnyggText(text = placeholder)
            }
            BasicTextField(
                modifier = Modifier.fillMaxWidth(),
                value = editor.value,
                singleLine = singleLine,
                maxLines = if (singleLine) 1 else 4,
                onValueChange = { newValue ->
                    scope.launch {
                        inputMethod.updateState {
                            editor.value = newValue
                            resetContent(
                                newSelection = K3TextRange(
                                    newValue.selection.start,
                                    newValue.selection.end,
                                ),
                                newSurrounding = K3SurroundingText(
                                    textBefore = newValue.getTextBeforeSelection(50).text,
                                    textSelected = newValue.getSelectedText().text,
                                    textAfter = newValue.getTextAfterSelection(10).text,
                                ),
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(
                    showKeyboardOnFocus = null,
                ),
                textStyle = TextStyle(fontSize = 16.sp),
            )
        }
    }

    /** The keyboard that types into [Field]. */
    @Composable
    fun Keyboard(modifier: Modifier = Modifier) {
        CompositionLocalProvider(LocalImeController provides inputMethod) {
            ImeKeyboardBox(modifier = modifier)
        }
    }
}

@Composable
fun rememberInImeSearchState(): InImeSearchState {
    val imeController = LocalImeController.current
    val storageController = LocalStorageController.current
    val imeState by imeController.activeState.collectAsState()

    val editor = remember { InImeSearchState.SearchEditor() }
    val inputMethod = remember {
        ImeController(
            storageController,
            imeController.clipboardManager,
            ImeState(editor = editor),
            imeController.touchModelCache,
        )
    }
    LaunchedEffect(imeState.model) {
        inputMethod.updateState {
            switchModel(imeState.model)
        }
    }
    return remember(editor, inputMethod) {
        InImeSearchState(editor, inputMethod)
    }
}

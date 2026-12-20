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

package io.github.sudiptokumar.functionkeyboard.ime.keyboard3.glide

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.IntSize
import io.github.sudiptokumar.functionkeyboard.FlorisApplication
import io.github.sudiptokumar.functionkeyboard.ime.editor.FlorisEditorInfo
import io.github.sudiptokumar.functionkeyboard.ime.editor.InputAttributes
import io.github.sudiptokumar.functionkeyboard.ime.editor.TerminalEditor
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.touch.InputShiftState
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.touch.TouchLayer
import io.github.sudiptokumar.functionkeyboard.ime.nlp.SuggestionCandidate
import io.github.sudiptokumar.functionkeyboard.ime.nlp.SuggestionProvider
import io.github.sudiptokumar.functionkeyboard.lib.android.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.k3lp.lib.text.K3String
import org.k3lp.lib.text.asK3String

/**
 * Android glue for glide typing: dictionary loading, editor eligibility,
 * key geometry conversion and committing the matched word. The matching
 * itself lives in [GlideWordMatcher] (pure, unit-tested).
 *
 * The dictionary is the same bundled asset the Latin suggestion provider
 * uses (`ime/dict/data.json`). It is parsed separately here because that
 * provider's dictionary instance is private; parsing ~800 KB of JSON once
 * on a background thread is the cost of not coupling the two. Nothing is
 * learned or stored: glide typing keeps no history of what was typed.
 */
object GlideDictionary {
    private const val DICTIONARY_ASSET_PATH = "ime/dict/data.json"

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    @Volatile
    private var matcher: GlideWordMatcher? = null

    @Volatile
    private var loadStarted = false

    /** Starts loading the dictionary in the background, once. */
    fun preload(context: Context) {
        if (matcher != null || loadStarted) return
        loadStarted = true
        val appContext = context.applicationContext
        scope.launch {
            matcher = withContext(Dispatchers.IO) {
                runCatching {
                    val rawData = appContext.assets.readText(DICTIONARY_ASSET_PATH)
                    val wordData = Json.decodeFromString(
                        MapSerializer(String.serializer(), Int.serializer()),
                        rawData,
                    )
                    GlideWordMatcher(wordData)
                }.getOrNull()
            }
            if (matcher == null) loadStarted = false
        }
    }

    /** The matcher, or null while the dictionary is still loading. */
    fun matcherOrNull(): GlideWordMatcher? = matcher
}

/**
 * A suggestion-strip candidate produced by a glide. [committedWord] is the
 * word the glide already inserted (followed by a space); tapping an
 * alternative replaces that word instead of inserting after the space.
 * Handled in `ImeController.emitCompletion`.
 */
data class GlideSuggestionCandidate(
    override val text: CharSequence,
    val committedWord: String,
    override val confidence: Double = 0.0,
) : SuggestionCandidate {
    override val secondaryText: CharSequence? = null
    override val isEligibleForAutoCommit: Boolean = false
    override val isEligibleForUserRemoval: Boolean = false
    override val icon: ImageVector? = null
    override val sourceProvider: SuggestionProvider? = null
}

object GlideTyping {

    /**
     * Glide only runs in plain text fields: never in password, email, URL,
     * person-name or filter fields, and never when the editor asked for no
     * suggestions or provides its own completions. Same field rules as
     * suggestions/autocorrect. In ineligible fields touch handling is
     * completely untouched, so tap typing behaves exactly as before.
     * In a terminal/SSH/code editor (terminal-aware on) glide is off:
     * a dictionary word plus trailing space must never reach a shell,
     * so typing there stays raw.
     */
    fun isEligibleEditor(info: FlorisEditorInfo, terminalAware: Boolean = true): Boolean {
        if (terminalAware && TerminalEditor.isTerminalEditor(info)) return false
        if (info.isRawInputEditor || info.isPasswordEditor) return false
        val attributes = info.inputAttributes
        if (attributes.type != InputAttributes.Type.TEXT) return false
        if (attributes.flagTextNoSuggestions || attributes.flagTextAutoComplete) return false
        return when (attributes.variation) {
            InputAttributes.Variation.PASSWORD,
            InputAttributes.Variation.VISIBLE_PASSWORD,
            InputAttributes.Variation.WEB_PASSWORD,
            InputAttributes.Variation.EMAIL_ADDRESS,
            InputAttributes.Variation.WEB_EMAIL_ADDRESS,
            InputAttributes.Variation.URI,
            InputAttributes.Variation.PERSON_NAME,
            InputAttributes.Variation.FILTER,
            InputAttributes.Variation.PHONETIC,
                -> false
            else -> true
        }
    }

    /** The single a-z letter a key outputs, or null for any other key. */
    fun letterOf(output: Any?): Char? {
        val text = (output as? K3String)?.toText() ?: return null
        if (text.length != 1) return null
        val char = text[0].lowercaseChar()
        return if (char in 'a'..'z') char else null
    }

    /**
     * Letter key centres of [layer] in key units (1.0 = one letter key
     * width), for [GlideWordMatcher]. Empty when the layer has no a-z keys
     * (e.g. a Bangla or symbol layer), which disables glide there.
     */
    fun letterKeys(layer: TouchLayer, size: IntSize): List<GlideWordMatcher.Key> {
        val letterKeys = layer.keys.mapNotNull { key ->
            val letter = letterOf(key.attrs.output) ?: return@mapNotNull null
            letter to key
        }
        if (letterKeys.size < 20) return emptyList()
        val keyWidthNorm = letterKeys.map { it.second.bounds.width }.sorted()[letterKeys.size / 2]
        if (keyWidthNorm <= 0f || size.width <= 0 || size.height <= 0) return emptyList()
        return letterKeys.map { (letter, key) ->
            GlideWordMatcher.Key(
                letter = letter,
                x = key.bounds.center.x / keyWidthNorm,
                y = key.bounds.center.y * size.height / (keyWidthNorm * size.width),
            )
        }
    }

    /** Converts a touch position in pixels to key units; see [letterKeys]. */
    fun pointInKeyUnits(position: Offset, size: IntSize, keyWidthNorm: Float): GlideWordMatcher.Point {
        return GlideWordMatcher.Point(
            x = position.x / size.width / keyWidthNorm,
            y = position.y / (keyWidthNorm * size.width),
        )
    }

    /** Median letter key width as a fraction of keyboard width, or null. */
    fun keyWidthNorm(layer: TouchLayer): Float? {
        val widths = layer.keys
            .filter { letterOf(it.attrs.output) != null }
            .map { it.bounds.width }
            .sorted()
        if (widths.size < 20) return null
        return widths[widths.size / 2].takeIf { it > 0f }
    }

    fun applyShift(word: String, shiftState: InputShiftState): String = when (shiftState) {
        InputShiftState.CAPS_LOCK -> word.uppercase()
        InputShiftState.SHIFTED_MANUAL,
        InputShiftState.SHIFTED_AUTOMATIC,
            -> word.replaceFirstChar { it.uppercaseChar() }
        InputShiftState.UNSHIFTED -> word
    }

    /**
     * Inserts the best glide word plus a trailing space and puts the ranked
     * alternatives (best first) into the suggestion strip. The strip is set
     * after the emit so the normal suggestion request triggered by the emit
     * cannot overwrite the alternatives.
     */
    suspend fun commitGlideWord(
        imeController: ImeController,
        words: List<GlideWordMatcher.ScoredWord>,
        shiftState: InputShiftState,
    ) {
        val best = words.firstOrNull() ?: return
        val committedWord = applyShift(best.word, shiftState)
        imeController.updateState {
            emit("$committedWord ".asK3String())
        }
        val candidates = words.map { scored ->
            GlideSuggestionCandidate(
                text = applyShift(scored.word, shiftState),
                committedWord = committedWord,
                confidence = (scored.score / 255f).coerceIn(0f, 1f).toDouble(),
            )
        }
        FlorisApplication.getHack().nlpManager.value.suggestDirectly(candidates)
    }
}

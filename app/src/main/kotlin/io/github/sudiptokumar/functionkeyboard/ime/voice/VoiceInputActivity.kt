/*
 * Copyright (C) 2026 The Function Keyboard Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 */

package io.github.sudiptokumar.functionkeyboard.ime.voice

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.widget.Toast
import io.github.sudiptokumar.functionkeyboard.FlorisImeService
import java.util.Locale

/** Pure result handling, unit tested without Android. */
object VoiceText {
    /**
     * Picks the first non-blank recognition result and prepares it for
     * insertion: trimmed, with a leading space when the character before
     * the cursor is a letter or digit (so words never merge).
     */
    fun prepare(results: List<String?>?, charBeforeCursor: Char?): String? {
        val text = results?.firstOrNull { !it.isNullOrBlank() }?.trim() ?: return null
        // Space after a word character or closing punctuation, so
        // dictating after "end." gives "end. Start", never "end.Start".
        // No space after whitespace or opening punctuation.
        // A segment that itself starts with closing punctuation
        // (including the Bangla danda) attaches to the text before
        // it, never after a space: "কাজ হচ্ছে।" stays one sentence.
        // Same for a segment starting with a combining mark: a
        // Bangla/Hindi vowel sign belongs to the letter before it.
        if (text.first() in ".,!?;:%)]}।،؟؛。！？、" ||
            text.first().isCombiningMark()
        ) {
            return text
        }
        // Chinese/Japanese segments join without a space; Korean
        // and Arabic keep their normal word spacing.
        if (charBeforeCursor != null &&
            charBeforeCursor.isCjkNoSpace() && text.first().isCjkNoSpace()
        ) {
            return text
        }
        // A word ending in a vowel sign or virama ("কাজে", "কাজ্")
        // is still a word: the next segment needs its space, or
        // the sentences merge into one broken word. Combining
        // marks are not letters, so isLetterOrDigit alone misses
        // exactly the Bangla/Hindi case.
        val needsSpace = charBeforeCursor != null && (
            charBeforeCursor.isLetterOrDigit() ||
                charBeforeCursor.isCombiningMark() ||
                charBeforeCursor in ".,!?;:%)]}।،؟؛。！？、" ||
                charBeforeCursor.category == CharCategory.SURROGATE
            )
        return if (needsSpace) " $text" else text
    }
}

/** Bangla/Hindi vowel signs, virama, nukta and other combining marks. */
internal fun Char.isCombiningMark(): Boolean =
    category == CharCategory.NON_SPACING_MARK ||
        category == CharCategory.COMBINING_SPACING_MARK ||
        category == CharCategory.ENCLOSING_MARK

/**
 * Karn v1.2.3: "Voice not working it's ok?" — it was not.
 *
 * Root cause: the mic action only tried to switch to an enabled system
 * voice IME and silently did nothing when none was enabled (the failure
 * toast was a commented-out TODO upstream).
 *
 * This activity is the fallback: it launches the system speech
 * recognizer UI (RecognizerIntent.ACTION_RECOGNIZE_SPEECH). The system
 * app owns the microphone and its permission, so Function Keyboard
 * needs neither RECORD_AUDIO nor INTERNET. Recognized text is committed
 * into the current field. If no recognizer exists on the device, a
 * plain guide dialog offers the system input-method settings instead of
 * failing silently.
 */
class VoiceInputActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            // Prefer on-device recognition where the system offers
            // it; never send audio to a server by choice.
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_CODE)
        } catch (_: ActivityNotFoundException) {
            showNoRecognizerGuide()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CODE) {
            finish()
            return
        }
        val results = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
        val connection = FlorisImeService.currentInputConnection()
        val charBefore = connection?.getTextBeforeCursor(1, 0)?.lastOrNull()
        val text = if (resultCode == RESULT_OK) {
            VoiceText.prepare(results, charBefore)
        } else {
            null
        }
        when {
            text != null && connection != null -> {
                if (!connection.commitText(text, 1)) {
                    toast("Voice text could not be inserted")
                }
            }
            resultCode == RESULT_OK -> toast("Voice text could not be inserted")
            else -> toast("Voice input cancelled")
        }
        finish()
    }

    private fun showNoRecognizerGuide() {
        AlertDialog.Builder(this)
            .setTitle("Voice typing is not set up")
            .setMessage(
                "No voice typing service was found on this phone. " +
                    "Enable Google Voice Typing (or another voice keyboard) " +
                    "in system settings, then tap the microphone again.",
            )
            .setPositiveButton("Open keyboard settings") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    toast("Open Settings > System > Keyboard to enable voice typing")
                }
                finish()
            }
            .setNegativeButton("Close") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val REQUEST_CODE = 4711
    }
}

/** Han / Hiragana / Katakana: scripts written without word spaces. */
internal fun Char.isCjkNoSpace(): Boolean =
    when (Character.UnicodeScript.of(code)) {
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA -> true
        else -> false
    }

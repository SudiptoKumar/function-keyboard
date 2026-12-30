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
 * Recognizer launch decision on (re)creation (unit-tested,
 * gate round 9). Rotation or process recreation while the
 * system recognizer is open recreates this activity before
 * the result is delivered; launching again there would stack
 * a second recognizer over the first result. A recreated
 * activity that already launched waits for its result, one
 * that was showing the no-recognizer guide shows it again,
 * and only a fresh activity (or one recreated before either
 * happened) launches.
 */
internal object VoiceRecognizerLaunch {
    enum class Action { LAUNCH, WAIT_FOR_RESULT, SHOW_GUIDE }

    fun decide(
        isRecreation: Boolean,
        recognizerLaunched: Boolean,
        guideShown: Boolean,
    ): Action = when {
        guideShown -> Action.SHOW_GUIDE
        isRecreation && recognizerLaunched ->
            Action.WAIT_FOR_RESULT
        else -> Action.LAUNCH
    }
}

/**
 * Karn v1.2.3: "Voice not working it's ok?" — it was not.
 *
 * Root cause: the mic action only tried to switch to an enabled system
 * voice IME and silently did nothing when none was enabled (the failure
 * toast was a commented-out TODO upstream).
 *
 * This activity is the fallback: it launches the system speech
 * recognizer UI (RecognizerIntent.ACTION_RECOGNIZE_SPEECH). The system
 * app owns the microphone and its permission for this path; this
 * app's RECORD_AUDIO/INTERNET permissions are for opt-in offline
 * voice only. Recognized text is committed only into the exact
 * field the recognizer was launched from: the editor token
 * captured at launch is rechecked before commit (gate round 8),
 * so a field switch (or a switch into a password field) while
 * the recognizer was open refuses with a plain notice instead
 * of landing the words in the wrong field. If no recognizer
 * exists on the device, a plain guide dialog offers the system
 * input-method settings instead of failing silently.
 */
class VoiceInputActivity : Activity() {

    private var recognizerLaunched = false
    private var guideShown = false
    private var guideDialog: AlertDialog? = null

    /** Editor this recognizer was launched from, if captured. */
    private fun startedInToken(): VoiceEditorToken? {
        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, 0L)
        if (sessionId == 0L) return null
        return VoiceEditorToken(
            packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME),
            fieldId = intent.getIntExtra(EXTRA_FIELD_ID, 0),
            inputType = intent.getIntExtra(EXTRA_INPUT_TYPE, 0),
            isPassword = intent.getBooleanExtra(
                EXTRA_IS_PASSWORD, false,
            ),
            fieldName = intent.getStringExtra(EXTRA_FIELD_NAME),
            privateImeOptions = intent.getStringExtra(
                EXTRA_PRIVATE_IME_OPTIONS,
            ),
            imeOptions = intent.getIntExtra(EXTRA_IME_OPTIONS, 0),
            sessionId = sessionId,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Defence in depth (round 8): the mic action refuses
        // password fields before the mode branch, and this
        // activity refuses again before opening the recognizer
        // if it was somehow launched from one, or with no
        // captured editor to commit back into.
        val startedIn = startedInToken()
        if (startedIn == null || startedIn.isPassword) {
            toast(
                if (startedIn?.isPassword == true) {
                    VoicePasswordGate.REFUSAL_TEXT
                } else {
                    VoiceSystemVoiceCommit.FIELD_CHANGED_TEXT
                },
            )
            finish()
            return
        }
        // Recreation guard (gate round 9): never launch a
        // second recognizer over a pending result, and never
        // strand a recreated guide activity blank.
        recognizerLaunched = savedInstanceState?.getBoolean(
            STATE_RECOGNIZER_LAUNCHED, false,
        ) ?: false
        guideShown = savedInstanceState?.getBoolean(
            STATE_GUIDE_SHOWN, false,
        ) ?: false
        when (
            VoiceRecognizerLaunch.decide(
                isRecreation = savedInstanceState != null,
                recognizerLaunched = recognizerLaunched,
                guideShown = guideShown,
            )
        ) {
            VoiceRecognizerLaunch.Action.WAIT_FOR_RESULT -> return
            VoiceRecognizerLaunch.Action.SHOW_GUIDE -> {
                showNoRecognizerGuide()
                return
            }
            VoiceRecognizerLaunch.Action.LAUNCH -> Unit
        }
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
            recognizerLaunched = true
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_CODE)
        } catch (_: ActivityNotFoundException) {
            recognizerLaunched = false
            showNoRecognizerGuide()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(
            STATE_RECOGNIZER_LAUNCHED, recognizerLaunched,
        )
        outState.putBoolean(STATE_GUIDE_SHOWN, guideShown)
    }

    override fun onDestroy() {
        guideDialog?.dismiss()
        guideDialog = null
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CODE) {
            finish()
            return
        }
        val results = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
        if (resultCode != RESULT_OK) {
            toast("Voice input cancelled")
            finish()
            return
        }
        // Recheck editor identity and password state before
        // reading or committing anything (round 8): the field
        // may have changed while the recognizer was open.
        val refusal = VoiceSystemVoiceCommit.refusalText(
            startedIn = startedInToken(),
            current = FlorisImeService.currentVoiceEditorToken(),
        )
        if (refusal != null) {
            toast(refusal)
            finish()
            return
        }
        val connection = FlorisImeService.currentInputConnection()
        // Same-process editor: never synchronous-getter our own
        // main thread; spacing hint is optional.
        val charBefore = if (
            io.github.sudiptokumar.functionkeyboard.ime.keyboard3
                .SameProcessEditor.isOwnPackage(
                    startedInToken()?.packageName,
                )
        ) {
            null
        } else {
            connection?.getTextBeforeCursor(1, 0)?.lastOrNull()
        }
        val text = VoiceText.prepare(results, charBefore)
        if (text != null && connection != null) {
            if (!connection.commitText(text, 1)) {
                toast("Voice text could not be inserted")
            }
        } else {
            toast("Voice text could not be inserted")
        }
        finish()
    }

    private fun showNoRecognizerGuide() {
        guideShown = true
        guideDialog = AlertDialog.Builder(this)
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

    companion object {
        private const val REQUEST_CODE = 4711
        private const val STATE_RECOGNIZER_LAUNCHED =
            "voice_recognizer_launched"
        private const val STATE_GUIDE_SHOWN = "voice_guide_shown"
        private const val EXTRA_PACKAGE_NAME = "voice_editor_package"
        private const val EXTRA_FIELD_ID = "voice_editor_field_id"
        private const val EXTRA_INPUT_TYPE = "voice_editor_input_type"
        private const val EXTRA_IS_PASSWORD = "voice_editor_is_password"
        private const val EXTRA_FIELD_NAME = "voice_editor_field_name"
        private const val EXTRA_PRIVATE_IME_OPTIONS =
            "voice_editor_private_ime_options"
        private const val EXTRA_IME_OPTIONS = "voice_editor_ime_options"
        private const val EXTRA_SESSION_ID = "voice_editor_session_id"

        /** Captures the launch editor into the activity intent. */
        fun putEditorToken(intent: Intent, token: VoiceEditorToken) {
            intent.putExtra(EXTRA_PACKAGE_NAME, token.packageName)
            intent.putExtra(EXTRA_FIELD_ID, token.fieldId)
            intent.putExtra(EXTRA_INPUT_TYPE, token.inputType)
            intent.putExtra(EXTRA_IS_PASSWORD, token.isPassword)
            intent.putExtra(EXTRA_FIELD_NAME, token.fieldName)
            intent.putExtra(
                EXTRA_PRIVATE_IME_OPTIONS, token.privateImeOptions,
            )
            intent.putExtra(EXTRA_IME_OPTIONS, token.imeOptions)
            intent.putExtra(EXTRA_SESSION_ID, token.sessionId)
        }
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

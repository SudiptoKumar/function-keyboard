/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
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

import android.content.Context
import androidx.emoji2.text.EmojiCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * EmojiCompat downloadable-font loading is DISABLED.
 *
 * The default config downloads the emoji font through Google's
 * downloadable font provider on GMS devices: network traffic outside
 * this app's own code, which would break the privacy promise that the
 * app's only internet use is a voice pack the user taps Download on.
 * No bundled emoji font ships in the APK either, so the emoji palette
 * uses the system emoji font / painter fallback (already implemented
 * in EmojiPaletteView). [getAsFlow] therefore always emits null.
 */
object FlorisEmojiCompat {
    private val emptyFlow = MutableStateFlow<EmojiCompat?>(null)

    /** No-op: never starts a downloadable-font fetch. */
    fun init(context: Context) {
        // Intentionally empty. See class doc.
    }

    fun getAsFlow(
        replaceAll: Boolean,
        setAsDefaultInstance: Boolean = true,
    ): StateFlow<EmojiCompat?> = emptyFlow
}

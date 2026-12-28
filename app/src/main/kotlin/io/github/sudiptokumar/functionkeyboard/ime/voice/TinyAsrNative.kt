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

/**
 * Own JNI bridge to the vendored TinyASR Rust library
 * (lib/native/src/main/rust/tinyasr, GPL-3.0-or-later, pinned commit
 * 39021c5372df3d311c9968583c60331e03ab097b). The native side lives in
 * lib/native/src/main/rust/src/tinyasr_jni.c and is linked into the
 * existing fl_native library, which FlorisApplication already loads.
 *
 * Handles are opaque native pointers as Long; 0 means failure and
 * [lastError] then holds a plain reason. Session push/finish return
 * the TinyASR JSON event array as a String.
 */
internal object TinyAsrNative {
    external fun lastError(): String

    /** Loads a .tzf pack + Silero VAD (+ optional paragraph model). */
    external fun loadModels(asrPath: String, vadPath: String, paraPath: String?): Long
    external fun freeModels(handle: Long)
    external fun langCount(handle: Long): Int
    external fun lang(handle: Long, index: Int): String?

    external fun sessionNew(models: Long, language: String): Long
    external fun sessionPush(session: Long, pcm: FloatArray): String?
    external fun sessionFinish(session: Long): String?
    external fun sessionFree(session: Long)

    /** Loads tinylid + its VAD; used to pick a pack language. */
    // lidDetect returns "code:probability", or "" when no speech /
    // no candidate matched. Probability is never discarded.
    external fun lidLoad(lidPath: String, vadPath: String): Long
    external fun lidDetect(lid: Long, pcm: FloatArray, candidatesCsv: String): String
    external fun lidFree(lid: Long)
}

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

package io.github.sudiptokumar.functionkeyboard.ime.clipboard

/**
 * Pure, Android-free logic for clipboard tags and privacy guards
 * (v1.3.0 Group B). Kept separate from [ClipboardManager] so the
 * decisions can be unit tested without a device.
 */

// ---------------------------------------------------------------- tags

const val CLIPBOARD_TAG_MAX_COUNT = 10
const val CLIPBOARD_TAG_MAX_LENGTH = 32

/**
 * Normalizes one user-typed tag: trims, drops a leading `#`, lowercases,
 * and collapses any run of whitespace to a single `-`. Returns null for
 * input that has nothing usable left (blank, or only separators), so
 * callers can simply `mapNotNull`. Commas are separators, never part of
 * a tag, which is what makes the comma-joined storage form safe.
 */
fun normalizeClipboardTag(raw: String): String? {
    val tag = raw.trim()
        .removePrefix("#")
        .trim()
        .lowercase()
        .replace(Regex("[\\s,]+"), "-")
        .trim('-')
        .take(CLIPBOARD_TAG_MAX_LENGTH)
        .trimEnd('-')
    return tag.ifEmpty { null }
}

/** Parses free-form tag input such as `"Work, #Urgent  home"` into tags. */
fun parseClipboardTags(input: String): List<String> {
    return input.split(',', ' ', '\n', '\t')
        .mapNotNull(::normalizeClipboardTag)
        .distinct()
        .take(CLIPBOARD_TAG_MAX_COUNT)
}

/** Storage form persisted in the `tags` column (comma-joined, may be ""). */
fun encodeClipboardTags(tags: List<String>): String {
    return tags.mapNotNull(::normalizeClipboardTag)
        .distinct()
        .take(CLIPBOARD_TAG_MAX_COUNT)
        .joinToString(",")
}

fun decodeClipboardTags(encoded: String): List<String> {
    if (encoded.isBlank()) return emptyList()
    return encoded.split(',').mapNotNull(::normalizeClipboardTag).distinct()
}

/** Every distinct tag in use, sorted, for the filter chip row. */
fun allClipboardTags(tagLists: Iterable<List<String>>): List<String> {
    return tagLists.flatMap { it }.distinct().sorted()
}

/**
 * Search match for one clip. The text only matches while it is allowed
 * to be seen ([textVisible] false for a masked sensitive clip), so
 * search can never leak sensitive contents. Tags are user-chosen
 * metadata, not clip contents, so they always match; a leading `#`
 * in the query is ignored.
 */
fun clipboardSearchMatches(
    text: String?,
    tags: List<String>,
    query: String,
    textVisible: Boolean,
): Boolean {
    val q = query.trim().removePrefix("#").trim()
    if (q.isEmpty()) return true
    if (textVisible && text?.contains(q, ignoreCase = true) == true) return true
    return tags.any { it.contains(q, ignoreCase = true) }
}

// ------------------------------------------------------------- expiry

/** Auto-expire window for unpinned history items. Pinned never expire. */
enum class ClipboardAutoExpire(val durationMs: Long?) {
    OFF(null),
    AFTER_1_HOUR(60L * 60L * 1000L),
    AFTER_24_HOURS(24L * 60L * 60L * 1000L),
    AFTER_7_DAYS(7L * 24L * 60L * 60L * 1000L),
}

fun isClipboardItemExpired(
    creationTimestampMs: Long,
    isPinned: Boolean,
    autoExpire: ClipboardAutoExpire,
    nowMs: Long,
): Boolean {
    if (isPinned) return false
    val durationMs = autoExpire.durationMs ?: return false
    // A future timestamp (clock change) is never expired.
    return nowMs - creationTimestampMs >= durationMs
}

// ------------------------------------------------- capture exclusion

/**
 * Well-known password-manager packages. Android does not tell an IME
 * which app set the primary clip, so at runtime this list is matched
 * against the clip label (see [looksLikePasswordManagerLabel]); the
 * package form is kept for the decision function and its tests, and
 * for any future API that does expose the source.
 */
val PASSWORD_MANAGER_PACKAGES: Set<String> = setOf(
    "com.x8bit.bitwarden",
    "com.onepassword.android",
    "com.agilebits.onepassword",
    "com.lastpass.lpandroid",
    "com.dashlane",
    "org.keepass2android.keepass2android",
    "org.keepass2android.keepass2android_nonet",
    "com.kunzisoft.keepass.libre",
    "me.proton.pass.android",
    "com.nordpass.android.app",
    "io.enpass.app",
    "com.callpod.android_apps.keeper",
    "com.siber.roboform",
    "com.keepersecurity.keeper",
    "com.bitwarden.authenticator",
)

private val PASSWORD_MANAGER_LABEL_HINTS: List<String> = listOf(
    "bitwarden", "1password", "lastpass", "dashlane", "keepass",
    "proton pass", "nordpass", "enpass", "keeper", "roboform",
    "password manager", "passwordmanager",
)

fun isPasswordManagerPackage(packageName: String?): Boolean {
    if (packageName.isNullOrBlank()) return false
    val pkg = packageName.trim().lowercase()
    return pkg in PASSWORD_MANAGER_PACKAGES ||
        pkg.contains("keepass") ||
        pkg.contains("passwordmanager") ||
        pkg.contains("password_manager")
}

/**
 * Best-effort password-manager detection from the clip description
 * label, the only source hint Android exposes for the primary clip.
 * Many password managers also set the Android 13 sensitive flag,
 * which is checked separately and is the reliable signal.
 */
fun looksLikePasswordManagerLabel(label: String?): Boolean {
    if (label.isNullOrBlank()) return false
    val normalized = label.trim().lowercase()
    return PASSWORD_MANAGER_LABEL_HINTS.any { normalized.contains(it) }
}

enum class ClipboardCaptureDecision {
    CAPTURE,
    SKIP_SENSITIVE,
    SKIP_PASSWORD_MANAGER,
}

/**
 * Whether a freshly copied clip may be captured into history.
 * Excluding a clip never blocks pasting it; it only keeps it out of
 * the persisted history.
 */
fun clipboardCaptureDecision(
    isSensitive: Boolean,
    sourcePackage: String?,
    clipLabel: String?,
    excludeSensitive: Boolean,
    excludePasswordManagers: Boolean,
): ClipboardCaptureDecision {
    if (excludeSensitive && isSensitive) {
        return ClipboardCaptureDecision.SKIP_SENSITIVE
    }
    if (excludePasswordManagers &&
        (isPasswordManagerPackage(sourcePackage) || looksLikePasswordManagerLabel(clipLabel))
    ) {
        return ClipboardCaptureDecision.SKIP_PASSWORD_MANAGER
    }
    return ClipboardCaptureDecision.CAPTURE
}

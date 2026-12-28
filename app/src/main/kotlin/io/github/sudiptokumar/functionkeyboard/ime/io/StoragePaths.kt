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

package io.github.sudiptokumar.functionkeyboard.ime.io

import okio.IOException
import okio.Path.Companion.toPath
import okio.buffer

// Kept in its own file with no Android/FlorisRef top-level state so the
// containment and unzip-cap logic is unit-testable on the JVM.

/**
 * Path safety for attacker-controlled names (extension import display
 * names, zip entries). Pure and unit-tested.
 */
object StoragePaths {
    /**
     * True when [value] hides a path separator or dot segment behind
     * percent-encoding ("%2f", "%5C", "%2e%2e", double-encoded
     * "%252f", "%25%32%66", ...). Such a string looks like one safe
     * segment to literal checks, then percent-decodes (Android
     * Uri.path) into "../.." and escapes its parent directory, so it
     * must be refused wherever an attacker-controlled name becomes a
     * path. Literal separators are not flagged: callers that accept
     * sub-paths keep working, and basename reduction handles the rest.
     */
    fun hasEncodedPathEscape(value: String): Boolean {
        var current = value
        // Decode layer by layer: each round can reveal a fresh "%2f"
        // hidden by the previous one ("%252f" -> "%2f" -> "/").
        repeat(MAX_DECODE_ROUNDS) {
            val lower = current.lowercase()
            if ("%2f" in lower || "%5c" in lower) return true
            // A segment that is only dots once "%2e" decodes (".",
            // "..", ".%2e", "%2e.") is a traversal segment in hiding.
            for (segment in current.split('/', '\\')) {
                if ("%2e" in segment.lowercase() &&
                    segment.replace("%2e", ".", ignoreCase = true)
                        .let { it == "." || it == ".." }
                ) {
                    return true
                }
            }
            val decoded = percentDecodeOnce(current)
            if (decoded == current) return false
            current = decoded
        }
        // Still changing after the round cap: refuse rather than guess.
        return percentDecodeOnce(current) != current
    }

    /** Decodes valid "%XX" sequences; anything else is left as-is. */
    private fun percentDecodeOnce(value: String): String {
        if ('%' !in value) return value
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val hex = if (value[i] == '%' && i + 2 < value.length) {
                value.substring(i + 1, i + 3).toIntOrNull(16)
            } else {
                null
            }
            if (hex != null) {
                out.append(hex.toChar())
                i += 3
            } else {
                out.append(value[i])
                i++
            }
        }
        return out.toString()
    }

    private const val MAX_DECODE_ROUNDS = 8

    /**
     * Drops directory-entry names that cannot be represented as a
     * sub-ref (percent-encoded separators/dots, "." or ".."), calling
     * [onSkip] for each. One crafted or pre-existing bad name in a
     * folder must not poison the whole listing: callers such as the
     * theme editor, extension indexing and backup restore keep every
     * good entry and simply never see the bad one. The entry itself
     * is left untouched on disk.
     */
    fun filterRepresentableEntryNames(
        names: Iterable<String>,
        onSkip: (String) -> Unit = {},
    ): List<String> {
        return names.filter { name ->
            val representable = name.isNotEmpty() && name != "." && name != ".." &&
                !hasEncodedPathEscape(name)
            if (!representable) onSkip(name)
            representable
        }
    }

    /** Basename only; null when nothing usable remains. */
    fun sanitizeFileName(name: String?): String? {
        // Encoded separators/dots decode after the basename reduction
        // below, so refuse them outright instead of reducing them.
        if (name != null && hasEncodedPathEscape(name)) return null
        val base = name?.trim()
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.filter { it.code >= 0x20 && it.code != 0x7F }
            ?.trim()
        return base?.takeIf { it.isNotEmpty() && it != "." && it != ".." }
    }

    /**
     * Resolves [rel] under [base], or null when it would escape [base]
     * (absolute path, ".." segments, or a normalized path outside).
     */
    fun containedPath(base: okio.Path, rel: okio.Path): okio.Path? {
        if (rel.isAbsolute) return null
        if (rel.segments.any { it == ".." }) return null
        val resolved = (base / rel).normalized()
        val baseNorm = base.normalized()
        val baseSegments = baseNorm.segments
        val resolvedSegments = resolved.segments
        if (resolvedSegments.size < baseSegments.size) return null
        if (resolvedSegments.subList(0, baseSegments.size) != baseSegments) return null
        return resolved
    }

    fun isContained(base: okio.Path, path: okio.Path): Boolean {
        val baseSegments = base.normalized().segments
        val segments = path.normalized().segments
        return segments.size >= baseSegments.size &&
            segments.subList(0, baseSegments.size) == baseSegments
    }
}

const val MAX_UNZIP_ENTRIES = 10_000
const val MAX_UNZIP_TOTAL_BYTES = 1024L * 1024 * 1024
const val MAX_UNZIP_FILE_BYTES = 512L * 1024 * 1024

/** Core of [unzip], split out so caps/containment are unit-testable. */
internal fun unzipPaths(
    srcFs: okio.FileSystem,
    srcPath: okio.Path,
    dstFs: okio.FileSystem,
    dstPath: okio.Path,
    maxEntries: Int = MAX_UNZIP_ENTRIES,
    maxTotalBytes: Long = MAX_UNZIP_TOTAL_BYTES,
    maxFileBytes: Long = MAX_UNZIP_FILE_BYTES,
    onSkippedEntry: (String) -> Unit = {},
) {
    dstFs.createDirectories(dstPath)
    var entries = 0
    var totalBytes = 0L
    // ZipInputStream over the source bytes: entry names are checked
    // directly, and symlink entries are written as plain files, never
    // created as links.
    srcFs.source(srcPath).buffer().inputStream().use { raw ->
        java.util.zip.ZipInputStream(raw).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++entries > maxEntries) {
                    throw IOException("archive has too many entries")
                }
                // An entry whose literal name hides a separator behind
                // percent-encoding ("%2f", "%5c", "%2e%2e") can never be
                // represented as a sub-ref later, so it would poison
                // every listing of its folder. Skip just that entry;
                // the archive's good files still extract. The encoded
                // form is refused, never decoded into a traversal.
                if (StoragePaths.hasEncodedPathEscape(entry.name)) {
                    onSkippedEntry(entry.name)
                    zip.closeEntry()
                    continue
                }
                val entryRel = entry.name.replace('\\', '/').toPath()
                val target = StoragePaths.containedPath(dstPath, entryRel)
                    ?: throw IOException(
                        "archive entry escapes destination: '${entry.name}'",
                    )
                if (entry.isDirectory) {
                    dstFs.createDirectories(target)
                } else {
                    target.parent?.let { dstFs.createDirectories(it) }
                    var fileBytes = 0L
                    dstFs.sink(target).buffer().use { sink ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            fileBytes += read
                            totalBytes += read
                            if (fileBytes > maxFileBytes ||
                                totalBytes > maxTotalBytes
                            ) {
                                throw IOException("archive is larger than allowed")
                            }
                            sink.write(buffer, 0, read)
                        }
                    }
                }
                zip.closeEntry()
            }
        }
    }
    if (entries == 0) {
        throw IOException("archive is empty or not a zip file")
    }
}


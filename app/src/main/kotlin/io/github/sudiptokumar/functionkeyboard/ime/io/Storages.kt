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

import android.util.Log
import kotlinx.serialization.KSerializer
import kotlinx.serialization.StringFormat
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okio.IOException
import okio.Path.Companion.toPath
import okio.buffer
import okio.sink
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.uuid.Uuid

fun Storage.readText(
    ref: FlorisRef,
): String {
    return source(ref).buffer().use { it.readString(Charsets.UTF_8) }
}

fun <T> Storage.readJson(
    ref: FlorisRef,
    serializer: KSerializer<T>,
    config: StringFormat = Json,
): T {
    val jsonStr = readText(ref)
    return config.decodeFromString(serializer, jsonStr)
}

inline fun <reified T> Storage.readJson(
    ref: FlorisRef,
    config: StringFormat = Json,
): T {
    val jsonStr = readText(ref)
    return config.decodeFromString(jsonStr)
}

fun Storage.writeText(
    ref: FlorisRef,
    text: String,
) {
    sink(ref).buffer().use { it.writeString(text, Charsets.UTF_8) }
}

fun <T> Storage.writeJson(
    ref: FlorisRef,
    value: T,
    serializer: KSerializer<T>,
    config: StringFormat = Json,
) {
    val jsonStr = config.encodeToString(serializer, value)
    writeText(ref, jsonStr)
}

inline fun <reified T> Storage.writeJson(
    ref: FlorisRef,
    value: T,
    config: StringFormat = Json,
) {
    val jsonStr = config.encodeToString(value)
    writeText(ref, jsonStr)
}

private val WORKSPACES_BASE_REF = FlorisRef.cache("workspaces")

fun Storage.createWorkspace(): FlorisRef {
    val id = Uuid.random().toHexDashString()
    val ref = WORKSPACES_BASE_REF.subRef(id)
    mkdirs(ref)
    return ref
}

fun Storage.deleteAllWorkspaces() {
    deleteContents(WORKSPACES_BASE_REF)
}

/**
 * Unzips with containment and caps: every entry must resolve inside
 * [dstRef] (zip-slip refused), entry count and total/file sizes are
 * capped while streaming (zip bombs refused), for extension import and
 * backup restore alike.
 */
fun Storage.unzip(
    srcRef: FlorisRef,
    dstRef: FlorisRef,
    maxEntries: Int = MAX_UNZIP_ENTRIES,
    maxTotalBytes: Long = MAX_UNZIP_TOTAL_BYTES,
    maxFileBytes: Long = MAX_UNZIP_FILE_BYTES,
) {
    val (srcFs, srcPath) = resolve(srcRef)
    val (dstFs, dstPath) = resolve(dstRef)
    unzipPaths(
        srcFs, srcPath, dstFs, dstPath, maxEntries, maxTotalBytes, maxFileBytes,
    ) {
        // Entry name is archive-controlled; log the skip, not the name.
        Log.w(
            "FunctionKeyboardStorage",
            "skipping archive entry with percent-encoded separator in its name",
        )
    }
}

fun Storage.zip(srcRef: FlorisRef, dstRef: FlorisRef) {
    val (srcFs, srcPath) = resolve(srcRef)
    val (dstFs, dstPath) = resolve(dstRef)
    ZipOutputStream(dstFs.sink(dstPath).buffer().outputStream()).use { zip ->
        for (path in srcFs.listRecursively(srcPath)) {
            val name = path.relativeTo(srcPath).segments.joinToString("/")
            if (srcFs.metadata(path).isDirectory) {
                zip.putNextEntry(ZipEntry("$name/"))
            } else {
                zip.putNextEntry(ZipEntry(name))
                srcFs.source(path).buffer().use { it.readAll(zip.sink()) }
            }
            zip.closeEntry()
        }
    }
}

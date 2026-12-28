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
import okio.FileMetadata
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Sink
import okio.Source
import okio.buffer

/**
 * An interface providing basic operations on an underlying storage medium.
 *
 * This API is designed to closely follow [okio.FileSystem].
 */
abstract class Storage {
    abstract fun canAccessStorage(ref: FlorisRef): Boolean

    abstract fun resolve(ref: FlorisRef): Pair<FileSystem, Path>

    fun delete(ref: FlorisRef, mustExist: Boolean = false) {
        val (fs, path) = resolve(ref)
        fs.delete(path, mustExist)
    }

    fun deleteContents(ref: FlorisRef) {
        val (fs, path) = resolve(ref)
        fs.listRecursively(path, followSymlinks = false).forEach { subPath ->
            if (subPath != path) {
                fs.deleteRecursively(subPath)
            }
        }
    }

    fun deleteRecursively(ref: FlorisRef, mustExist: Boolean = false) {
        val (fs, path) = resolve(ref)
        fs.deleteRecursively(path, mustExist)
    }

    fun exists(ref: FlorisRef): Boolean {
        val (fs, path) = resolve(ref)
        return fs.exists(path)
    }

    fun list(ref: FlorisRef): List<FlorisRef> {
        val (fs, path) = resolve(ref)
        return representableRefs(ref, fs.list(path).map { it.name })
    }

    fun listOrNull(ref: FlorisRef): List<FlorisRef>? {
        val (fs, path) = resolve(ref)
        return fs.listOrNull(path)?.let { entries ->
            representableRefs(ref, entries.map { it.name })
        }
    }

    /**
     * Maps entry names to sub-refs, skipping any name that cannot be
     * represented (percent-encoded separator/dot segment). One bad
     * file or directory name must never crash or empty a whole
     * listing; good entries are returned as before. The skipped
     * entry stays on disk, it is only invisible through this API.
     * Names are not logged (they may be the user's own file names).
     */
    private fun representableRefs(ref: FlorisRef, names: List<String>): List<FlorisRef> {
        return StoragePaths.filterRepresentableEntryNames(names) {
            Log.w(TAG, "skipping unrepresentable entry name in listing")
        }.mapNotNull { name ->
            runCatching { ref.subRef(name) }
                .onFailure {
                    Log.w(TAG, "skipping entry that cannot be a sub-ref")
                }
                .getOrNull()
        }
    }

    fun metadataOrNull(ref: FlorisRef): FileMetadata? {
        val (fs, path) = resolve(ref)
        return fs.metadataOrNull(path)
    }

    fun mkdirs(ref: FlorisRef) {
        val (fs, path) = resolve(ref)
        fs.createDirectories(path)
    }

    fun source(ref: FlorisRef): Source {
        val (fs, path) = resolve(ref)
        return fs.source(path)
    }

    fun sink(ref: FlorisRef): Sink {
        val (fs, path) = resolve(ref)
        return fs.sink(path)
    }

    fun copy(srcRef: FlorisRef, dstRef: FlorisRef) {
        val (srcFs, srcPath) = resolve(srcRef)
        val (dstFs, dstPath) = resolve(dstRef)
        copyFile(srcFs, srcPath, dstFs, dstPath)
    }

    private fun copyFile(
        srcFs: FileSystem,
        srcPath: Path,
        dstFs: FileSystem,
        dstPath: Path,
    ) {
        if (srcFs === dstFs) {
            srcFs.copy(srcPath, dstPath)
        } else {
            srcFs.source(srcPath).use { source ->
                dstFs.sink(dstPath).buffer().use { sink ->
                    sink.writeAll(source)
                }
            }
        }
    }

    fun copyRecursively(srcRef: FlorisRef, dstRef: FlorisRef) {
        val (srcFs, srcPath) = resolve(srcRef)
        val (dstFs, dstPath) = resolve(dstRef)
        val srcMetadata = srcFs.metadataOrNull(srcPath)
        val dstMetadata = dstFs.metadataOrNull(dstPath)
        if (srcMetadata == null) {
            throw IOException("srcRef must exist and either be a directory or a file")
        }
        if (srcMetadata.isRegularFile) {
            if (dstMetadata != null && dstMetadata.isDirectory) {
                throw IOException("srcRef is a file, but dstRef a directory")
            }
            copyFile(srcFs, srcPath, dstFs, dstPath)
            return
        } else if (srcMetadata.isDirectory) {
            dstFs.metadataOrNull(dstPath)?.let { dstMetadata ->
                if (!dstMetadata.isDirectory) {
                    throw IOException("dstRef exists, but is not a directory")
                }
                if (dstFs.list(dstPath).isNotEmpty()) {
                    throw IOException("dstRef exists, but is a non-empty directory")
                }
            }
            dstFs.createDirectories(dstPath)
            val srcPath = srcFs.canonicalize(srcPath)
            val dstPath = dstFs.canonicalize(dstPath)
            if (srcPath == dstPath) {
                throw IOException("srcRef and dstRef point to same dir")
            }
            for (entrySrcPath in srcFs.listRecursively(srcPath)) {
                val entryDstPath = dstPath / entrySrcPath.relativeTo(srcPath)
                if (srcFs.metadata(entrySrcPath).isDirectory) {
                    dstFs.createDirectories(entryDstPath)
                } else {
                    copyFile(srcFs, entrySrcPath, dstFs, entryDstPath)
                }
            }

        } else {
            throw IOException("srcRef must exist and either be a directory or a file")
        }
    }

    fun atomicMove(srcRef: FlorisRef, dstRef: FlorisRef) {
        val (srcFs, srcPath) = resolve(srcRef)
        val (dstFs, dstPath) = resolve(dstRef)
        if (srcFs === dstFs) {
            srcFs.atomicMove(srcPath, dstPath)
        } else {
            throw IOException("atomic move requires same fs, but was different: srcFs=$srcFs, dstFs=$dstFs")
        }
    }

    private companion object {
        const val TAG = "FunctionKeyboardStorage"
    }
}

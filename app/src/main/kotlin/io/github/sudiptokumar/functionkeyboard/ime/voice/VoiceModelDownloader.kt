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

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The ONLY network code in Function Keyboard.
 *
 * It runs only when the user taps Download on a voice language in
 * Settings > Voice input. It performs HTTPS GET requests to an allowlist
 * of model hosts, sends no cookies, no account data and nothing about
 * the user or their typing, and verifies every file against a pinned
 * SHA-256 before it is installed. There is no analytics, no update
 * check and no other network path in the app.
 */
object VoiceModelDownloader {

    /** Hosts a model download may ever contact (including redirects). */
    val ALLOWED_HOSTS = setOf(
        "huggingface.co",
        "cdn-lfs.huggingface.co",
        "cdn-lfs-us-1.huggingface.co",
        "cas-bridge.xethub.hf.co",
        // HF Xet bridge CDN (verified redirect host 2026-12-20)
        "us.aws.cdn.hf.co",
        "eu.aws.cdn.hf.co",
    )

    fun isAllowedUrl(url: String): Boolean {
        val parsed = runCatching { URL(url) }.getOrNull() ?: return false
        // Userinfo ("https://allowed@evil/") is refused outright:
        // no model URL or redirect ever carries credentials.
        return parsed.protocol == "https" && parsed.host in ALLOWED_HOSTS &&
            parsed.userInfo == null &&
            (parsed.port == -1 || parsed.port == 443)
    }

    /**
     * Validates a 206 Content-Range header against the resume offset.
     * Returns true only for "bytes <existing>-<end>/<total>" with the
     * pinned total (or "*").
     */
    internal fun isValidContentRange(header: String?, existing: Long, sizeBytes: Long): Boolean {
        val match = header?.trim()?.let {
            Regex("""bytes (\d+)-(\d+)/(\d+|\*)""").matchEntire(it)
        } ?: return false
        val start = match.groupValues[1].toLongOrNull() ?: return false
        val end = match.groupValues[2].toLongOrNull() ?: return false
        val total = match.groupValues[3]
        return start == existing && end >= start && end < sizeBytes &&
            (total == "*" || total.toLongOrNull() == sizeBytes)
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun isOnWifi(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return unmetered && (
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            )
    }

    sealed interface Progress {
        data class Downloading(val fraction: Float) : Progress
        data object Verifying : Progress
    }

    /**
     * Downloads [files] into [targetDir] (resuming partial files),
     * verifying size + SHA-256 of each, then safely decompressing the
     * .gz model data (fixed output name, hard size cap; models are
     * data, never executable code) and writing an install marker.
     * On failure partial downloads stay for resume; a checksum
     * mismatch is deleted.
     */
    // One download at a time across the whole app: parallel taps queue
    // instead of racing on the shared helper files / .part files.
    private val downloadMutex = Mutex()

    suspend fun downloadFiles(
        files: List<VoiceModelFile>,
        targetDir: File,
        shouldContinue: () -> Boolean = { true },
        onProgress: (Progress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        downloadMutex.withLock {
            targetDir.mkdirs()
            val totalBytes = files.sumOf { it.sizeBytes }.coerceAtLeast(1L)
            var doneBytes = 0L
            for (file in files) {
                ensureActive()
                if (!shouldContinue()) {
                    throw IllegalStateException(
                        "Wi-Fi only is on and Wi-Fi disconnected. Download paused",
                    )
                }
                // Legacy v1 marker: upgrade in place from the file
                // already on disk instead of downloading it again.
                VoiceModelStore.migrateLegacyMarker(targetDir, file)
                if (VoiceModelStore.isFileInstalled(targetDir, file)) {
                    doneBytes += file.sizeBytes
                    onProgress(Progress.Downloading(doneBytes.toFloat() / totalBytes))
                    continue
                }
                val dest = File(targetDir, file.name)
                // Reuse a verified .gz already on disk (for example
                // rotation or process death during decompression):
                // decompress from it instead of downloading again.
                // The size + SHA-256 check below still gates install.
                val reusable = dest.isFile &&
                    dest.length() == file.sizeBytes &&
                    sha256Hex(dest).equals(file.sha256, ignoreCase = true)
                if (!reusable) {
                    downloadFile(file, dest, shouldContinue) { fileDone ->
                        onProgress(
                            Progress.Downloading(
                                (doneBytes + fileDone).toFloat() / totalBytes,
                            ),
                        )
                    }
                }
                ensureActive()
                onProgress(Progress.Verifying)
                if (dest.length() != file.sizeBytes ||
                    !sha256Hex(dest).equals(file.sha256, ignoreCase = true)
                ) {
                    dest.delete()
                    throw IllegalStateException(
                        "Downloaded file failed verification: ${file.name}",
                    )
                }
                ensureActive()
                // Remove any stale marker before replacing the model, so a
                // cancelled install can never look installed.
                File(targetDir, file.markerName).delete()
                decompressModel(dest, File(targetDir, file.installedName))
                ensureActive()
                dest.delete()
                val installed = File(targetDir, file.installedName)
                writeMarkerAtomically(
                    File(targetDir, file.markerName),
                    VoiceModelStore.markerContent(file, installed),
                )
                doneBytes += file.sizeBytes
                onProgress(Progress.Downloading(doneBytes.toFloat() / totalBytes))
            }
        }
    }

    private fun writeMarkerAtomically(marker: File, content: String) {
        val tmp = File(marker.parentFile, marker.name + ".tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(marker)) {
            tmp.copyTo(marker, overwrite = true)
            tmp.delete()
        }
    }

    suspend fun download(
        model: VoiceLanguageModel,
        targetDir: File,
        shouldContinue: () -> Boolean = { true },
        onProgress: (Progress) -> Unit,
    ) = downloadFiles(model.files, targetDir, shouldContinue, onProgress)

    /**
     * Decompresses one verified .gz model file. The output name comes
     * from the pinned catalog (never from archive entries), path
     * separators are refused, and output is capped so a corrupt or
     * hostile file cannot fill storage.
     */
    internal fun decompressModel(gz: File, dest: File, maxBytes: Long = MAX_MODEL_BYTES) {
        require(dest.name.isNotBlank() && '/' !in dest.name && '\\' !in dest.name) {
            "Unsafe model file name"
        }
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        var written = 0L
        GZIPInputStream(gz.inputStream()).use { input ->
            FileOutputStream(tmp).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    written += read
                    if (written > maxBytes) {
                        tmp.delete()
                        throw IllegalStateException("Model file is larger than expected")
                    }
                    output.write(buffer, 0, read)
                }
                output.flush()
                runCatching { output.channel.force(true) }
            }
        }
        // Replace via a backup so a failed rename/copy never leaves a
        // truncated model where a working one was.
        val backup = File(dest.parentFile, dest.name + ".bak")
        backup.delete()
        val hadDest = dest.exists() && dest.renameTo(backup)
        try {
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            backup.delete()
        } catch (e: Exception) {
            dest.delete()
            if (hadDest) backup.renameTo(dest)
            throw e
        }
    }

    private const val MAX_MODEL_BYTES = 256L * 1024 * 1024

    private suspend fun downloadFile(
        file: VoiceModelFile,
        dest: File,
        shouldContinue: () -> Boolean,
        onBytes: (Long) -> Unit,
    ) {
        require(isAllowedUrl(file.url)) { "Model URL host is not allowlisted" }
        val part = File(dest.parentFile, dest.name + ".part")
        var existing = if (part.isFile) part.length() else 0L
        if (existing > file.sizeBytes) {
            part.delete()
            existing = 0L
        }
        if (existing == file.sizeBytes && existing > 0) {
            // Complete partial from a crash before rename: keep it; the
            // caller verifies size + SHA-256 before installing.
            onBytes(existing)
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }
            return
        }

        var url = file.url
        var redirects = 0
        var restartedAfterBadRange = false
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!shouldContinue()) {
                throw IllegalStateException(
                    "Wi-Fi only is on and Wi-Fi disconnected. Download paused",
                )
            }
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("User-Agent", "FunctionKeyboard-ModelDownload")
            if (existing > 0) {
                connection.setRequestProperty("Range", "bytes=$existing-")
            }
            try {
                val code = connection.responseCode
                if (code in REDIRECT_CODES) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IllegalStateException("Download redirect without location")
                    val next = URL(URL(url), location).toString()
                    require(isAllowedUrl(next)) { "Download redirect host is not allowlisted" }
                    url = next
                    if (++redirects > 5) throw IllegalStateException("Too many redirects")
                    continue
                }
                val append = existing > 0 && code == HttpURLConnection.HTTP_PARTIAL
                if (append && !isValidContentRange(
                        connection.getHeaderField("Content-Range"),
                        existing,
                        file.sizeBytes,
                    )
                ) {
                    // Wrong-offset resume would corrupt the file: drop the
                    // partial and restart once from zero.
                    if (restartedAfterBadRange) {
                        throw IllegalStateException("Download resume failed: ${file.name}")
                    }
                    restartedAfterBadRange = true
                    part.delete()
                    existing = 0L
                    url = file.url
                    redirects = 0
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK && !append) {
                    throw IllegalStateException("Download failed (HTTP $code)")
                }
                if (!append) existing = 0L
                var written = existing
                onBytes(written)
                connection.inputStream.use { input ->
                    FileOutputStream(part, append).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (!shouldContinue()) {
                                throw IllegalStateException(
                                    "Wi-Fi only is on and Wi-Fi disconnected. " +
                                        "Download paused",
                                )
                            }
                            val read = input.read(buffer)
                            if (read < 0) break
                            written += read
                            if (written > file.sizeBytes) {
                                throw IllegalStateException(
                                    "Downloaded file is larger than expected: ${file.name}",
                                )
                            }
                            output.write(buffer, 0, read)
                            onBytes(written)
                        }
                    }
                }
                break
            } catch (e: CancellationException) {
                throw e
            } finally {
                connection.disconnect()
            }
        }
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
    }

    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
}

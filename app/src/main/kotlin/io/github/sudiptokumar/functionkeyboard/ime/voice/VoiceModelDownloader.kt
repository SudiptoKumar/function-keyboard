/*
 * Copyright (C) 2026 The Function Keyboard Contributors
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

package io.github.sudiptokumar.functionkeyboard.ime.voice

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    )

    fun isAllowedUrl(url: String): Boolean {
        val parsed = runCatching { URL(url) }.getOrNull() ?: return false
        return parsed.protocol == "https" && parsed.host in ALLOWED_HOSTS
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
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    sealed interface Progress {
        data class Downloading(val fraction: Float) : Progress
        data object Verifying : Progress
    }

    /**
     * Downloads every file of [model] into [targetDir] (resuming partial
     * files), verifying size + SHA-256 of each. On any failure the partial
     * files stay for resume except a checksum mismatch, which is deleted.
     */
    suspend fun download(
        model: VoiceLanguageModel,
        targetDir: File,
        onProgress: (Progress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        targetDir.mkdirs()
        val totalBytes = model.files.sumOf { it.sizeBytes }.coerceAtLeast(1L)
        var doneBytes = 0L
        for (file in model.files) {
            val dest = File(targetDir, file.name)
            if (dest.isFile && dest.length() == file.sizeBytes &&
                sha256Hex(dest).equals(file.sha256, ignoreCase = true)
            ) {
                doneBytes += file.sizeBytes
                onProgress(Progress.Downloading(doneBytes.toFloat() / totalBytes))
                continue
            }
            downloadFile(file, dest) { fileDone ->
                onProgress(
                    Progress.Downloading(
                        (doneBytes + fileDone).toFloat() / totalBytes,
                    ),
                )
            }
            onProgress(Progress.Verifying)
            if (dest.length() != file.sizeBytes ||
                !sha256Hex(dest).equals(file.sha256, ignoreCase = true)
            ) {
                dest.delete()
                throw IllegalStateException(
                    "Downloaded file failed verification: ${file.name}",
                )
            }
            doneBytes += file.sizeBytes
            onProgress(Progress.Downloading(doneBytes.toFloat() / totalBytes))
        }
    }

    private suspend fun downloadFile(
        file: VoiceModelFile,
        dest: File,
        onBytes: (Long) -> Unit,
    ) {
        require(isAllowedUrl(file.url)) { "Model URL host is not allowlisted" }
        val part = File(dest.parentFile, dest.name + ".part")
        var existing = if (part.isFile) part.length() else 0L
        if (existing >= file.sizeBytes) {
            part.delete()
            existing = 0L
        }

        var url = file.url
        var redirects = 0
        while (true) {
            currentCoroutineContext().ensureActive()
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
                if (code in 301..308) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IllegalStateException("Download redirect without location")
                    val next = URL(URL(url), location).toString()
                    require(isAllowedUrl(next)) { "Download redirect host is not allowlisted" }
                    url = next
                    if (++redirects > 5) throw IllegalStateException("Too many redirects")
                    continue
                }
                val append = existing > 0 && code == HttpURLConnection.HTTP_PARTIAL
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
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            written += read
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
}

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

package io.github.sudiptokumar.functionkeyboard.ime.io

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import okio.IOException
import okio.Path.Companion.toPath

/** Gate 5 H1: extension-import / unzip path traversal and zip caps. */
class StoragePathsTest : FunSpec({

    test("display name is reduced to a basename") {
        StoragePaths.sanitizeFileName("../../evil.zip") shouldBe "evil.zip"
        StoragePaths.sanitizeFileName("..\\..\\evil.zip") shouldBe "evil.zip"
        StoragePaths.sanitizeFileName("/etc/passwd") shouldBe "passwd"
        StoragePaths.sanitizeFileName("theme.flex") shouldBe "theme.flex"
        StoragePaths.sanitizeFileName("..") shouldBe null
        StoragePaths.sanitizeFileName("") shouldBe null
        StoragePaths.sanitizeFileName(null) shouldBe null
    }

    test("percent-encoded separators and dots are refused, not reduced") {
        // Gate 5 R1: "..%2f..%2fevil.zip" looks like one segment to
        // literal checks, then Uri.path decodes it into a traversal.
        for (name in listOf(
            "..%2f..%2fevil.zip",
            "..%2F..%2Fevil.zip",
            "..%5c..%5cevil.zip",
            "..%5Cevil.zip",
            "%2e%2e%2fevil.zip",
            "%2e%2e/evil.zip",
            ".%2e/evil.zip",
            // Double-encoded: one decode reveals "%2f", the next "/".
            "..%252f..%252fevil.zip",
            "..%252Fevil.zip",
            "..%255cevil.zip",
            "%252e%252e%252fevil.zip",
            // Encoded digits hide the second layer too.
            "..%25%32%66..%25%32%66evil.zip",
        )) {
            StoragePaths.hasEncodedPathEscape(name) shouldBe true
            StoragePaths.sanitizeFileName(name) shouldBe null
        }
        // Ordinary names, literal separators and a plain "%" still work.
        StoragePaths.hasEncodedPathEscape("theme.flex") shouldBe false
        StoragePaths.hasEncodedPathEscape("sub/theme.flex") shouldBe false
        StoragePaths.hasEncodedPathEscape("100% theme.flex") shouldBe false
        StoragePaths.sanitizeFileName("100% theme.flex") shouldBe "100% theme.flex"
        StoragePaths.sanitizeFileName("my%20theme.flex") shouldBe "my%20theme.flex"
    }

    test("encoded display name cannot escape the import workspace in cache") {
        // Simulate the import flow: workspace inside cacheDir, the
        // provider DISPLAY_NAME is attacker-controlled. Every encoded
        // traversal is refused before a path exists, and even the
        // fully decoded form is refused by containment, so nothing
        // can land outside the workspace (or elsewhere in cache).
        val cache = "/data/cache".toPath()
        val workspace = "/data/cache/workspaces/abc".toPath()
        for (displayName in listOf(
            "..%2f..%2fevil.zip",
            "..%252f..%252fevil.zip",
            "%2e%2e%5cevil.zip",
        )) {
            StoragePaths.sanitizeFileName(displayName) shouldBe null
        }
        StoragePaths.containedPath(workspace, "../../evil.zip".toPath()) shouldBe null
        StoragePaths.isContained(cache, "/data/cache/evil.zip".toPath()) shouldBe true
        StoragePaths.isContained(workspace, "/data/cache/evil.zip".toPath()) shouldBe false
        // A normal import name stays inside the workspace.
        val ok = StoragePaths.sanitizeFileName("theme.flex")!!
        StoragePaths.containedPath(workspace, ok.toPath())
            .toString() shouldBe "/data/cache/workspaces/abc/theme.flex"
    }

    test("contained path refuses escapes") {
        val base = "/data/workspaces/abc".toPath()
        StoragePaths.containedPath(base, "file.zip".toPath())
            .toString() shouldBe "/data/workspaces/abc/file.zip"
        StoragePaths.containedPath(base, "sub/file.zip".toPath())
            .toString() shouldBe "/data/workspaces/abc/sub/file.zip"
        StoragePaths.containedPath(base, "../../x".toPath()) shouldBe null
        StoragePaths.containedPath(base, "../abc2/x".toPath()) shouldBe null
        StoragePaths.containedPath(base, "/etc/passwd".toPath()) shouldBe null
    }

    fun writeZip(file: File, entries: Map<String, String>) {
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
    }

    // FakeFileSystem: FileSystem.SYSTEM cannot initialise in unit tests.
    fun fakeFsWithZip(entries: Map<String, String>): Pair<okio.fakefilesystem.FakeFileSystem, okio.Path> {
        val tmp = java.io.File.createTempFile("unzip-test", ".zip")
        try {
            writeZip(tmp, entries)
            val fs = okio.fakefilesystem.FakeFileSystem()
            val zipPath = "/in.zip".toPath()
            fs.write(zipPath) { write(tmp.readBytes()) }
            return fs to zipPath
        } finally {
            tmp.delete()
        }
    }

    test("unzip extracts normal entries inside destination") {
        val (fs, zipPath) = fakeFsWithZip(mapOf("a.txt" to "hello", "sub/b.txt" to "world"))
        unzipPaths(fs, zipPath, fs, "/out".toPath())
        fs.read("/out/a.txt".toPath()) { readUtf8() } shouldBe "hello"
        fs.read("/out/sub/b.txt".toPath()) { readUtf8() } shouldBe "world"
    }

    test("unzip never writes outside destination for ../ entries") {
        val (fs, zipPath) = fakeFsWithZip(mapOf("../evil.txt" to "pwned"))
        runCatching { unzipPaths(fs, zipPath, fs, "/out".toPath()) }
        fs.exists("/evil.txt".toPath()) shouldBe false
    }

    test("listing skips unrepresentable names, good entries survive") {
        // F1: one literal "%2f"/"%5c"/"%2e%2e" name in a folder used
        // to poison Storage.list/listOrNull through subRef's throw,
        // crashing the theme editor and emptying the extension
        // index. The listing filter must drop only the bad names.
        val skipped = mutableListOf<String>()
        val names = listOf(
            "good.ttf",
            "bad%2ffont.ttf",
            "100% theme.png",
            "bad%5cimage.png",
            "%2e%2e",
            "..",
            "my%20theme.flex",
            "also-good.json",
        )
        StoragePaths.filterRepresentableEntryNames(names) { skipped += it } shouldBe
            listOf("good.ttf", "100% theme.png", "my%20theme.flex", "also-good.json")
        skipped shouldBe listOf("bad%2ffont.ttf", "bad%5cimage.png", "%2e%2e", "..")
        // A folder with only good names is unchanged, order kept.
        StoragePaths.filterRepresentableEntryNames(listOf("a", "b")) shouldBe listOf("a", "b")
    }

    test("unzip skips percent-encoded entries, good files survive") {
        // F1: a crafted theme zip with one bad fonts/images entry
        // must not fail the whole import or plant a name that later
        // poisons listings. Bad entries are refused, never decoded.
        val (fs, zipPath) = fakeFsWithZip(
            mapOf(
                "extension.json" to "{}",
                "fonts/good.ttf" to "font",
                "fonts/bad%2ffont.ttf" to "evil",
                "images/bad%5cimage.png" to "evil",
                "%2e%2e/evil.txt" to "evil",
                "stylesheets/theme.json" to "{}",
            ),
        )
        val skipped = mutableListOf<String>()
        unzipPaths(fs, zipPath, fs, "/out".toPath(), onSkippedEntry = { skipped += it })
        fs.read("/out/extension.json".toPath()) { readUtf8() } shouldBe "{}"
        fs.read("/out/fonts/good.ttf".toPath()) { readUtf8() } shouldBe "font"
        fs.read("/out/stylesheets/theme.json".toPath()) { readUtf8() } shouldBe "{}"
        fs.exists("/out/fonts/bad%2ffont.ttf".toPath()) shouldBe false
        fs.exists("/out/images/bad%5cimage.png".toPath()) shouldBe false
        fs.exists("/evil.txt".toPath()) shouldBe false
        skipped shouldBe listOf(
            "fonts/bad%2ffont.ttf",
            "images/bad%5cimage.png",
            "%2e%2e/evil.txt",
        )
        // The extracted folder lists cleanly: no poisoned name remains.
        StoragePaths.filterRepresentableEntryNames(
            fs.list("/out/fonts".toPath()).map { it.name },
        ) shouldBe listOf("good.ttf")
    }

    test("unzip caps total size and entry count") {
        val (fs1, zip1) = fakeFsWithZip(mapOf("a.txt" to "x".repeat(2048)))
        shouldThrow<IOException> {
            unzipPaths(fs1, zip1, fs1, "/out".toPath(), maxTotalBytes = 1024)
        }
        val (fs2, zip2) = fakeFsWithZip((1..5).associate { "f$it.txt" to "x" })
        shouldThrow<IOException> {
            unzipPaths(fs2, zip2, fs2, "/out".toPath(), maxEntries = 3)
        }
    }
})

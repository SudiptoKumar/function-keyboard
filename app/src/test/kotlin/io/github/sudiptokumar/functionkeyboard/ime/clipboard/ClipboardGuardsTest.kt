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

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ClipboardGuardsTest : FunSpec({

    context("tag normalization and parsing") {
        test("normalizes case, hash prefix and whitespace") {
            normalizeClipboardTag("  #Work Stuff ") shouldBe "work-stuff"
            normalizeClipboardTag("URGENT") shouldBe "urgent"
            normalizeClipboardTag("   ") shouldBe null
            normalizeClipboardTag("#") shouldBe null
        }

        test("parses comma and space separated input, dedupes") {
            parseClipboardTags("Work, #urgent  home, work") shouldBe
                listOf("work", "urgent", "home")
            parseClipboardTags("") shouldBe emptyList()
            parseClipboardTags(" , , ") shouldBe emptyList()
        }

        test("caps count and length") {
            val many = (1..20).joinToString(",") { "tag$it" }
            parseClipboardTags(many).size shouldBe CLIPBOARD_TAG_MAX_COUNT
            normalizeClipboardTag("a".repeat(64))!!.length shouldBe
                CLIPBOARD_TAG_MAX_LENGTH
        }

        test("encode/decode round-trips and empty means no tags") {
            encodeClipboardTags(listOf("Work", "#Home")) shouldBe "work,home"
            decodeClipboardTags("work,home") shouldBe listOf("work", "home")
            decodeClipboardTags("") shouldBe emptyList()
            encodeClipboardTags(emptyList()) shouldBe ""
        }

        test("all tags are distinct and sorted for the chip row") {
            allClipboardTags(
                listOf(listOf("work", "home"), listOf("urgent", "work"), emptyList()),
            ) shouldBe listOf("home", "urgent", "work")
        }
    }

    context("search covers text and tags") {
        test("matches text and tags, hash prefix optional") {
            clipboardSearchMatches("hello world", listOf("work"), "wor", true) shouldBe true
            clipboardSearchMatches("hello", listOf("work"), "#work", true) shouldBe true
            clipboardSearchMatches("hello", listOf("work"), "home", true) shouldBe false
            clipboardSearchMatches(null, listOf("photo"), "photo", true) shouldBe true
        }

        test("masked sensitive text never matches, its tags still do") {
            clipboardSearchMatches("secret123", listOf("bank"), "secret", false) shouldBe false
            clipboardSearchMatches("secret123", listOf("bank"), "bank", false) shouldBe true
        }
    }

    context("auto-expire unpinned") {
        val hour = 60L * 60L * 1000L
        test("off never expires") {
            isClipboardItemExpired(0L, false, ClipboardAutoExpire.OFF, 100 * hour) shouldBe false
        }
        test("expires at and after the window, not before") {
            isClipboardItemExpired(0L, false, ClipboardAutoExpire.AFTER_1_HOUR, hour - 1) shouldBe false
            isClipboardItemExpired(0L, false, ClipboardAutoExpire.AFTER_1_HOUR, hour) shouldBe true
            isClipboardItemExpired(0L, false, ClipboardAutoExpire.AFTER_24_HOURS, 24 * hour) shouldBe true
            isClipboardItemExpired(0L, false, ClipboardAutoExpire.AFTER_7_DAYS, 6 * 24 * hour) shouldBe false
            isClipboardItemExpired(0L, false, ClipboardAutoExpire.AFTER_7_DAYS, 7 * 24 * hour) shouldBe true
        }
        test("pinned and future timestamps never expire") {
            isClipboardItemExpired(0L, true, ClipboardAutoExpire.AFTER_1_HOUR, 100 * hour) shouldBe false
            isClipboardItemExpired(100 * hour, false, ClipboardAutoExpire.AFTER_1_HOUR, 0L) shouldBe false
        }
    }

    context("capture exclusion decision") {
        test("sensitive clip is skipped only when the guard is on") {
            clipboardCaptureDecision(
                isSensitive = true, sourcePackage = null, clipLabel = null,
                excludeSensitive = true, excludePasswordManagers = true,
            ) shouldBe ClipboardCaptureDecision.SKIP_SENSITIVE
            clipboardCaptureDecision(
                isSensitive = true, sourcePackage = null, clipLabel = null,
                excludeSensitive = false, excludePasswordManagers = true,
            ) shouldBe ClipboardCaptureDecision.CAPTURE
        }

        test("password manager by package and by label") {
            clipboardCaptureDecision(
                isSensitive = false, sourcePackage = "com.x8bit.bitwarden", clipLabel = null,
                excludeSensitive = true, excludePasswordManagers = true,
            ) shouldBe ClipboardCaptureDecision.SKIP_PASSWORD_MANAGER
            clipboardCaptureDecision(
                isSensitive = false, sourcePackage = null, clipLabel = "Bitwarden",
                excludeSensitive = true, excludePasswordManagers = true,
            ) shouldBe ClipboardCaptureDecision.SKIP_PASSWORD_MANAGER
            clipboardCaptureDecision(
                isSensitive = false, sourcePackage = "com.x8bit.bitwarden", clipLabel = "Bitwarden",
                excludeSensitive = true, excludePasswordManagers = false,
            ) shouldBe ClipboardCaptureDecision.CAPTURE
        }

        test("ordinary clips are captured") {
            clipboardCaptureDecision(
                isSensitive = false, sourcePackage = "com.example.notes", clipLabel = "text",
                excludeSensitive = true, excludePasswordManagers = true,
            ) shouldBe ClipboardCaptureDecision.CAPTURE
            isPasswordManagerPackage("org.keepass2android.keepass2android") shouldBe true
            isPasswordManagerPackage("com.example.passwords") shouldBe false
            looksLikePasswordManagerLabel(null) shouldBe false
            looksLikePasswordManagerLabel("plain text") shouldBe false
        }
    }
})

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

package io.github.sudiptokumar.functionkeyboard.ime.keyboard3.extension

import android.net.Uri
import io.github.sudiptokumar.functionkeyboard.ime.io.FlorisRef
import io.github.sudiptokumar.functionkeyboard.ime.io.Storage
import io.github.sudiptokumar.functionkeyboard.ime.io.readText
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeController
import io.github.sudiptokumar.functionkeyboard.lib.devtools.flogError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.k3lp.lib.meta.source.SourceFileRef
import org.k3lp.lib.meta.source.TextSourceFile
import org.k3lp.lib.text.K3Descriptor
import org.k3lp.lib.text.WillRequireMigrationToRichErrors
import org.k3lp.model.K3CompileResult
import org.k3lp.model.K3ImpliedImports
import org.k3lp.model.K3ImportResolver
import org.k3lp.model.compileToModel

private val SCOPE_FOUNDATION = K3Descriptor("fl", "ext", "io.github.sudiptokumar.functionkeyboard.k3.foundation")

/**
 * Loads the bundled keyboard3 file for [keyboardFile] (a path inside the k3
 * foundation extension, e.g. `keyboard/qwerty.xml` as resolved by
 * [io.github.sudiptokumar.functionkeyboard.ime.core.LanguageCatalog]) and
 * switches the IME to it. The file must come from the active language; the
 * previous placeholder always loaded the German QWERTZ keyboard, which is
 * why a fresh install typed German while settings promised English/QWERTY.
 */
// TODO this is just a placeholder testing code, must be replaced by proper logic & extension-aware logic
@OptIn(WillRequireMigrationToRichErrors::class)
suspend fun loadFoundationKeyboard(imeController: ImeController, storage: Storage, keyboardFile: String) {
    suspend fun loadAssetFile(path: String): TextSourceFile {
        val xml = withContext(Dispatchers.IO) {
            val ref = FlorisRef.assets("extensions/io.github.sudiptokumar.functionkeyboard.k3.foundation/$path")
            storage.readText(ref)
        }
        val sourceFile = TextSourceFile(object : SourceFileRef {
            override fun toString(): String {
                return "toString()"
            }
        }, xml)
        return sourceFile
    }
    val importResolver = K3ImportResolver { path, _ ->
        val relPath = "import/" + runCatching { Uri.parse(path).path?.removePrefix("/") ?: "" }.getOrDefault(path)
        loadAssetFile(relPath)
    }
    val impliedImports = K3ImpliedImports(
        displays = listOf("flex://io.github.sudiptokumar.functionkeyboard.k3.foundation/displays-implied.xml"),
        keys = listOf("flex://io.github.sudiptokumar.functionkeyboard.k3.foundation/keys-implied.xml"),
    )
    val file = loadAssetFile(keyboardFile)
    val result = file.compileToModel(importResolver, impliedImports)
    for (report in result.reports) {
        flogError { report.cause?.stackTraceToString() ?: "" }
    }
    if (result is K3CompileResult.Success) {
        imeController.updateState {
            switchModel(result.model)
        }
    }
}

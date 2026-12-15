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

package io.github.sudiptokumar.functionkeyboard.ime.extension

import io.github.sudiptokumar.functionkeyboard.BuildConfig
import io.github.sudiptokumar.functionkeyboard.ime.io.Storage
import org.k3lp.lib.meta.report.Report
import org.k3lp.lib.meta.report.ReportLevel

class ExtensionIndex(
    val storage: Storage,
    val extensions: Map<String, Extension<*>> = emptyMap(),
    val reports: List<Report>,
) {
    val isValid: Boolean = reports.none { it.level == ReportLevel.ERROR }

    /**
     * Generates the update-check url. There is no addons store for
     * Function Keyboard; extension updates are published with app releases,
     * so this opens the GitHub releases page in the browser. The app itself
     * has no INTERNET permission and never fetches this url.
     */
    internal fun generateUpdateUrl(): String {
        return "${BuildConfig.REPO_URL}/releases"
    }
}

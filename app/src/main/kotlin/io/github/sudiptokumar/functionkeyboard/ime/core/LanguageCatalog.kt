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

package io.github.sudiptokumar.functionkeyboard.ime.core

import io.github.sudiptokumar.functionkeyboard.lib.FlorisLocale

/**
 * One keyboard layout a language can be typed with. [keyboardFile] is the
 * keyboard3 XML file bundled in the k3 foundation extension; every entry in
 * [LanguageCatalog] is backed by a real bundled file, so a language is only
 * offered when its keyboard actually exists.
 */
data class KeyboardLayoutOption(
    val layoutId: String,
    val label: String,
    val keyboardFile: String = "keyboard/$layoutId.xml",
)

/**
 * One addable language with its layout choices, in preference order. The
 * first layout is the default when the language is added.
 */
data class LanguageOption(
    val localeTag: String,
    val layouts: List<KeyboardLayoutOption>,
    val aliases: List<String> = emptyList(),
) {
    val locale: FlorisLocale get() = FlorisLocale.fromTag(localeTag)
    val defaultLayout: KeyboardLayoutOption get() = layouts.first()
}

/**
 * The languages offered in Settings > Languages & layouts and the keyboard
 * file each added language (subtype) resolves to.
 *
 * Layout rows for the generated keyboards come from the bundled legacy
 * layout JSONs of the same name; `qwerty` is hand-derived from `qwertz`.
 * Languages whose standard layout is plain QWERTY reuse the QWERTY keyboard
 * file (their spacebar name still follows the chosen language).
 */
object LanguageCatalog {
    private val qwerty = KeyboardLayoutOption("qwerty", "QWERTY")
    private val qwertz = KeyboardLayoutOption("qwertz", "QWERTZ")

    val languages: List<LanguageOption> = listOf(
        LanguageOption(
            "en-US",
            listOf(
                qwerty,
                KeyboardLayoutOption("dvorak", "Dvorak"),
                KeyboardLayoutOption("colemak", "Colemak"),
            ),
        ),
        LanguageOption(
            "bn-BD",
            listOf(KeyboardLayoutOption("bengali_unijoy", "Unijoy")),
            aliases = listOf("Bangla", "Bengali", "বাংলা"),
        ),
        LanguageOption(
            "hi-IN",
            listOf(KeyboardLayoutOption("hindi_in", "Devanagari")),
            aliases = listOf("Hindi", "हिन्दी", "हिंदी"),
        ),
        LanguageOption("de-DE", listOf(qwertz)),
        LanguageOption("de-CH", listOf(KeyboardLayoutOption("swiss_german", "QWERTZ (Swiss)"))),
        LanguageOption("fr-FR", listOf(KeyboardLayoutOption("azerty", "AZERTY"))),
        LanguageOption("fr-CA", listOf(KeyboardLayoutOption("canadian_french", "QWERTY (Canadian)"))),
        LanguageOption("fr-CH", listOf(KeyboardLayoutOption("swiss_french", "QWERTZ (Swiss)"))),
        LanguageOption("es-ES", listOf(KeyboardLayoutOption("spanish", "QWERTY (Spanish)"))),
        LanguageOption("it-IT", listOf(qwerty)),
        LanguageOption("it-CH", listOf(KeyboardLayoutOption("swiss_italian", "QWERTZ (Swiss)"))),
        LanguageOption("pt-BR", listOf(qwerty)),
        LanguageOption("pt-PT", listOf(qwerty)),
        LanguageOption("nl-NL", listOf(qwerty)),
        LanguageOption("id", listOf(qwerty)),
        LanguageOption("pl", listOf(qwerty)),
        LanguageOption("ro", listOf(qwerty)),
        LanguageOption("cs", listOf(qwertz)),
        LanguageOption("sk", listOf(qwertz)),
        LanguageOption("hr", listOf(qwertz)),
        LanguageOption("sl-SI", listOf(KeyboardLayoutOption("slovenian", "QWERTZ (Slovenian)"))),
        LanguageOption("ca", listOf(KeyboardLayoutOption("catalan", "QWERTY (Catalan)"))),
        LanguageOption("nb-NO", listOf(KeyboardLayoutOption("norwegian", "QWERTY (Norwegian)"))),
        LanguageOption("sv-SE", listOf(KeyboardLayoutOption("swedish_finnish", "QWERTY (Swedish)"))),
        LanguageOption("fi-FI", listOf(KeyboardLayoutOption("swedish_finnish", "QWERTY (Finnish)"))),
        LanguageOption("da-DK", listOf(KeyboardLayoutOption("danish", "QWERTY (Danish)"))),
        LanguageOption("hu", listOf(KeyboardLayoutOption("hungarian", "QWERTZ (Hungarian)"))),
        LanguageOption("is-IS", listOf(KeyboardLayoutOption("icelandic", "QWERTY (Icelandic)"))),
        LanguageOption("fo", listOf(KeyboardLayoutOption("faroese", "QWERTY (Faroese)"))),
        LanguageOption("et", listOf(KeyboardLayoutOption("estonian", "QWERTY (Estonian)"))),
        LanguageOption("lv-LV", listOf(qwerty)),
        LanguageOption("lt-LT", listOf(qwerty)),
        LanguageOption(
            "tr",
            listOf(
                KeyboardLayoutOption("turkish_q", "Turkish Q"),
                KeyboardLayoutOption("turkish_f", "Turkish F"),
            ),
        ),
        LanguageOption("az", listOf(KeyboardLayoutOption("azerbaijani", "QWERTY (Azerbaijani)"))),
        LanguageOption("vi-VN", listOf(qwerty)),
        LanguageOption("eo", listOf(KeyboardLayoutOption("esperanto", "QWERTY (Esperanto)"))),
        LanguageOption("ig-NG", listOf(KeyboardLayoutOption("igbo", "QWERTY (Igbo)"))),
        LanguageOption("ku", listOf(KeyboardLayoutOption("kurdish_kurmanci", "QWERTY (Kurmanji)"))),
        LanguageOption("ar", listOf(KeyboardLayoutOption("arabic", "Arabic"))),
        LanguageOption("fa", listOf(KeyboardLayoutOption("persian", "Persian"))),
        LanguageOption("ur-PK", listOf(KeyboardLayoutOption("urdu_phonetic", "Phonetic"))),
        LanguageOption("he", listOf(KeyboardLayoutOption("hebrew", "Hebrew"))),
        LanguageOption("ru", listOf(KeyboardLayoutOption("jcuken_russian", "JCUKEN"))),
        LanguageOption("uk", listOf(KeyboardLayoutOption("jcuken_ukrainian", "JCUKEN (Ukrainian)"))),
        LanguageOption("bg", listOf(KeyboardLayoutOption("bulgarian_phonetic", "Phonetic"))),
        LanguageOption("sr-RS", listOf(KeyboardLayoutOption("serbian_cyrillic", "Cyrillic"))),
        LanguageOption("el", listOf(KeyboardLayoutOption("greek", "Greek"))),
        LanguageOption("ka-GE", listOf(KeyboardLayoutOption("georgian_standard", "Georgian"))),
        LanguageOption("hy", listOf(KeyboardLayoutOption("eastern_armenian", "Eastern Armenian"))),
        LanguageOption("ta", listOf(KeyboardLayoutOption("tamil", "Tamil"))),
    )

    /** The catalog language for an exact locale tag, or the first one sharing its language. */
    fun languageForLocale(locale: FlorisLocale): LanguageOption? {
        return languages.firstOrNull { it.localeTag.equals(locale.languageTag(), ignoreCase = true) }
            ?: languages.firstOrNull { it.locale.language == locale.language }
    }

    /**
     * The layout an added language actually types with: its stored layout if
     * known, else the catalog default for its locale, else QWERTY. Legacy
     * subtypes stored before layouts existed have a blank layout id and
     * resolve through their locale, so e.g. a stored German subtype keeps
     * QWERTZ and a stored English subtype gets QWERTY.
     */
    fun layoutFor(subtype: Subtype): KeyboardLayoutOption {
        if (subtype.layoutId.isNotBlank()) {
            languages.firstNotNullOfOrNull { language ->
                language.layouts.firstOrNull { it.layoutId == subtype.layoutId }
            }?.let { return it }
        }
        return languageForLocale(subtype.primaryLocale)?.defaultLayout ?: qwerty
    }

    fun keyboardFileFor(subtype: Subtype): String = layoutFor(subtype).keyboardFile
}

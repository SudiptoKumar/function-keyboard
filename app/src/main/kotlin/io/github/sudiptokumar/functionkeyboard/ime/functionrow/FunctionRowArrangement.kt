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

package io.github.sudiptokumar.functionkeyboard.ime.functionrow

import dev.patrickgold.jetpref.datastore.model.PreferenceSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The user-configured order and visibility of the function row keys.
 *
 * Keys are stored by their stable string id instead of the enum name, so
 * unknown ids from a newer version are dropped by [sanitized] instead of
 * failing deserialization, and keys added in a newer version are appended
 * in their default position relative to each other, visible unless they
 * are opt-in macro preset keys (see [FunctionKey.isVisibleByDefault]).
 */
@Serializable
data class FunctionRowArrangement(
    val entries: List<Entry>,
) {
    @Serializable
    data class Entry(
        val id: String,
        val visible: Boolean = true,
    ) {
        val key: FunctionKey?
            get() = FunctionKey.fromId(id)
    }

    /**
     * Returns an arrangement which contains every known [FunctionKey]
     * exactly once: unknown ids and duplicates are dropped, missing keys
     * are appended in default order with their default visibility.
     */
    fun sanitized(): FunctionRowArrangement {
        val seen = mutableSetOf<FunctionKey>()
        val sanitizedEntries = entries.mapNotNull { entry ->
            val key = entry.key ?: return@mapNotNull null
            if (!seen.add(key)) return@mapNotNull null
            entry
        } + FunctionKey.entries
            .filter { it !in seen }
            .map { Entry(id = it.id, visible = it.isVisibleByDefault) }
        return FunctionRowArrangement(sanitizedEntries)
    }

    /**
     * The keys to show in the function row, in configured order.
     */
    fun visibleKeys(): List<FunctionKey> {
        return sanitized().entries
            .filter { it.visible }
            .mapNotNull { it.key }
    }

    fun withVisibility(key: FunctionKey, visible: Boolean): FunctionRowArrangement {
        return FunctionRowArrangement(
            entries = sanitized().entries.map { entry ->
                if (entry.key == key) entry.copy(visible = visible) else entry
            },
        )
    }

    /**
     * Whether every key of [pack] is currently visible, i.e. the pack
     * has been added to the function row.
     */
    fun isPackVisible(pack: MacroPresetPack): Boolean {
        val entriesById = sanitized().entries.associateBy { it.id }
        return FunctionKey.keysOf(pack).all { entriesById[it.id]?.visible == true }
    }

    /**
     * Shows or hides every key of [pack] at once (one-tap pack add or
     * remove), keeping each key's configured position.
     */
    fun withPackVisibility(pack: MacroPresetPack, visible: Boolean): FunctionRowArrangement {
        return FunctionRowArrangement(
            entries = sanitized().entries.map { entry ->
                if (entry.key?.pack == pack) entry.copy(visible = visible) else entry
            },
        )
    }

    /**
     * Moves the entry at [index] by [delta] positions (negative is
     * towards the start of the row). Out-of-range moves are no-ops.
     */
    fun moved(index: Int, delta: Int): FunctionRowArrangement {
        val sanitizedEntries = sanitized().entries
        val targetIndex = index + delta
        if (index !in sanitizedEntries.indices || targetIndex !in sanitizedEntries.indices) {
            return FunctionRowArrangement(sanitizedEntries)
        }
        return FunctionRowArrangement(
            entries = buildList {
                addAll(sanitizedEntries)
                val entry = removeAt(index)
                add(targetIndex, entry)
            },
        )
    }

    companion object {
        val Default = FunctionRowArrangement(
            entries = FunctionKey.entries.map {
                Entry(id = it.id, visible = it.isVisibleByDefault)
            },
        )
    }

    object Serializer : PreferenceSerializer<FunctionRowArrangement> {
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        override fun serialize(value: FunctionRowArrangement): String {
            return json.encodeToString(value)
        }

        override fun deserialize(value: String): FunctionRowArrangement {
            return json.decodeFromString<FunctionRowArrangement>(value).sanitized()
        }
    }
}

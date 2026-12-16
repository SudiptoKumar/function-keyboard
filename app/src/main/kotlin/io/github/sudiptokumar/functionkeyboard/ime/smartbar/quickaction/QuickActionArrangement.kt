/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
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

package io.github.sudiptokumar.functionkeyboard.ime.smartbar.quickaction

import io.github.sudiptokumar.functionkeyboard.ime.keyboard.KeyData
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeActions
import io.github.sudiptokumar.functionkeyboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.jetpref.datastore.model.PreferenceSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.plus
import kotlinx.serialization.modules.polymorphic
import kotlin.contracts.contract

val QuickActionJsonConfig = Json {
    classDiscriminator = "$"
    encodeDefaults = false
    ignoreUnknownKeys = true
    isLenient = false

    serializersModule += SerializersModule {
        polymorphic(QuickAction::class) {
            subclass(QuickAction.InsertKey::class, QuickAction.InsertKey.serializer())
            subclass(QuickAction.InsertText::class, QuickAction.InsertText.serializer())
            subclass(QuickAction.InsertK3Descriptor::class, QuickAction.InsertK3Descriptor.serializer())
            defaultDeserializer { QuickAction.InsertKey.serializer() }
        }
        polymorphic(KeyData::class) {
            subclass(TextKeyData::class, TextKeyData.serializer())
        }
    }
}

@Serializable
data class QuickActionArrangement(
    val stickyAction: QuickAction?,
    val dynamicActions: List<QuickAction>,
    val hiddenActions: List<QuickAction>,
) {
    operator fun contains(action: QuickAction): Boolean {
        return stickyAction == action || dynamicActions.contains(action) || hiddenActions.contains(action)
    }

    inline fun forEach(block: (QuickAction) -> Unit) {
        contract {
            callsInPlace(block)
        }
        stickyAction?.let { block(it) }
        dynamicActions.forEach { block(it) }
        hiddenActions.forEach { block(it) }
    }

    fun distinct(): QuickActionArrangement {
        val distinctSet = mutableSetOf<QuickAction>()
        if (stickyAction != null) {
            distinctSet.add(stickyAction)
        }
        val distinctDynamicActions = dynamicActions.filter { distinctSet.add(it) }
        val distinctHiddenActions = hiddenActions.filter { distinctSet.add(it) }
        return QuickActionArrangement(
            stickyAction = stickyAction,
            dynamicActions = distinctDynamicActions,
            hiddenActions = distinctHiddenActions,
        )
    }

    fun migrateToK3Descriptors(): QuickActionArrangement {
        return QuickActionArrangement(
            stickyAction = stickyAction?.migrateToK3DescriptorOrNull(),
            dynamicActions = dynamicActions.mapNotNull { it.migrateToK3DescriptorOrNull() },
            hiddenActions = hiddenActions.mapNotNull { it.migrateToK3DescriptorOrNull() },
        )
    }

    companion object {
        private fun action(descriptor: org.k3lp.lib.text.K3Descriptor) =
            QuickAction.InsertK3Descriptor(descriptor)

        /**
         * Karn v1.2.3 (2026-12-16): "By default this design set."
         * Sticky: Voice input. Dynamic (23): Clipboard, Emoji,
         * Select all, Copy, Paste, Cut, Settings, Switch language,
         * One-handed, Floating, Clear primary clipboard, Resize, Undo,
         * Redo, Autocorrect, Incognito, Arrow up/down/left/right, Share,
         * Forward delete, Hide keyboard. Hidden: none.
         */
        val Default = QuickActionArrangement(
            stickyAction = action(ImeActions.ExternalVoiceInput),
            dynamicActions = listOf(
                action(ImeActions.ShowClipboardPanel),
                action(ImeActions.ShowMediaPanel),
                action(ImeActions.SelectAll),
                action(ImeActions.ClipboardCopy),
                action(ImeActions.ClipboardPaste),
                action(ImeActions.ClipboardCut),
                action(ImeActions.Settings),
                action(ImeActions.SwitchToNextSubtype),
                action(ImeActions.ToggleCompactLayout),
                action(ImeActions.ToggleFloatingWindow),
                action(ImeActions.ClipboardClearPrimaryClip),
                action(ImeActions.ToggleResizeMode),
                action(ImeActions.Undo),
                action(ImeActions.Redo),
                action(ImeActions.ToggleAutocorrect),
                action(ImeActions.TogglePersonalizedLearning),
                action(ImeActions.ArrowUp),
                action(ImeActions.ArrowDown),
                action(ImeActions.ArrowLeft),
                action(ImeActions.ArrowRight),
                action(ImeActions.Share),
                action(ImeActions.Delete),
                action(ImeActions.HideImeWindow),
            ),
            hiddenActions = emptyList(),
        )

        /** Pre-v1.2.3 untouched default, for upgrade migration only. */
        val OldDefault = QuickActionArrangement(
            stickyAction = action(ImeActions.ExternalVoiceInput),
            dynamicActions = listOf(
                action(ImeActions.ToggleFloatingWindow),
                action(ImeActions.ToggleResizeMode),
                action(ImeActions.Undo),
                action(ImeActions.Redo),
                action(ImeActions.ShowClipboardPanel),
                action(ImeActions.Settings),
                action(ImeActions.ShowMediaPanel),
                action(ImeActions.ToggleCompactLayout),
                action(ImeActions.ToggleAutocorrect),
                action(ImeActions.TogglePersonalizedLearning),
                action(ImeActions.ArrowUp),
                action(ImeActions.ArrowDown),
                action(ImeActions.ArrowLeft),
                action(ImeActions.ArrowRight),
                action(ImeActions.ClipboardClearPrimaryClip),
                action(ImeActions.ClipboardCopy),
                action(ImeActions.ClipboardCut),
                action(ImeActions.ClipboardPaste),
                action(ImeActions.SelectAll),
                action(ImeActions.Share),
                action(ImeActions.SwitchToNextSubtype),
                action(ImeActions.Delete),
                action(ImeActions.HideImeWindow),
            ),
            hiddenActions = emptyList(),
        )
    }

    object Serializer : PreferenceSerializer<QuickActionArrangement> {
        override fun serialize(value: QuickActionArrangement): String {
            return QuickActionJsonConfig.encodeToString(value)
        }

        override fun deserialize(value: String): QuickActionArrangement {
            return QuickActionJsonConfig.decodeFromString(value)
        }
    }
}

/*
 * Copyright (C) 2021-2026 The FlorisBoard Contributors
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

package io.github.sudiptokumar.functionkeyboard

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Handler
import android.util.Log
import androidx.core.os.UserManagerCompat
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceModel
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.app.NoBackupPreferenceModel
import io.github.sudiptokumar.functionkeyboard.app.NoBackupPreferenceStore
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.ClipboardManager
import io.github.sudiptokumar.functionkeyboard.ime.core.SubtypeManager
import io.github.sudiptokumar.functionkeyboard.ime.dictionary.DictionaryManager
import io.github.sudiptokumar.functionkeyboard.ime.extension.ExtensionController
import io.github.sudiptokumar.functionkeyboard.ime.io.AndroidStorageController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeController
import io.github.sudiptokumar.functionkeyboard.ime.media.emoji.FlorisEmojiCompat
import io.github.sudiptokumar.functionkeyboard.ime.nlp.NlpManager
import io.github.sudiptokumar.functionkeyboard.ime.text.gestures.GlideTypingManager
import io.github.sudiptokumar.functionkeyboard.ime.theme.SystemThemeMode
import io.github.sudiptokumar.functionkeyboard.ime.theme.ThemeController
import io.github.sudiptokumar.functionkeyboard.app.settings.advanced.ShareWorkspaceSweeper
import io.github.sudiptokumar.functionkeyboard.ime.voice.VoiceModelStore
import java.io.File
import io.github.sudiptokumar.functionkeyboard.lib.crashutility.CrashUtility
import io.github.sudiptokumar.functionkeyboard.lib.devtools.Flog
import io.github.sudiptokumar.functionkeyboard.lib.devtools.LogTopic
import io.github.sudiptokumar.functionkeyboard.lib.devtools.flogError
import dev.patrickgold.jetpref.datastore.runtime.initAndroid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import io.github.sudiptokumar.functionkeyboard.lib.kotlin.io.deleteContentsRecursively
import io.github.sudiptokumar.functionkeyboard.lib.kotlin.tryOrNull
import io.github.sudiptokumar.functionkeyboard.libnative.dummyAdd
import java.lang.ref.WeakReference

/**
 * Global weak reference for the [FlorisApplication] class. This is needed as in certain scenarios an application
 * reference is needed, but the Android framework hasn't finished setting up
 */
private var FlorisApplicationReference = WeakReference<FlorisApplication?>(null)

// TODO this class is a mess
@Suppress("unused")
class FlorisApplication : Application() {
    companion object {
        /** False when the native library cannot load (wrong ABI etc.):
         *  the keyboard still runs; only offline voice is unavailable. */
        @Volatile var nativeLibraryLoaded: Boolean = false
            private set

        init {
            try {
                System.loadLibrary("fl_native")
                nativeLibraryLoaded = true
            } catch (_: Throwable) {
                // UnsatisfiedLinkError is an Error, not an Exception.
                nativeLibraryLoaded = false
            }
        }

        fun getHack(): FlorisApplication = FlorisApplicationReference.get()!!
    }

    private val mainHandler by lazy { Handler(mainLooper) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val preferenceStoreLoaded = MutableStateFlow(false)

    lateinit var storageController: AndroidStorageController
    lateinit var extensionController: ExtensionController
    lateinit var imeController: ImeController
    lateinit var themeController: ThemeController

    val clipboardManager = lazy { ClipboardManager(this) }
    val glideTypingManager = lazy { GlideTypingManager(this) }
    val nlpManager = lazy { NlpManager(this) }
    val subtypeManager = lazy { SubtypeManager(this) }

    override fun onCreate() {
        super.onCreate()
        FlorisApplicationReference = WeakReference(this)

        // v1.5.0 migration: delete pre-TinyASR voice model files.
        // Settings and clipboard are untouched.
        scope.launch {
            runCatching { VoiceModelStore.cleanupLegacyModels(this@FlorisApplication) }
        }

        try {
            Flog.install(
                context = this,
                isFloggingEnabled = BuildConfig.DEBUG,
                flogTopics = LogTopic.ALL,
                flogLevels = Flog.LEVEL_ALL,
                flogOutputs = Flog.OUTPUT_CONSOLE,
            )
            CrashUtility.install(this)

            storageController = AndroidStorageController(this)
            extensionController = ExtensionController(storageController)
            imeController = ImeController(storageController, clipboardManager.value, subtypeManager = subtypeManager.value)
            themeController = ThemeController(
                storageController,
                extensionController,
                initialSystemThemeMode = resources.configuration.determineSystemThemeMode(),
            )

            FlorisEmojiCompat.init(this)
            if (nativeLibraryLoaded) {
                flogError { "dummy result: ${dummyAdd(3,4)}" }
            }

            if (!UserManagerCompat.isUserUnlocked(this)) {
                cacheDir?.deleteContentsRecursively()
                registerReceiver(BootComplete(), IntentFilter(Intent.ACTION_USER_UNLOCKED))
                return
            }

            init()
        } catch (e: Throwable) {
            CrashUtility.stageException(e)
            return
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        themeController.activeSystemThemeMode.value = newConfig.determineSystemThemeMode()
    }

    fun init() {
        // App-start sweep of stale share workspaces (gate fix),
        // before the general cache clear below.
        cacheDir?.let {
            ShareWorkspaceSweeper.sweep(File(it, "workspaces"))
        }
        cacheDir?.deleteContentsRecursively()
        scope.launch {
            val resultAppPrefs = FlorisPreferenceStore.initAndroid(
                context = this@FlorisApplication,
                datastoreName = FlorisPreferenceModel.NAME,
            )
            // No prefs dump in logcat: macros/personal values stay private.
            val resultNoBackupPrefs = NoBackupPreferenceStore.initAndroid(
                context = this@FlorisApplication,
                datastoreName = NoBackupPreferenceModel.NAME,
            )
            @Suppress("UNUSED_EXPRESSION") resultNoBackupPrefs
            preferenceStoreLoaded.value = true
        }
        clipboardManager.value.initializeForContext(this)
        DictionaryManager.init(this)
    }

    private fun Configuration.determineSystemThemeMode(): SystemThemeMode {
        return when (uiMode and Configuration.UI_MODE_NIGHT_MASK) {
            Configuration.UI_MODE_NIGHT_YES -> SystemThemeMode.NIGHT
            Configuration.UI_MODE_NIGHT_NO -> SystemThemeMode.DAY
            else -> SystemThemeMode.UNKNOWN
        }
    }

    private inner class BootComplete : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            if (intent.action == Intent.ACTION_USER_UNLOCKED) {
                try {
                    unregisterReceiver(this)
                } catch (e: Exception) {
                    flogError { e.toString() }
                }
                storageController.notifyUserUnlocked()
                mainHandler.post {
                    init()
                }
            }
        }
    }
}

tailrec fun Context.inferFlorisApplication(): FlorisApplication {
    return when (this) {
        is FlorisApplication -> this
        is ContextWrapper -> when {
            this.baseContext != null -> this.baseContext.inferFlorisApplication()
            else -> FlorisApplicationReference.get()!!
        }
        else -> tryOrNull { this.applicationContext as FlorisApplication } ?: FlorisApplicationReference.get()!!
    }
}

fun Context.appContext() = lazyOf(this.inferFlorisApplication())

fun Context.clipboardManager() = this.inferFlorisApplication().clipboardManager

fun Context.glideTypingManager() = this.inferFlorisApplication().glideTypingManager

fun Context.nlpManager() = this.inferFlorisApplication().nlpManager

fun Context.subtypeManager() = this.inferFlorisApplication().subtypeManager

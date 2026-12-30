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

package io.github.sudiptokumar.functionkeyboard.app

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import io.github.sudiptokumar.functionkeyboard.R
import io.github.sudiptokumar.functionkeyboard.app.apptheme.FlorisAppTheme
import io.github.sudiptokumar.functionkeyboard.app.ext.ExtensionImportScreenType
import io.github.sudiptokumar.functionkeyboard.ime.extension.LocalExtensionController
import io.github.sudiptokumar.functionkeyboard.ime.io.LocalStorageController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.LocalImeController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction.LocalInteractionController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction.rememberAndroidInteractionController
import io.github.sudiptokumar.functionkeyboard.ime.theme.LocalThemeController
import io.github.sudiptokumar.functionkeyboard.inferFlorisApplication
import io.github.sudiptokumar.functionkeyboard.lib.FlorisLocale
import io.github.sudiptokumar.functionkeyboard.app.components.LocalPreviewFieldController
import io.github.sudiptokumar.functionkeyboard.app.components.PreviewKeyboardField
import io.github.sudiptokumar.functionkeyboard.app.components.rememberPreviewFieldController
import io.github.sudiptokumar.functionkeyboard.lib.util.AppVersionUtils
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.ProvideDefaultDialogPrefStrings
import io.github.sudiptokumar.functionkeyboard.lib.android.AndroidVersion
import io.github.sudiptokumar.functionkeyboard.lib.android.hideAppIcon
import io.github.sudiptokumar.functionkeyboard.lib.android.showAppIcon
import io.github.sudiptokumar.functionkeyboard.lib.compose.ProvideLocalizedResources
import io.github.sudiptokumar.functionkeyboard.lib.compose.conditional
import io.github.sudiptokumar.functionkeyboard.lib.compose.stringRes
import io.github.sudiptokumar.functionkeyboard.lib.kotlin.collectIn
import java.util.concurrent.atomic.AtomicBoolean

enum class AppTheme(
    val id: String,
    val isAuto: Boolean = false,
    val isLight: Boolean = false,
    val isDark: Boolean = false,
    val isAmoled: Boolean = false,
) {
    AUTO("auto", isAuto = true),
    AUTO_AMOLED("auto_amoled", isAuto = true, isAmoled = true),
    LIGHT("light", isLight = true),
    DARK("dark", isDark = true),
    AMOLED_DARK("amoled_dark", isDark = true, isAmoled = true);
}

val LocalNavController = staticCompositionLocalOf<NavController> {
    error("LocalNavController not initialized")
}

class FlorisAppActivity : ComponentActivity() {
    private val prefs by FlorisPreferenceStore
    private val noBackupPrefs by NoBackupPreferenceStore
    private val appContext = inferFlorisApplication()
    private var appTheme by mutableStateOf(AppTheme.AUTO)
    private var showAppIcon = true
    private var resourcesContext by mutableStateOf(this as Context)
    private var intentToBeHandled by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Splash screen should be installed before calling super.onCreate()
        installSplashScreen().apply {
            setKeepOnScreenCondition { !appContext.preferenceStoreLoaded.value }
        }
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        prefs.other.settingsTheme.asFlow().collectIn(lifecycleScope) {
            appTheme = it
        }
        prefs.other.settingsLanguage.asFlow().collectIn(lifecycleScope) {
            val config = Configuration(resources.configuration)
            val locale = if (it == "auto") FlorisLocale.default() else FlorisLocale.fromTag(it)
            config.setLocale(locale.base)
            resourcesContext = createConfigurationContext(config)
        }
        if (AndroidVersion.ATMOST_API28_P) {
            prefs.other.showAppIcon.asFlow().collectIn(lifecycleScope) {
                showAppIcon = it
            }
        }

        // We defer the setContent call until the datastore model is loaded, until then the splash screen stays drawn
        val isModelLoaded = AtomicBoolean(false)
        appContext.preferenceStoreLoaded.collectIn(lifecycleScope) { loaded ->
            if (!loaded || isModelLoaded.getAndSet(true)) return@collectIn
            // Check if android 13+ is running and the NotificationPermission is not set
            if (AndroidVersion.ATLEAST_API33_T && !noBackupPrefs.notificationPermissionScreenSeen.get()) {
                // update pref value to show the setup screen again
                noBackupPrefs.isImeSetUp.set(false)
            }
            AppVersionUtils.updateVersionOnInstallAndLastUse(this, noBackupPrefs)
            setContent {
                ProvideLocalizedResources(
                    resourcesContext,
                    appName = R.string.app_name,
                ) {
                    FlorisAppTheme(theme = appTheme) {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                            AppContent()
                        }
                    }
                }
            }
            onNewIntent(intent)
        }
    }

    override fun onPause() {
        super.onPause()

        // App icon visibility control was restricted in Android 10.
        // See https://developer.android.com/reference/android/content/pm/LauncherApps#getActivityList(java.lang.String,%20android.os.UserHandle)
        if (AndroidVersion.ATMOST_API28_P) {
            if (showAppIcon) {
                this.showAppIcon()
            } else {
                this.hideAppIcon()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        if (intent.action == Intent.ACTION_VIEW && intent.categories?.contains(Intent.CATEGORY_BROWSABLE) == true) {
            intentToBeHandled = intent
            return
        }
        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            intentToBeHandled = intent
            return
        }
        if (intent.action == Intent.ACTION_SEND && intent.clipData != null) {
            intentToBeHandled = intent
            return
        }
        intentToBeHandled = null
    }

    @Composable
    private fun AppContent() {
        val interactionController = rememberAndroidInteractionController(prefs)
        val navController = rememberNavController()
        val previewFieldController = rememberPreviewFieldController()

        val isImeSetUp by noBackupPrefs.isImeSetUp.collectAsState()

        CompositionLocalProvider(
            LocalExtensionController provides appContext.extensionController,
            LocalImeController provides appContext.imeController,
            LocalInteractionController provides interactionController,
            LocalNavController provides navController,
            LocalPreviewFieldController provides previewFieldController,
            LocalStorageController provides appContext.storageController,
            LocalThemeController provides appContext.themeController,
        ) {
            ProvideDefaultDialogPrefStrings(
                confirmLabel = stringRes(R.string.action__ok),
                dismissLabel = stringRes(R.string.action__cancel),
                neutralLabel = stringRes(R.string.action__default),
            ) {
                // v1.5.5 settings-test hang: preview field is an
                // overlay, not a Column sibling under imePadding.
                // Before, every IME inset frame (keyboard show,
                // popup growth) relaid out NavHost + Scaffold +
                // the whole non-lazy settings list on the same
                // main thread as the IME, starving popup dismiss.
                // Now inset frames move only the 56dp field; the
                // settings tree behind it never resizes while
                // typing. Static bottom padding reserves its space.
                Box(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .conditional(LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                            displayCutoutPadding()
                        },
                ) {
                    Routes.AppNavHost(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                bottom = if (previewFieldController.isVisible) {
                                    56.dp
                                } else {
                                    0.dp
                                },
                            ),
                        navController = navController,
                        startDestination = if (isImeSetUp) Routes.Settings.Home::class else Routes.Setup.Screen::class,
                    )
                    PreviewKeyboardField(
                        previewFieldController,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .imePadding(),
                    )
                }
            }
        }

        LaunchedEffect(intentToBeHandled) {
            val intent = intentToBeHandled
            if (intent != null) {
                if (intent.action == Intent.ACTION_VIEW && intent.categories?.contains(Intent.CATEGORY_BROWSABLE) == true) {
                    navController.handleDeepLink(intent)
                } else {
                    val uri = if (intent.action == Intent.ACTION_VIEW) {
                        intent.data!!
                    } else {
                        intent.clipData!!.getItemAt(0).uri
                    }
                    navController.navigate(Routes.Ext.Import(ExtensionImportScreenType.EXT_ANY, givenUriStr = uri.toString()))
                }
            }
            intentToBeHandled = null
        }
    }
}

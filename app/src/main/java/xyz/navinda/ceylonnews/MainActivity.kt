package xyz.navinda.ceylonnews

import android.app.UiModeManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdateTrigger
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdater
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.settings.ThemeLaunchStore
import xyz.navinda.ceylonnews.nav.DeepLink
import xyz.navinda.ceylonnews.nav.parseDeepLink
import xyz.navinda.ceylonnews.nav.pendingDeepLinkOnCreate
import xyz.navinda.ceylonnews.nav.tabForShortcut
import xyz.navinda.ceylonnews.platform.browser.BrowserCutover
import xyz.navinda.ceylonnews.platform.browser.BrowserRenderSession
import xyz.navinda.ceylonnews.platform.browser.BrowserRendererHost
import xyz.navinda.ceylonnews.platform.browser.WebViewPageRenderer
import xyz.navinda.ceylonnews.platform.browser.WebViewRendererHost
import xyz.navinda.ceylonnews.platform.work.CatalogUpdateCutover
import xyz.navinda.ceylonnews.platform.work.CatalogUpdateScheduler
import xyz.navinda.ceylonnews.ui.AppViewModel
import xyz.navinda.ceylonnews.ui.CeylonNewsRoot

/**
 * The single activity. It draws edge to edge, keeps the splash up until the
 * stored theme is known (so launch never flashes the wrong colours), and hands
 * the content to Compose. It is single-task so a link opened while the app
 * runs routes into the live tree instead of stacking a second app.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val ready = MutableStateFlow(false)
    private var pendingLink: DeepLink? by mutableStateOf(null)
    private val themeLaunchStore: ThemeLaunchStore by lazy {
        EntryPointAccessors.fromApplication(
            applicationContext,
            SplashSettingsEntryPoint::class.java
        ).themeLaunchStore()
    }
    private val browserRenderSession: BrowserRenderSession by lazy {
        EntryPointAccessors.fromApplication(
            applicationContext,
            SplashSettingsEntryPoint::class.java
        ).browserRenderSession()
    }
    private val webViewPageRenderer: WebViewPageRenderer by lazy {
        EntryPointAccessors.fromApplication(
            applicationContext,
            SplashSettingsEntryPoint::class.java
        ).webViewPageRenderer()
    }
    private val catalogUpdater: CatalogUpdater by lazy {
        EntryPointAccessors.fromApplication(
            applicationContext,
            SplashSettingsEntryPoint::class.java
        ).catalogUpdater()
    }
    private val catalogUpdateScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(launchTheme())
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition { !ready.value }
        super.onCreate(savedInstanceState)
        pendingLink = pendingDeepLinkOnCreate(
            savedPending = savedInstanceState?.getBoolean(STATE_PENDING_DEEP_LINK, true),
            launchData = intent.data
        )
        // Draws edge to edge without the deprecated window-bar APIs that
        // enableEdgeToEdge still calls on older platforms. Transparent bar
        // colours and the cutout mode come from the theme instead.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            val viewModel: AppViewModel = hiltViewModel()
            val state by viewModel.state.collectAsStateWithLifecycle()
            // System is resolved here (not stored) so an OS change recomposes
            // live; the manifest keeps uiMode so the activity never restarts.
            val resolved = state.theme.resolve(systemDark = isSystemInDarkTheme())
            val dark = resolved == ThemeChoice.Dark || resolved == ThemeChoice.Black
            LaunchedEffect(state.loaded, state.theme, dark) {
                if (state.loaded) {
                    themeLaunchStore.write(state.theme)
                    applyApplicationNightMode(state.theme)
                    ready.value = true
                }
                applyBarIconStyle(dark)
            }
            Box(Modifier.fillMaxSize()) {
                if (BrowserCutover.ENABLED) {
                    WebViewRendererHost(webViewPageRenderer)
                } else {
                    BrowserRendererHost(browserRenderSession)
                }
                CeylonNewsRoot(
                    state = state,
                    darkTheme = dark,
                    startTab = tabForShortcut(intent.data),
                    deepLink = pendingLink.takeIf { state.loaded && !state.showLanguage },
                    onConsumeDeepLink = {
                        pendingLink = null
                        intent.data = null
                    }
                )
            }
        }
    }

    private companion object {
        const val STATE_PENDING_DEEP_LINK = "pending_deep_link"
    }

    private fun launchTheme(): Int {
        val systemDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        val storedTheme = runCatching { themeLaunchStore.read() }.getOrNull()
            ?: ThemeChoice.System
        return when (storedTheme.resolve(systemDark)) {
            ThemeChoice.Light -> R.style.Theme_CeylonNews_Splash_Light
            ThemeChoice.Dark -> R.style.Theme_CeylonNews_Splash_Dark
            ThemeChoice.Black -> R.style.Theme_CeylonNews_Splash_Black
            ThemeChoice.System -> R.style.Theme_CeylonNews_Splash_Light
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseDeepLink(intent.data)?.let { pendingLink = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PENDING_DEEP_LINK, pendingLink != null)
    }

    override fun onStart() {
        super.onStart()
        if (CatalogUpdateCutover.ENABLED) {
            catalogUpdateScope.launch {
                val due = withContext(Dispatchers.IO) {
                    catalogUpdater.isDue(CatalogUpdateTrigger.APP_OPEN)
                }
                if (due) {
                    CatalogUpdateScheduler.checkOnAppOpen(applicationContext, due = true)
                }
            }
        }
    }

    override fun onDestroy() {
        catalogUpdateScope.cancel()
        super.onDestroy()
    }

    override fun onStop() {
        if (!BrowserCutover.ENABLED) browserRenderSession.cancelForBackground()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (!BrowserCutover.ENABLED) browserRenderSession.resumeForForeground()
    }

    private fun applyBarIconStyle(dark: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val lightIcons = !dark
        controller.isAppearanceLightStatusBars = lightIcons
        controller.isAppearanceLightNavigationBars = lightIcons
    }

    private fun applyApplicationNightMode(theme: ThemeChoice) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val mode = when (theme) {
            ThemeChoice.System -> UiModeManager.MODE_NIGHT_AUTO
            ThemeChoice.Light -> UiModeManager.MODE_NIGHT_NO
            ThemeChoice.Dark, ThemeChoice.Black -> UiModeManager.MODE_NIGHT_YES
        }
        getSystemService(UiModeManager::class.java)?.setApplicationNightMode(mode)
    }
}

/** Provides the stored theme before the activity's first Compose frame exists. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SplashSettingsEntryPoint {
    fun themeLaunchStore(): ThemeLaunchStore
    fun browserRenderSession(): BrowserRenderSession
    fun webViewPageRenderer(): WebViewPageRenderer
    fun catalogUpdater(): CatalogUpdater
}

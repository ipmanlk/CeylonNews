package xyz.navinda.ceylonnews.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.model.VideoLoading
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.ui.common.LocalFeedback

/** Everything the settings screen can ask the app to do. */
data class SettingsActions(
    val onThemeChange: (ThemeChoice) -> Unit,
    val onLanguageChange: (String) -> Unit,
    val onCustomFontChange: (Boolean) -> Unit,
    val onFontSizeChange: (ArticleFontSize) -> Unit,
    val onDensityChange: (FeedDensity) -> Unit,
    val onHideReadChange: (Boolean) -> Unit,
    val onClearCache: (onResult: (Boolean) -> Unit) -> Unit,
    val onRefreshIntervalChange: (Int) -> Unit = {},
    val onMobileDataChange: (Boolean) -> Unit = {},
    val onImageLoadingChange: (ImageLoading) -> Unit = {},
    val onVideoLoadingChange: (VideoLoading) -> Unit = {},
    val onPreloadArticlesChange: (Boolean) -> Unit = {},
    val onNewStoryAlertsChange: (Boolean) -> Unit = {},
    val onAlertIntervalChange: (Int) -> Unit = {},
    val onReset: () -> Unit,
    val onOpenSaved: () -> Unit,
    val onOpenHistory: () -> Unit,
    val onOpenLicenses: () -> Unit,
    val onOpenTroubleshooting: () -> Unit = {},
    val onSourceChoiceChange: (SourceChoice) -> Unit = {}
)

@Composable
fun SettingsRoute(
    onOpenSaved: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenLicenses: () -> Unit,
    onOpenTroubleshooting: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val feedback = LocalFeedback.current
    val context = LocalContext.current
    val permissionDenied = stringResource(R.string.notifications_permission_denied)
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.enableNewStoryAlerts()
        } else {
            feedback.showToast(permissionDenied)
        }
    }
    val cacheCleared = stringResource(R.string.toast_cache_cleared)
    val cacheFailed = stringResource(R.string.toast_cache_failed)
    SettingsScreen(
        state = state,
        actions = SettingsActions(
            onThemeChange = viewModel::setTheme,
            onLanguageChange = viewModel::setLanguage,
            onCustomFontChange = viewModel::setCustomFont,
            onFontSizeChange = viewModel::setArticleFontSize,
            onDensityChange = viewModel::setFeedDensity,
            onHideReadChange = viewModel::setHideRead,
            onClearCache = { onResult ->
                viewModel.clearCache { cleared ->
                    feedback.showToast(if (cleared) cacheCleared else cacheFailed)
                    onResult(cleared)
                }
            },
            onRefreshIntervalChange = viewModel::setRefreshInterval,
            onMobileDataChange = viewModel::setAllowMobileData,
            onImageLoadingChange = viewModel::setImageLoading,
            onVideoLoadingChange = viewModel::setVideoLoading,
            onPreloadArticlesChange = viewModel::setPreloadArticles,
            onNewStoryAlertsChange = { enabled ->
                if (!enabled) {
                    viewModel.disableNewStoryAlerts()
                } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    viewModel.enableNewStoryAlerts()
                } else {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onAlertIntervalChange = viewModel::setAlertInterval,
            onReset = viewModel::reset,
            onOpenSaved = onOpenSaved,
            onOpenHistory = onOpenHistory,
            onOpenLicenses = onOpenLicenses,
            onOpenTroubleshooting = onOpenTroubleshooting,
            onSourceChoiceChange = viewModel::setSourceChoice
        )
    )
}

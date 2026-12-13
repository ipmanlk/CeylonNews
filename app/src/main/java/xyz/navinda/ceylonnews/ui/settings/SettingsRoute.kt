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
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions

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
    val onSourcesChange: (Set<String>?) -> Unit = {},
    val onCheckSourceUpdates: (onResult: (Boolean, Boolean) -> Unit) -> Unit = {},
    val onResetSourceList: (onResult: (Boolean) -> Unit) -> Unit = {},
    val onShareDiagnostics: () -> Unit = {},
    val onReset: () -> Unit,
    val onOpenSaved: () -> Unit,
    val onOpenHistory: () -> Unit,
    val onOpenLicenses: () -> Unit
)

@Composable
fun SettingsRoute(
    onOpenSaved: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenLicenses: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val feedback = LocalFeedback.current
    val platform = LocalPlatformActions.current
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
    val sourceUpdateComplete = stringResource(R.string.settings_source_update_complete)
    val sourceUpdateFailed = stringResource(R.string.settings_source_update_failed)
    val sourceResetComplete = stringResource(R.string.settings_source_reset_complete)
    val sourceResetFailed = stringResource(R.string.settings_source_reset_failed)
    val diagnosticsTitle = stringResource(R.string.settings_share_diagnostics_title)
    val diagnosticsFailed = stringResource(R.string.settings_share_diagnostics_failed)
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
            onSourcesChange = viewModel::setSourceSelection,
            onCheckSourceUpdates = { onResult ->
                viewModel.checkSourceUpdates { success, _ ->
                    feedback.showToast(if (success) sourceUpdateComplete else sourceUpdateFailed)
                    onResult(success, false)
                }
            },
            onResetSourceList = { onResult ->
                viewModel.resetSourceList { success ->
                    feedback.showToast(if (success) sourceResetComplete else sourceResetFailed)
                    onResult(success)
                }
            },
            onShareDiagnostics = {
                viewModel.shareDiagnostics { report ->
                    if (report == null || !platform.share.shareText(diagnosticsTitle, report)) {
                        feedback.showToast(diagnosticsFailed)
                    }
                }
            },
            onReset = viewModel::reset,
            onOpenSaved = onOpenSaved,
            onOpenHistory = onOpenHistory,
            onOpenLicenses = onOpenLicenses
        )
    )
}

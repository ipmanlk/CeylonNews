package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.components.CnConfirmDialog
import xyz.navinda.ceylonnews.ui.common.ThemeDialog

/** Routes the settings dialog state to its concrete sheet. */
@Composable
internal fun SettingsDialogHost(
    dialog: SettingsDialog?,
    state: SettingsUiState,
    actions: SettingsActions,
    onDismiss: () -> Unit
) {
    when (dialog) {
        SettingsDialog.Theme -> ThemeDialog(
            current = state.theme,
            onSelect = {
                actions.onThemeChange(it)
                onDismiss()
            },
            onDismiss = onDismiss
        )

        SettingsDialog.Language -> LanguageDialog(
            current = state.language,
            onSelect = {
                actions.onLanguageChange(it)
                onDismiss()
            },
            onDismiss = onDismiss
        )

        SettingsDialog.FontSize -> FontSizeDialog(
            current = state.fontSize,
            onSelect = {
                actions.onFontSizeChange(it)
                onDismiss()
            },
            onDismiss = onDismiss
        )

        SettingsDialog.Density -> DensityDialog(
            current = state.density,
            onSelect = {
                actions.onDensityChange(it)
                onDismiss()
            },
            onDismiss = onDismiss
        )

        SettingsDialog.RefreshInterval -> RefreshIntervalDialog(
            current = state.refreshIntervalMinutes,
            onSelect = {
                actions.onRefreshIntervalChange(it)
                onDismiss()
            },
            onDismiss = onDismiss
        )

        SettingsDialog.ImageLoading -> ImageLoadingDialog(
            current = state.imageLoading,
            onSelect = {
                actions.onImageLoadingChange(it)
                onDismiss()
            },
            onDismiss = onDismiss
        )

        SettingsDialog.VideoLoading -> VideoLoadingDialog(
            current = state.videoLoading,
            onSelect = {
                actions.onVideoLoadingChange(it)
                onDismiss()
            },
            onDismiss = onDismiss
        )

        SettingsDialog.AlertInterval -> AlertIntervalDialog(
            current = state.alertIntervalMinutes,
            onSelect = {
                actions.onAlertIntervalChange(it)
                onDismiss()
            },
            onDismiss = onDismiss
        )

        SettingsDialog.ChooseSources -> SourceSelectionDialog(
            sources = state.availableSources,
            selected = state.selectedSourceIds,
            onSave = actions.onSourcesChange,
            onDismiss = onDismiss
        )

        SettingsDialog.CacheDetails -> CacheDetailsDialog(
            cache = state.cache,
            onDismiss = onDismiss
        )

        SettingsDialog.ClearCache -> CnConfirmDialog(
            title = stringResource(R.string.settings_clear_cache),
            message = stringResource(R.string.settings_clear_cache_message),
            confirmLabel = stringResource(R.string.settings_clear),
            onConfirm = {
                onDismiss()
                actions.onClearCache { }
            },
            onDismiss = onDismiss
        )

        SettingsDialog.Reset -> CnConfirmDialog(
            title = stringResource(R.string.settings_reset_title),
            message = stringResource(R.string.settings_reset_message),
            confirmLabel = stringResource(R.string.settings_reset_confirm),
            onConfirm = {
                onDismiss()
                actions.onReset()
            },
            onDismiss = onDismiss
        )

        null -> Unit
    }
}

package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.navinda.ceylonnews.BuildConfig
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnButton
import xyz.navinda.ceylonnews.designsystem.components.CnButtonVariant
import xyz.navinda.ceylonnews.designsystem.components.CnConfirmDialog
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.components.CnDialog
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle
import xyz.navinda.ceylonnews.designsystem.components.CnSettingRow
import xyz.navinda.ceylonnews.designsystem.components.CnSettingsCard
import xyz.navinda.ceylonnews.designsystem.components.CnSwitch
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.components.cnHazeSource
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.Formatters
import xyz.navinda.ceylonnews.ui.common.GlassHeader
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions
import xyz.navinda.ceylonnews.ui.language.Languages

/** Everything the settings screen can ask the app to do. */
data class SettingsActions(
    val onThemeChange: (ThemeChoice) -> Unit,
    val onLanguageChange: (String) -> Unit,
    val onCustomFontChange: (Boolean) -> Unit,
    val onFontSizeChange: (ArticleFontSize) -> Unit,
    val onDensityChange: (FeedDensity) -> Unit,
    val onHideReadChange: (Boolean) -> Unit,
    val onClearCache: (onResult: (Boolean) -> Unit) -> Unit,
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
            onReset = viewModel::reset,
            onOpenSaved = onOpenSaved,
            onOpenHistory = onOpenHistory,
            onOpenLicenses = onOpenLicenses
        )
    )
}

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    val insets = LocalCnInsets.current
    val openLink = rememberOpenLink()
    var headerHeight by remember { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf<SettingsDialog?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        CnContentColumn {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .cnHazeSource()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = CnSpacing.containerPadding,
                        end = CnSpacing.containerPadding,
                        bottom = insets.bodyBottom
                    )
            ) {
                Spacer(modifier = Modifier.height(headerHeight.dp + CnSpacing.md))
                CnSectionTitle(text = stringResource(R.string.settings_preferences))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_theme),
                        icon = PhosphorIcons.moon,
                        value = themeName(state.theme),
                        showCaret = true,
                        onClick = { dialog = SettingsDialog.Theme }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_content_language),
                        icon = PhosphorIcons.translate,
                        value = languageName(state.language),
                        showCaret = true,
                        showDivider = false,
                        onClick = { dialog = SettingsDialog.Language }
                    )
                }

                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_display))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_script_font),
                        icon = PhosphorIcons.textT,
                        onClick = { actions.onCustomFontChange(!state.customFont) },
                        trailing = {
                            CnSwitch(
                                checked = state.customFont,
                                onCheckedChange = actions.onCustomFontChange
                            )
                        }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_article_text_size),
                        icon = PhosphorIcons.textAa,
                        value = fontSizeName(state.fontSize),
                        showCaret = true,
                        showDivider = false,
                        onClick = { dialog = SettingsDialog.FontSize }
                    )
                }

                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_feed))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_feed_density),
                        icon = PhosphorIcons.newspaper,
                        value = densityName(state.density),
                        showCaret = true,
                        onClick = { dialog = SettingsDialog.Density }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_hide_read),
                        icon = PhosphorIcons.newspaperClipping,
                        showDivider = false,
                        toggleChecked = state.hideRead,
                        onToggleChange = actions.onHideReadChange
                    )
                }

                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_library))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_saved_articles),
                        icon = PhosphorIcons.bookmark,
                        showCaret = true,
                        onClick = actions.onOpenSaved
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_read_history),
                        icon = PhosphorIcons.clockCounterClockwise,
                        showCaret = true,
                        showDivider = false,
                        onClick = actions.onOpenHistory
                    )
                }

                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_storage))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_cache_size),
                        icon = PhosphorIcons.hardDrive,
                        value = cacheValue(state.cache),
                        showDivider = true
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_clear_cache),
                        icon = PhosphorIcons.broom,
                        iconTint = palette.accent,
                        showDivider = false,
                        onClick = { dialog = SettingsDialog.ClearCache }
                    )
                }
                CnText(
                    text = stringResource(R.string.settings_cache_note),
                    style = CnType.textSm,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = CnSpacing.sm, end = 4.dp)
                )

                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_about))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_version),
                        value = BuildConfig.APP_VERSION
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_developed_by),
                        value = stringResource(R.string.settings_developed_by_value)
                    )
                }

                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_contact))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_web),
                        value = "minihq.app",
                        showCaret = true,
                        onClick = { openLink(WEB_URL) }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_mail),
                        value = "support@minihq.app",
                        showCaret = true,
                        showDivider = false,
                        onClick = { openLink(MAIL_URL) }
                    )
                }

                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_legal))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_licenses),
                        icon = PhosphorIcons.newspaperClipping,
                        showCaret = true,
                        showDivider = false,
                        onClick = actions.onOpenLicenses
                    )
                }

                Spacer(modifier = Modifier.height(CnSpacing.xl))
                CnButton(
                    text = stringResource(R.string.settings_contact),
                    onClick = { dialog = SettingsDialog.Contact },
                    variant = CnButtonVariant.ContactOutline
                )
                Spacer(modifier = Modifier.height(CnSpacing.md))
                CnButton(
                    text = stringResource(R.string.settings_reset),
                    onClick = { dialog = SettingsDialog.Reset },
                    variant = CnButtonVariant.DangerOutline
                )
            }
        }

        GlassHeader(onHeight = { headerHeight = it }) {
            CnText(
                text = stringResource(R.string.settings_title),
                style = CnType.h1.copy(fontWeight = FontWeight.ExtraBold),
                color = palette.textMain,
                heading = true
            )
        }
    }

    when (dialog) {
        SettingsDialog.Theme -> ThemeDialog(
            current = state.theme,
            onSelect = {
                actions.onThemeChange(it)
                dialog = null
            },
            onDismiss = { dialog = null }
        )

        SettingsDialog.Language -> LanguageDialog(
            current = state.language,
            onSelect = {
                actions.onLanguageChange(it)
                dialog = null
            },
            onDismiss = { dialog = null }
        )

        SettingsDialog.FontSize -> FontSizeDialog(
            current = state.fontSize,
            onSelect = {
                actions.onFontSizeChange(it)
                dialog = null
            },
            onDismiss = { dialog = null }
        )

        SettingsDialog.Density -> DensityDialog(
            current = state.density,
            onSelect = {
                actions.onDensityChange(it)
                dialog = null
            },
            onDismiss = { dialog = null }
        )

        SettingsDialog.ClearCache -> CnConfirmDialog(
            title = stringResource(R.string.settings_clear_cache),
            message = stringResource(R.string.settings_clear_cache_message),
            confirmLabel = stringResource(R.string.settings_clear),
            onConfirm = {
                dialog = null
                actions.onClearCache { }
            },
            onDismiss = { dialog = null }
        )

        SettingsDialog.Reset -> CnConfirmDialog(
            title = stringResource(R.string.settings_reset_title),
            message = stringResource(R.string.settings_reset_message),
            confirmLabel = stringResource(R.string.settings_reset_confirm),
            onConfirm = {
                dialog = null
                actions.onReset()
            },
            onDismiss = { dialog = null }
        )

        SettingsDialog.Contact -> ContactDialog(
            onWeb = { openLink(WEB_URL) },
            onMail = { openLink(MAIL_URL) },
            onDismiss = { dialog = null }
        )

        null -> Unit
    }
}

/** Opens a link through the platform seam and toasts when nothing can handle it. */
@Composable
private fun rememberOpenLink(): (String) -> Unit {
    val platform = LocalPlatformActions.current
    val feedback = LocalFeedback.current
    val noBrowser = stringResource(R.string.toast_no_browser)
    return { url ->
        if (!platform.links.open(url)) {
            feedback.showToast(noBrowser)
        }
    }
}

@Composable
private fun cacheValue(state: CacheSizeState): String = when (state) {
    CacheSizeState.Loading -> stringResource(R.string.settings_calculating)
    is CacheSizeState.Value -> Formatters.cacheSize(state.bytes)
    CacheSizeState.Unavailable -> stringResource(R.string.settings_not_available)
}

@Composable
private fun languageName(code: String): String {
    val language = Language.fromCode(code).takeIf { it != Language.Unknown } ?: Language.En
    return Languages.endonym(language)
}

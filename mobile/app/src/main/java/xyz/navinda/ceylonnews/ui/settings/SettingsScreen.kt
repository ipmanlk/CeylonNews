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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.BuildConfig
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnButton
import xyz.navinda.ceylonnews.designsystem.components.CnButtonVariant
import xyz.navinda.ceylonnews.designsystem.components.CnConfirmDialog
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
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
import xyz.navinda.ceylonnews.ui.common.GlassHeader

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    val insets = LocalCnInsets.current
    val openLink = rememberOpenLink()
    var headerHeight by rememberSaveable { mutableIntStateOf(0) }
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
                        label = stringResource(R.string.settings_refresh_interval),
                        icon = PhosphorIcons.clockCounterClockwise,
                        value = refreshIntervalName(state.refreshIntervalMinutes),
                        showCaret = true,
                        onClick = { dialog = SettingsDialog.RefreshInterval }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_hide_read),
                        icon = PhosphorIcons.newspaperClipping,
                        toggleChecked = state.hideRead,
                        onToggleChange = actions.onHideReadChange
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_archive_autofill),
                        icon = PhosphorIcons.clockCounterClockwise,
                        toggleChecked = state.archiveAutoFill,
                        onToggleChange = actions.onArchiveAutoFillChange
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_mobile_data),
                        icon = PhosphorIcons.wifiSlash,
                        showDivider = false,
                        toggleChecked = state.allowMobileData,
                        onToggleChange = actions.onMobileDataChange
                    )
                }

                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_source_status))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_source_status),
                        value = pluralStringResource(
                            R.plurals.settings_source_status_value,
                            state.sourceCount,
                            state.sourceCount,
                            state.sourceBundleVersion
                        )
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_check_source_updates),
                        showCaret = true,
                        onClick = {
                            actions.onCheckSourceUpdates { _, _ -> }
                        }
                    )
                    ArchiveFetchRow(onClick = { dialog = SettingsDialog.ArchiveSources })
                    CnSettingRow(
                        label = stringResource(R.string.settings_reset_source_list),
                        showCaret = true,
                        onClick = {
                            actions.onResetSourceList { }
                        }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_share_diagnostics),
                        showCaret = true,
                        showDivider = false,
                        onClick = actions.onShareDiagnostics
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
                        label = stringResource(R.string.settings_storage_articles),
                        value = cacheBucket(state.cache) { it.articleBytes }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_storage_http),
                        value = cacheBucket(state.cache) { it.httpBytes }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_storage_images),
                        value = cacheBucket(state.cache) { it.imageBytes }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_storage_saved_images),
                        value = cacheBucket(state.cache) { it.savedImageBytes },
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

        SettingsDialog.RefreshInterval -> RefreshIntervalDialog(
            current = state.refreshIntervalMinutes,
            onSelect = {
                actions.onRefreshIntervalChange(it)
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

        SettingsDialog.ArchiveSources -> ArchiveSourcesDialog(
            sources = state.archiveSources,
            onSelect = { sourceId ->
                actions.onFetchOlder(sourceId)
                dialog = null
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

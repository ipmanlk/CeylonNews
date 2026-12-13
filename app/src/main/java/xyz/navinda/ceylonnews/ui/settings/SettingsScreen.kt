package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnButton
import xyz.navinda.ceylonnews.designsystem.components.CnButtonVariant
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle
import xyz.navinda.ceylonnews.designsystem.components.CnSettingRow
import xyz.navinda.ceylonnews.designsystem.components.CnSettingsCard
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.GlassHeader
import xyz.navinda.ceylonnews.ui.common.fontSizeName
import xyz.navinda.ceylonnews.ui.common.themeName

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
                        icon = PhosphorIcons.circleHalfTilt,
                        value = themeName(state.theme),
                        showCaret = true,
                        onClick = { dialog = SettingsDialog.Theme }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_content_language),
                        icon = PhosphorIcons.globe,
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
                        toggleChecked = state.customFont,
                        onToggleChange = actions.onCustomFontChange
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
                        icon = PhosphorIcons.rows,
                        value = densityName(state.density),
                        showCaret = true,
                        onClick = { dialog = SettingsDialog.Density }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_hide_read),
                        icon = PhosphorIcons.eyeSlash,
                        toggleChecked = state.hideRead,
                        onToggleChange = actions.onHideReadChange,
                        showDivider = false
                    )
                }

                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_data_media))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_refresh_interval),
                        icon = PhosphorIcons.arrowClockwise,
                        value = refreshIntervalName(state.refreshIntervalMinutes),
                        showCaret = true,
                        onClick = { dialog = SettingsDialog.RefreshInterval }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_mobile_data),
                        icon = PhosphorIcons.wifiHigh,
                        toggleChecked = state.allowMobileData,
                        onToggleChange = actions.onMobileDataChange
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_preload_articles),
                        icon = PhosphorIcons.downloadSimple,
                        toggleChecked = state.preloadArticles,
                        onToggleChange = actions.onPreloadArticlesChange
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_images),
                        icon = PhosphorIcons.image,
                        value = imageLoadingName(state.imageLoading),
                        showCaret = true,
                        onClick = { dialog = SettingsDialog.ImageLoading }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_video_players),
                        icon = PhosphorIcons.videoCamera,
                        value = videoLoadingName(state.videoLoading),
                        showCaret = true,
                        onClick = { dialog = SettingsDialog.VideoLoading },
                        showDivider = false
                    )
                }
                CnText(
                    text = stringResource(R.string.settings_data_media_note),
                    style = CnType.textSm,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = CnSpacing.sm, end = 4.dp)
                )

                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_notifications))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_new_story_alerts),
                        icon = PhosphorIcons.bell,
                        toggleChecked = state.newStoryAlerts,
                        onToggleChange = actions.onNewStoryAlertsChange
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_alert_interval),
                        icon = PhosphorIcons.clockCounterClockwise,
                        value = alertIntervalName(state.alertIntervalMinutes),
                        showCaret = state.newStoryAlerts,
                        showDivider = false,
                        enabled = state.newStoryAlerts,
                        onClick = if (state.newStoryAlerts) {
                            { dialog = SettingsDialog.AlertInterval }
                        } else {
                            null
                        }
                    )
                }
                CnText(
                    text = stringResource(R.string.settings_notifications_note),
                    style = CnType.textSm,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = CnSpacing.sm, end = 4.dp)
                )

                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_library))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_saved_articles),
                        icon = PhosphorIcons.bookmarkSimple,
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
                        label = stringResource(R.string.settings_cache_details),
                        icon = PhosphorIcons.database,
                        value = cacheValue(state.cache),
                        showCaret = true,
                        onClick = { dialog = SettingsDialog.CacheDetails }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_clear_cache),
                        icon = PhosphorIcons.broom,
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
                CnSectionTitle(text = stringResource(R.string.settings_source_status))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_sources_included),
                        icon = PhosphorIcons.broadcast,
                        value = pluralStringResource(
                            R.plurals.settings_source_status_value,
                            state.sourceCount,
                            state.sourceCount
                        )
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_choose_sources),
                        icon = PhosphorIcons.check,
                        value = state.selectedSourceIds?.let { selected ->
                            pluralStringResource(
                                R.plurals.settings_sources_selected_value,
                                selected.size,
                                selected.size
                            )
                        } ?: stringResource(R.string.settings_sources_all),
                        showCaret = true,
                        onClick = { dialog = SettingsDialog.ChooseSources }
                    )
                    if (state.sourceUpdatesEnabled) {
                        CnSettingRow(
                            label = stringResource(R.string.settings_check_source_updates),
                            icon = PhosphorIcons.arrowsClockwise,
                            showCaret = true,
                            onClick = {
                                actions.onCheckSourceUpdates { _, _ -> }
                            }
                        )
                        CnSettingRow(
                            label = stringResource(R.string.settings_reset_source_list),
                            icon = PhosphorIcons.arrowCounterClockwise,
                            showCaret = true,
                            onClick = {
                                actions.onResetSourceList { }
                            }
                        )
                    }
                    CnSettingRow(
                        label = stringResource(R.string.settings_share_diagnostics),
                        icon = PhosphorIcons.paperPlaneTilt,
                        showCaret = true,
                        showDivider = false,
                        onClick = actions.onShareDiagnostics
                    )
                }
                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_about))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_version),
                        value = BuildConfig.APP_VERSION
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_developed_by),
                        value = stringResource(R.string.settings_developed_by_value),
                        showDivider = false
                    )
                }

                Spacer(modifier = Modifier.height(CnSpacing.lg))
                CnSectionTitle(text = stringResource(R.string.settings_contact))
                CnSettingsCard {
                    CnSettingRow(
                        label = stringResource(R.string.settings_web),
                        icon = PhosphorIcons.globe,
                        value = "minihq.app",
                        showCaret = true,
                        onClick = { openLink(WEB_URL) }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_mail),
                        icon = PhosphorIcons.envelopeSimple,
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
                        label = stringResource(R.string.settings_privacy),
                        icon = PhosphorIcons.shieldCheck,
                        showCaret = true,
                        onClick = { openLink(PRIVACY_URL) }
                    )
                    CnSettingRow(
                        label = stringResource(R.string.settings_licenses),
                        icon = PhosphorIcons.fileText,
                        showCaret = true,
                        showDivider = false,
                        onClick = actions.onOpenLicenses
                    )
                }

                Spacer(modifier = Modifier.height(CnSpacing.xl))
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

    SettingsDialogHost(
        dialog = dialog,
        state = state,
        actions = actions,
        onDismiss = { dialog = null }
    )
}

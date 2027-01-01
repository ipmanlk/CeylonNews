package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.health.SourceHealthState
import xyz.navinda.ceylonnews.data.settings.SourceSettingsUpdateResult
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle
import xyz.navinda.ceylonnews.designsystem.components.CnSettingRow
import xyz.navinda.ceylonnews.designsystem.components.CnSettingsCard
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.GlassHeader
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions

/** What the troubleshooting screen can ask the app to do. */
data class TroubleshootingActions(
    val onCheckNow: () -> Unit = {},
    val onResetSourceList: () -> Unit = {},
    val onShareDiagnostics: () -> Unit = {}
)

/**
 * Help for a reader whose sources are not loading: the actions a helper would ask
 * for first, then the bundle details and every pipeline's health, problems first.
 */
@Composable
fun TroubleshootingScreen(
    state: TroubleshootingUiState,
    actions: TroubleshootingActions,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {}
) {
    val palette = LocalCnColors.current
    val insets = LocalCnInsets.current
    var headerHeight by rememberSaveable { mutableIntStateOf(0) }
    val health = remember(state.health) { problemSourcesFirst(state.health) }
    Box(modifier = modifier.fillMaxSize()) {
        CnContentColumn {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("troubleshooting.list"),
                contentPadding = PaddingValues(
                    top = headerHeight.dp + CnSpacing.md,
                    bottom = insets.bodyBottom
                )
            ) {
                item(key = "actions-heading") {
                    Column(
                        modifier = Modifier.padding(
                            horizontal = CnSpacing.containerPadding,
                            vertical = CnSpacing.sm
                        )
                    ) {
                        CnSectionTitle(text = stringResource(R.string.troubleshooting_actions))
                        CnSettingsCard {
                            if (state.updatesConfigured) {
                                CnSettingRow(
                                    label = stringResource(R.string.settings_check_now),
                                    icon = PhosphorIcons.arrowsClockwise,
                                    value = if (state.checking) {
                                        stringResource(R.string.settings_checking)
                                    } else {
                                        null
                                    },
                                    showCaret = true,
                                    enabled = !state.checking,
                                    onClick = actions.onCheckNow
                                )
                            }
                            CnSettingRow(
                                label = stringResource(R.string.settings_reset_source_list),
                                icon = PhosphorIcons.arrowCounterClockwise,
                                showCaret = true,
                                enabled = !state.checking,
                                onClick = actions.onResetSourceList
                            )
                            CnSettingRow(
                                label = stringResource(R.string.settings_share_diagnostics),
                                icon = PhosphorIcons.paperPlaneTilt,
                                showCaret = true,
                                showDivider = false,
                                onClick = actions.onShareDiagnostics
                            )
                        }
                    }
                }
                item(key = "bundle-heading") {
                    Column(
                        modifier = Modifier.padding(
                            horizontal = CnSpacing.containerPadding,
                            vertical = CnSpacing.sm
                        )
                    ) {
                        CnSectionTitle(text = stringResource(R.string.settings_source_bundle))
                        CnSettingsCard {
                            CnSettingRow(
                                label = stringResource(R.string.settings_bundle_version),
                                value = state.bundleVersion.toString()
                            )
                            CnSettingRow(
                                label = stringResource(R.string.settings_bundle_packaged_version),
                                value = state.packagedVersion?.toString()
                                    ?: stringResource(R.string.settings_not_available)
                            )
                            CnSettingRow(
                                label = stringResource(R.string.settings_bundle_downloaded_version),
                                value = state.downloadedVersion?.toString()
                                    ?: stringResource(R.string.settings_not_available)
                            )
                            CnSettingRow(
                                label = stringResource(R.string.settings_last_checked),
                                value = settingsTime(state.lastCheckedAt)
                            )
                            CnSettingRow(
                                label = stringResource(R.string.settings_last_updated),
                                value = settingsTime(state.lastUpdatedAt)
                            )
                            CnSettingRow(
                                label = stringResource(R.string.settings_last_error),
                                value = state.lastError?.let(SourceDiagnosticsReport::errorText)
                                    ?: stringResource(R.string.settings_no_error),
                                showDivider = false
                            )
                        }
                    }
                }
                item(key = "health-heading") {
                    Column(
                        modifier = Modifier.padding(
                            horizontal = CnSpacing.containerPadding,
                            vertical = CnSpacing.sm
                        )
                    ) {
                        CnSectionTitle(text = stringResource(R.string.settings_source_health))
                        CnText(
                            text = stringResource(R.string.settings_source_health_note),
                            style = CnType.textSm,
                            color = palette.textSecondary,
                            modifier = Modifier.padding(
                                start = 4.dp,
                                bottom = CnSpacing.sm,
                                end = 4.dp
                            )
                        )
                        if (health.isEmpty()) {
                            CnText(
                                text = stringResource(R.string.settings_source_health_empty),
                                style = CnType.textSm,
                                color = palette.textSecondary,
                                modifier = Modifier.padding(
                                    start = 4.dp,
                                    top = CnSpacing.sm,
                                    end = 4.dp
                                )
                            )
                        } else {
                            CnSettingsCard {
                                health.forEachIndexed { index, row ->
                                    CnSettingRow(
                                        label = sourceLabel(row, row.language),
                                        value = sourceHealthName(row.state),
                                        showDivider = index != health.lastIndex
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        GlassHeader(onHeight = { headerHeight = it }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CnIconButton(
                    icon = PhosphorIcons.arrowLeft,
                    contentDescription = stringResource(R.string.article_back),
                    onClick = onBack,
                    tint = palette.textMain,
                    autoMirror = true
                )
                Spacer(modifier = Modifier.width(CnSpacing.sm))
                CnText(
                    text = stringResource(R.string.troubleshooting_title),
                    style = CnType.h1,
                    color = palette.textMain,
                    heading = true
                )
            }
        }
    }
}

@Composable
private fun sourceLabel(row: SourceHealthRow, language: String): String {
    val name = languageName(language)
    return "${row.sourceName} · $name"
}

@Composable
private fun sourceHealthName(state: SourceHealthState): String = stringResource(
    when (state) {
        SourceHealthState.HEALTHY -> R.string.source_health_healthy
        SourceHealthState.STALE -> R.string.source_health_stale
        SourceHealthState.FAILING -> R.string.source_health_failing
        SourceHealthState.PAUSED -> R.string.source_health_paused
        SourceHealthState.NEEDS_APP_OPEN -> R.string.source_health_needs_app_open
        SourceHealthState.NEEDS_APP_UPDATE -> R.string.source_health_needs_update
    }
)

/** Wires the troubleshooting screen to its view model and reports each action. */
@Composable
fun TroubleshootingRoute(
    onBack: () -> Unit,
    viewModel: TroubleshootingViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val feedback = LocalFeedback.current
    val platform = LocalPlatformActions.current
    val resources = LocalResources.current
    val checkCurrent = stringResource(R.string.settings_check_now_current)
    val checkFailed = stringResource(R.string.settings_source_update_failed)
    val resetComplete = stringResource(R.string.settings_source_reset_complete)
    val resetFailed = stringResource(R.string.settings_source_reset_failed)
    val diagnosticsTitle = stringResource(R.string.settings_share_diagnostics_title)
    val diagnosticsFailed = stringResource(R.string.settings_share_diagnostics_failed)
    TroubleshootingScreen(
        state = state,
        onBack = onBack,
        actions = TroubleshootingActions(
            onCheckNow = {
                viewModel.checkNow { result ->
                    val message = when (result) {
                        is SourceSettingsUpdateResult.Updated ->
                            resources.getString(
                                R.string.settings_check_now_updated,
                                result.version
                            )

                        is SourceSettingsUpdateResult.Failed -> checkFailed

                        else -> checkCurrent
                    }
                    feedback.showToast(message)
                }
            },
            onResetSourceList = {
                viewModel.resetSourceList { success ->
                    feedback.showToast(if (success) resetComplete else resetFailed)
                }
            },
            onShareDiagnostics = {
                viewModel.shareDiagnostics { report ->
                    if (report == null || !platform.share.shareText(diagnosticsTitle, report)) {
                        feedback.showToast(diagnosticsFailed)
                    }
                }
            }
        )
    )
}

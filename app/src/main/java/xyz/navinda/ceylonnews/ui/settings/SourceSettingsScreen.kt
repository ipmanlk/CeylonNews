package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.health.SourceHealthState
import xyz.navinda.ceylonnews.data.settings.RecommendedSources
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle
import xyz.navinda.ceylonnews.designsystem.components.CnSettingRow
import xyz.navinda.ceylonnews.designsystem.components.CnSettingsCard
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.SourceSelectionDialog

/** What the source section can ask the app to do. */
data class SourceSettingsActions(
    val onSourcesChange: (SourceChoice) -> Unit = {},
    val onCheckNow: () -> Unit = {},
    val onResetSourceList: () -> Unit = {},
    val onShareDiagnostics: () -> Unit = {}
)

/**
 * The source bundle, its update state, the source selection and every pipeline's
 * health. It reads the catalogue in use, so the rows follow an installed bundle.
 */
@Composable
fun SourceSettingsScreen(
    state: SourceSettingsUiState,
    actions: SourceSettingsActions,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    var choosingSources by remember { mutableStateOf(false) }
    Column(modifier = modifier) {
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
                showDivider = state.updatesConfigured
            )
            if (state.updatesConfigured) {
                CnSettingRow(
                    label = stringResource(R.string.settings_check_now),
                    icon = PhosphorIcons.arrowsClockwise,
                    value = if (state.checking) {
                        stringResource(
                            R.string.settings_checking
                        )
                    } else {
                        null
                    },
                    showCaret = true,
                    showDivider = false,
                    enabled = !state.checking,
                    onClick = actions.onCheckNow
                )
            }
        }

        Spacer(modifier = Modifier.height(CnSpacing.lg))
        CnSectionTitle(text = stringResource(R.string.settings_source_status))
        CnSettingsCard {
            CnSettingRow(
                label = stringResource(R.string.settings_sources_included),
                icon = PhosphorIcons.broadcast,
                value = pluralStringResource(
                    R.plurals.settings_source_status_value,
                    state.availableSources.size,
                    state.availableSources.size
                )
            )
            CnSettingRow(
                label = stringResource(R.string.settings_choose_sources),
                icon = PhosphorIcons.check,
                value = sourceChoiceValue(state.sourceChoice),
                showCaret = true,
                onClick = { choosingSources = true }
            )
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

        Spacer(modifier = Modifier.height(CnSpacing.lg))
        CnSectionTitle(text = stringResource(R.string.settings_source_health))
        CnText(
            text = stringResource(R.string.settings_source_health_note),
            style = CnType.textSm,
            color = palette.textSecondary,
            modifier = Modifier.padding(start = 4.dp, bottom = CnSpacing.sm, end = 4.dp)
        )
        CnSettingsCard {
            state.health.forEachIndexed { index, row ->
                CnSettingRow(
                    label = sourceLabel(row),
                    value = sourceHealthName(row.state),
                    showDivider = index != state.health.lastIndex
                )
            }
        }
        if (state.health.isEmpty()) {
            CnText(
                text = stringResource(R.string.settings_source_health_empty),
                style = CnType.textSm,
                color = palette.textSecondary,
                modifier = Modifier.padding(start = 4.dp, top = CnSpacing.sm, end = 4.dp)
            )
        }
    }
    if (choosingSources) {
        SourceSelectionDialog(
            sources = state.availableSources,
            choice = state.sourceChoice,
            recommendedIds = RecommendedSources.idsFor(state.language),
            onSave = actions.onSourcesChange,
            onDismiss = { choosingSources = false }
        )
    }
}

@Composable
private fun sourceChoiceValue(choice: SourceChoice): String = when (choice) {
    SourceChoice.Recommended -> stringResource(R.string.settings_sources_recommended)

    SourceChoice.All -> stringResource(R.string.settings_sources_all)

    is SourceChoice.Only -> pluralStringResource(
        R.plurals.settings_sources_selected_value,
        choice.ids.size,
        choice.ids.size
    )
}

/** The source name with the language its pipeline carries. */
@Composable
private fun sourceLabel(row: SourceHealthRow): String {
    val language = languageName(row.language)
    return "${row.sourceName} · $language"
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

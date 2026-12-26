package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.settings.SourceSettingsUpdateResult
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions

/** Wires the source section to its view model and reports what an action did. */
@Composable
fun SourceSettingsRoute(viewModel: SourceSettingsViewModel = hiltViewModel()) {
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
    SourceSettingsScreen(
        state = state,
        actions = SourceSettingsActions(
            onSourcesChange = viewModel::setSourceSelection,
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

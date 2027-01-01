package xyz.navinda.ceylonnews.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.BuildConfig
import xyz.navinda.ceylonnews.data.diagnostics.DiagnosticsRedaction
import xyz.navinda.ceylonnews.data.diagnostics.SourceDiagnostics
import xyz.navinda.ceylonnews.data.health.EnabledPipelines
import xyz.navinda.ceylonnews.data.health.SourceHealthRepository
import xyz.navinda.ceylonnews.data.health.SourceHealthRules
import xyz.navinda.ceylonnews.data.health.SourceHealthState
import xyz.navinda.ceylonnews.data.settings.RecommendedSources
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.settings.SourceSettingsCatalog
import xyz.navinda.ceylonnews.data.settings.SourceSettingsUpdateResult
import xyz.navinda.ceylonnews.data.time.Clock

/** One pipeline's health as the troubleshooting list shows it. */
data class SourceHealthRow(
    val sourceName: String,
    val language: String,
    val state: SourceHealthState,
    val detail: String?
)

/** Everything the troubleshooting screen shows. */
data class TroubleshootingUiState(
    val language: String = "en",
    val bundleVersion: Int = 0,
    val packagedVersion: Int? = null,
    val downloadedVersion: Int? = null,
    val lastCheckedAt: Long? = null,
    val lastUpdatedAt: Long? = null,
    val lastError: String? = null,
    val checking: Boolean = false,
    val updatesConfigured: Boolean = false,
    val health: List<SourceHealthRow> = emptyList()
)

/**
 * Reads the catalogue and follows its refresh rows while troubleshooting is open.
 * Health comes from those rows and the active catalogue; the full support report is
 * collected only when the reader asks to share it.
 */
@HiltViewModel
class TroubleshootingViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val catalog: SourceSettingsCatalog,
    private val diagnostics: SourceDiagnostics,
    private val health: SourceHealthRepository,
    private val clock: Clock,
    private val appScope: CoroutineScope
) : ViewModel() {
    private val checking = MutableStateFlow(false)

    val state: StateFlow<TroubleshootingUiState> = combine(
        combine(settings.settings, catalog.state) { stored, active ->
            stored to guardedSettingsCall { active ?: catalog.load() }
        },
        combine(health.pipelines, health.hosts) { pipelines, hosts -> pipelines to hosts },
        combine(health.bundle, checking) { row, isChecking -> row to isChecking }
    ) { (stored, catalogState), (rows, hosts), (bundleRow, isChecking) ->
        if (catalogState == null) return@combine TroubleshootingUiState(checking = isChecking)
        val language = EnabledPipelines.language(stored)
        val now = clock.nowMillis()
        val pausedHosts = hosts
            .filter { it.pausedUntil?.let { until -> until > now } == true }
            .map { it.host.lowercase() }
        val rowsById = rows.associateBy { it.id }
        val enabled = EnabledPipelines.ids(catalogState, stored)
        TroubleshootingUiState(
            language = language,
            bundleVersion = catalogState.version,
            packagedVersion = catalogState.packagedVersion,
            downloadedVersion = catalogState.downloadedVersion,
            lastCheckedAt = bundleRow?.checkedAt,
            lastUpdatedAt = bundleRow?.updatedAt,
            lastError = DiagnosticsRedaction.message(bundleRow?.lastError),
            checking = isChecking,
            updatesConfigured = guardedSettingsCall { catalog.hasAnyAddress() } ?: false,
            health = catalogState.pipelinesIn(language)
                .filter { it.id in enabled }
                .map { pipeline ->
                    SourceHealthRow(
                        sourceName = pipeline.sourceName,
                        language = pipeline.language,
                        state = SourceHealthRules.state(
                            pipeline = pipeline,
                            row = rowsById[pipeline.id],
                            nowMillis = now,
                            appOpen = true,
                            userIntervalMinutes = stored.refreshIntervalMinutes,
                            policyMinutes = catalogState.policy.minRefreshMinutes,
                            hostPaused = SourceHealthRules.isHostPaused(
                                pipeline.recipe,
                                pausedHosts
                            )
                        ),
                        detail = pipeline.detail
                    )
                }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TroubleshootingUiState())

    /**
     * Runs an on-demand check in the application scope, so leaving the screen does not
     * stop it. A newer bundle republishes the catalogue and refresh rows on install.
     */
    fun checkNow(onResult: (SourceSettingsUpdateResult) -> Unit) {
        if (checking.value) return
        checking.value = true
        appScope.launch {
            val result = try {
                catalog.check()
            } catch (cancelled: CancellationException) {
                checking.value = false
                throw cancelled
            } catch (_: Exception) {
                SourceSettingsUpdateResult.Failed
            }
            checking.value = false
            onResult(result)
        }
    }

    /** Drops the downloaded bundles and returns to the one packaged in the app. */
    fun resetSourceList(onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            onResult(guardedSettingsCall { catalog.reset() } != null)
        }
    }

    fun shareDiagnostics(onResult: (String?) -> Unit) {
        viewModelScope.launch {
            onResult(
                guardedSettingsCall {
                    val catalogState = catalog.state.value ?: catalog.load()
                    val stored = settings.current()
                    val enabled = EnabledPipelines.ids(catalogState, stored)
                    val data = diagnostics.snapshot(
                        appOpen = true,
                        userIntervalMinutes = stored.refreshIntervalMinutes,
                        enabledPipelineIds = enabled,
                        nowMillis = clock.nowMillis()
                    )
                    SourceDiagnosticsReport.format(BuildConfig.APP_VERSION, data)
                }
            )
        }
    }
}

/**
 * Problem states first so a helper sees what is broken before what works. The
 * order inside each group stays as the catalogue gave it.
 */
internal fun problemSourcesFirst(rows: List<SourceHealthRow>): List<SourceHealthRow> {
    val (problem, fine) = rows.partition { it.state != SourceHealthState.HEALTHY }
    return problem + fine
}

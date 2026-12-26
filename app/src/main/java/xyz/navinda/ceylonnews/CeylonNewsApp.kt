package xyz.navinda.ceylonnews

import android.app.Application
import android.content.Context
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttp
import okio.Path.Companion.toOkioPath
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.platform.AppForegroundTracker
import xyz.navinda.ceylonnews.platform.CoilImageCache
import xyz.navinda.ceylonnews.platform.notifications.NewStoryAlertNotifier
import xyz.navinda.ceylonnews.platform.work.BackgroundWorkCutover
import xyz.navinda.ceylonnews.platform.work.BackgroundWorkScheduler
import xyz.navinda.ceylonnews.platform.work.BackgroundWorkStartup

/**
 * The application object. Hilt builds the dependency graph here, so nothing else
 * constructs app-wide objects by hand. It also owns the image loader and its
 * bounded disk cache, which the Settings screen counts and clears.
 */
@HiltAndroidApp
class CeylonNewsApp :
    Application(),
    SingletonImageLoader.Factory,
    Configuration.Provider {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        OkHttp.initialize(this)
        val settings = EntryPointAccessors.fromApplication(
            this,
            SettingsEntryPoint::class.java
        ).settings()
        val alerts = EntryPointAccessors.fromApplication(
            this,
            AlertsEntryPoint::class.java
        ).alerts()
        // Registered before any Activity can start, so a tracker created later
        // still sees the visible screen.
        AppForegroundTracker.install(this) {
            scope.launch { claimPendingAlerts(settings, alerts) }
        }
        scope.launch {
            BackgroundWorkStartup.start(this@CeylonNewsApp, settings.current())
        }
        if (BackgroundWorkCutover.ENABLED) {
            observeSettings(settings)
        }
    }

    /**
     * The reader already saw whatever refreshed while the app was open, so leaving the
     * foreground claims those stories instead of announcing them afterwards.
     */
    private suspend fun claimPendingAlerts(
        settings: SettingsRepository,
        alerts: NewStoryAlertNotifier
    ) {
        val current = settings.current()
        if (!current.newStoryAlerts) return
        val language = current.language ?: return
        alerts.claimPending(language)
    }

    /**
     * A changed interval, network rule or preload choice updates the periodic refresh
     * straight away. The update keeps the running period and the unique name, so no
     * wake-up is lost and no second job appears.
     */
    private fun observeSettings(settings: SettingsRepository) {
        scope.launch {
            settings.settings
                .map { stored ->
                    Triple(
                        stored.refreshIntervalMinutes,
                        stored.allowMobileData,
                        stored.preloadArticles
                    )
                }
                .distinctUntilChanged()
                .drop(1)
                .collect { (_, _, preload) ->
                    val current = settings.current()
                    BackgroundWorkScheduler.scheduleRefresh(
                        this@CeylonNewsApp,
                        current,
                        update = true
                    )
                    if (!preload) {
                        BackgroundWorkScheduler.cancelPrefetch(this@CeylonNewsApp)
                    }
                }
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(
                EntryPointAccessors.fromApplication(this, WorkerFactoryEntryPoint::class.java)
                    .workerFactory()
            )
            .build()

    override fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .diskCache {
            DiskCache.Builder()
                .directory(context.cacheDir.resolve("image_cache").toOkioPath())
                .maxSizeBytes(CoilImageCache.HARD_BUDGET_BYTES)
                .build()
        }
        .build()
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WorkerFactoryEntryPoint {
    fun workerFactory(): HiltWorkerFactory
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SettingsEntryPoint {
    fun settings(): SettingsRepository
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AlertsEntryPoint {
    fun alerts(): NewStoryAlertNotifier
}

package xyz.navinda.ceylonnews.platform

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.StoreRestore
import xyz.navinda.ceylonnews.platform.notifications.NewStoryAlertNotifier
import xyz.navinda.ceylonnews.platform.work.BackgroundWorkScheduler

/**
 * The work a new process does before anything else needs the store: load the catalog,
 * repair a database that arrived from another phone, then schedule the background jobs.
 */
@Singleton
class AppStartup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val catalog: CatalogStore,
    private val restore: StoreRestore,
    private val alerts: NewStoryAlertNotifier
) {
    /** A failed step is logged and never stops the next one, so the app always opens. */
    suspend fun run() {
        step("load the catalog") { catalog.load() }
        step("repair a restored store") { restore.repairIfRestored() }
        step("schedule background work") {
            BackgroundWorkScheduler.scheduleAll(context, settings.current())
        }
    }

    /**
     * A changed interval, network rule or preload choice updates the periodic refresh
     * straight away. The update keeps the running period and the unique name, so no
     * wake-up is lost and no second job appears.
     */
    suspend fun followSettings() {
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
                BackgroundWorkScheduler.scheduleRefresh(context, settings.current(), update = true)
                if (!preload) BackgroundWorkScheduler.cancelPrefetch(context)
            }
    }

    /**
     * The reader already saw whatever refreshed while the app was open, so leaving the
     * foreground claims those stories instead of announcing them afterwards.
     */
    suspend fun claimSeenStories() {
        val current = settings.current()
        if (!current.newStoryAlerts) return
        val language = current.language ?: return
        alerts.claimPending(language)
    }

    private suspend fun step(name: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("CeylonNews", "Could not $name", error)
        }
    }
}

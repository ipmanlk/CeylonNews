package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.data.source.SourceCatalogEndpoint

/**
 * Starts the background schedule that the cutover switch selects: the recipe jobs when
 * it is on, the old repository jobs when it is still off. Startup and a reset both use
 * this, so the new workers can never run beside the old ones.
 */
internal object BackgroundWorkStartup {
    fun start(context: Context, settings: UserSettings) {
        if (BackgroundWorkCutover.ENABLED) {
            BackgroundWorkScheduler.scheduleAll(context, settings)
            return
        }
        BackgroundWorkScheduler.cancelNew(context)
        RefreshWorkScheduler.schedulePeriodic(
            context,
            settings.refreshIntervalMinutes,
            settings.allowMobileData
        )
        if (CatalogUpdateCutover.ENABLED) {
            RefreshWorkScheduler.cancelSourceBundleUpdates(context)
            CatalogUpdateScheduler.schedulePeriodic(context)
        } else {
            CatalogUpdateScheduler.cancelAll(context)
            if (SourceCatalogEndpoint.enabled) {
                RefreshWorkScheduler.scheduleSourceBundleUpdates(context)
            } else {
                RefreshWorkScheduler.cancelSourceBundleUpdates(context)
            }
        }
    }

    /** Cancels every scheduled job, catalog included, before a reset clears the store. */
    fun stop(context: Context) {
        BackgroundWorkScheduler.cancelNew(context)
        BackgroundWorkScheduler.cancelLegacy(context)
        CatalogUpdateScheduler.cancelAll(context)
    }
}

package xyz.navinda.ceylonnews.platform

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.ResetHooks
import xyz.navinda.ceylonnews.platform.browser.WebViewPageRenderer
import xyz.navinda.ceylonnews.platform.work.BackgroundWorkScheduler
import xyz.navinda.ceylonnews.widget.HeadlinesWidget

/** The app side of a store reset: browser storage, work, the widget and its schedule. */
@Singleton
class AppResetHooks @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val browser: WebViewPageRenderer
) : ResetHooks {
    override suspend fun clearBrowserStorage() {
        xyz.navinda.ceylonnews.platform.browser.clearBrowserStorage()
        browser.clearCounts()
    }

    override suspend fun cancelBackgroundWork() {
        BackgroundWorkScheduler.cancelAll(context)
    }

    override suspend fun refreshWidget() {
        HeadlinesWidget.refresh(context)
    }

    override suspend fun restartBackgroundWork() {
        BackgroundWorkScheduler.scheduleAll(context, settings.current())
    }
}

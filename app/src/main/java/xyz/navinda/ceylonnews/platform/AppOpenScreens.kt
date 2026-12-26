package xyz.navinda.ceylonnews.platform

import javax.inject.Inject
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.store.OpenScreens
import xyz.navinda.ceylonnews.data.store.ScreenPresence

/** Tells cleanup whether a feed, an article or the whole app is on screen. */
@Singleton
class AppOpenScreens @Inject constructor(private val foreground: AppForegroundTracker) :
    OpenScreens {
    override fun anyOpen(): Boolean =
        ScreenPresence.anyOpen() || foreground.isForeground
}

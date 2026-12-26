package xyz.navinda.ceylonnews.platform

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.store.ScreenPresence

/**
 * Tracks whether an Activity is visible and reports when the last one leaves, so screen
 * presence and alert claiming stay in step with the reader. The state lives on the
 * Application, not on this object, so a tracker first created while the screen is already
 * open still reads the truth.
 */
@Singleton
class AppForegroundTracker @Inject constructor() {
    val isForeground: Boolean get() = ActivityVisibility.isForeground

    companion object {
        /**
         * Registers the process-wide callbacks once, before the first Activity starts.
         * [onBackground] runs when the last visible Activity stops.
         */
        fun install(application: Application, onBackground: () -> Unit = {}) =
            ActivityVisibility.install(application, onBackground)
    }
}

internal object ActivityVisibility : Application.ActivityLifecycleCallbacks {
    private val started = AtomicInteger()
    private var installed: Application? = null
    private var onBackground: () -> Unit = {}

    fun install(application: Application, background: () -> Unit = {}) {
        synchronized(this) {
            onBackground = background
            if (installed === application) return
            installed?.unregisterActivityLifecycleCallbacks(this)
            started.set(0)
            application.registerActivityLifecycleCallbacks(this)
            installed = application
        }
    }

    val isForeground: Boolean get() = started.get() > 0

    override fun onActivityStarted(activity: Activity) {
        if (started.getAndIncrement() == 0) ScreenPresence.appForegrounded()
    }

    override fun onActivityStopped(activity: Activity) {
        if (started.updateAndGet { current -> (current - 1).coerceAtLeast(0) } == 0) {
            ScreenPresence.appBackgrounded()
            onBackground()
        }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit
}

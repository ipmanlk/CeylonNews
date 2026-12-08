package xyz.navinda.ceylonnews.platform

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tracks whether an Activity is visible. The state lives on the Application,
 * not on this object, so a tracker first created while the screen is already
 * open still reads the truth. The Application installs the callbacks before
 * the first Activity can start.
 */
@Singleton
class AppForegroundTracker @Inject constructor() {
    val isForeground: Boolean get() = ActivityVisibility.isForeground

    companion object {
        /** Registers the process-wide callbacks once, before the first Activity starts. */
        fun install(application: Application) = ActivityVisibility.install(application)
    }
}

internal object ActivityVisibility : Application.ActivityLifecycleCallbacks {
    private val started = AtomicInteger(0)
    private var installed: Application? = null

    fun install(application: Application) {
        if (installed === application) return
        synchronized(this) {
            if (installed === application) return
            installed?.unregisterActivityLifecycleCallbacks(this)
            started.set(0)
            application.registerActivityLifecycleCallbacks(this)
            installed = application
        }
    }

    val isForeground: Boolean get() = started.get() > 0

    override fun onActivityStarted(activity: Activity) {
        started.incrementAndGet()
    }

    override fun onActivityStopped(activity: Activity) {
        started.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit
}

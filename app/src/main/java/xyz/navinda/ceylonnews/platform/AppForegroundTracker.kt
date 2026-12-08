package xyz.navinda.ceylonnews.platform

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/** Tracks whether an Activity is visible, so background workers can stay quiet. */
@Singleton
class AppForegroundTracker @Inject constructor(@ApplicationContext context: Context) {
    private val started = AtomicInteger(0)

    init {
        (context as Application).registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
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
        )
    }

    val isForeground: Boolean get() = started.get() > 0
}

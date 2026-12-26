package xyz.navinda.ceylonnews.data.store

import java.util.concurrent.atomic.AtomicInteger

/**
 * How many feed and article screens a process holds open. A feed handle counts while the
 * app is visible and for a short pause after it leaves the foreground, so a handle kept
 * in the background does not hold cleanup away for the rest of the process's life. Article
 * handles count until they close.
 */
object ScreenPresence {
    /** How long a paused feed handle still counts as open after the app leaves the foreground. */
    const val FEED_PAUSE_GRACE_MILLIS = 30L * 60 * 1000

    private val feeds = AtomicInteger()
    private val articles = AtomicInteger()

    @Volatile
    private var backgroundedAt: Long? = null

    fun feedOpened() {
        feeds.incrementAndGet()
    }

    fun feedClosed() {
        feeds.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
    }

    fun articleOpened() {
        articles.incrementAndGet()
    }

    fun articleClosed() {
        articles.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
    }

    /** The app has a visible screen, so paused feeds count as open again. */
    fun appForegrounded() {
        backgroundedAt = null
    }

    /** The last screen left, starting the pause that a feed handle may outlive. */
    fun appBackgrounded() = appBackgroundedAt(System.currentTimeMillis())

    internal fun appBackgroundedAt(at: Long) {
        backgroundedAt = at
    }

    /** Whether any feed or article screen still needs the store left alone. */
    fun anyOpen(): Boolean = anyOpenAt(System.currentTimeMillis())

    internal fun anyOpenAt(now: Long): Boolean {
        if (articles.get() > 0) return true
        if (feeds.get() <= 0) return false
        val since = backgroundedAt ?: return true
        return now - since <= FEED_PAUSE_GRACE_MILLIS
    }

    /** Forgets every count, so a process or test starts from a closed app. */
    fun clear() {
        feeds.set(0)
        articles.set(0)
        backgroundedAt = null
    }
}

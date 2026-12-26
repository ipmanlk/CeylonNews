package xyz.navinda.ceylonnews.data.store

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One owner of background store work at a time. Cleanup takes it for the whole of its
 * deleting and trimming, and a refresh, walk or download can take it for the same
 * reason. Until that work is wired here, the generation checks and the coverage a list
 * write re-reads still drop results that lost their race.
 */
object StoreWork {
    private val lock = Mutex()

    suspend fun <T> exclusive(block: suspend () -> T): T = lock.withLock { block() }
}

/**
 * The pipelines the catalog lists now, including paused ones and ones waiting for an app
 * update. Null means the catalog could not be read, and then nothing is removed: an
 * unknown list must never be treated as an empty one.
 */
fun interface ListedPipelines {
    suspend fun ids(): Set<String>?
}

/**
 * Whether a screen is reading right now. Cleanup stays away while one is open. The safe
 * default assumes a screen is open, so an unwired build never cleans behind the reader's
 * back.
 */
fun interface OpenScreens {
    fun anyOpen(): Boolean

    companion object {
        /** Nothing is reading; tests and a closed-app job pass a real check. */
        val None: OpenScreens = OpenScreens { false }

        /** The default until the app supplies the real check. */
        val AssumeOpen: OpenScreens = OpenScreens { true }
    }
}

/**
 * Moves the recipe generation before a reset or a cache clear. The catalog implements
 * this; a test can stand in for it and record the calls.
 */
interface GenerationControl {
    /** Raises every pipeline and returns the largest generation now in use. */
    suspend fun raise(): Long

    /** Sets every pipeline to [value], after a reset rebuilt the recipe rows. */
    suspend fun set(value: Long): Long

    companion object {
        val None: GenerationControl = object : GenerationControl {
            override suspend fun raise(): Long = 0L

            override suspend fun set(value: Long): Long = value
        }
    }
}

/**
 * The app work a reset performs beside the store: browser storage, alerts, background work
 * and the widget. The app supplies the real calls; the defaults leave a test unaffected.
 */
interface ResetHooks {
    suspend fun clearBrowserStorage() = Unit

    suspend fun cancelBackgroundWork() = Unit

    suspend fun refreshWidget() = Unit

    companion object {
        val None: ResetHooks = object : ResetHooks {}
    }
}

/** Clears the stored preferences, which returns the app to the language choice. */
fun interface SettingsReset {
    suspend fun reset()

    companion object {
        val None: SettingsReset = SettingsReset {}
    }
}

/** Drops every stored bundle and returns to the one packaged in the app. */
fun interface CatalogReset {
    suspend fun reset()

    companion object {
        val None: CatalogReset = CatalogReset {}
    }
}

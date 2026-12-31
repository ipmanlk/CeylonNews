package xyz.navinda.ceylonnews.data.store

import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Coordinates work that writes the store. A refresh, a walk, a download and a prefetch
 * share the store and may run beside each other, while cleanup, a cache clear, a reset
 * and a restore take it alone. Shared work waits only while an exclusive block is
 * actually running, and release never suspends, so a cancelled holder or waiter can
 * never leave the store locked.
 */
object StoreWork {
    private data class State(val shares: Int = 0, val exclusiveHeld: Boolean = false)

    private val lock = Any()
    private val state = MutableStateFlow(State())
    private val epochValue = AtomicLong(0)

    private val exclusiveKey = object : CoroutineContext.Key<ExclusiveHold> {}

    private class ExclusiveHold : AbstractCoroutineContextElement(exclusiveKey)

    suspend fun <T> shared(block: suspend () -> T): T {
        // Work started inside an exclusive block is already alone; taking another
        // share would wait behind the exclusive hold forever.
        if (currentCoroutineContext()[exclusiveKey] != null) return block()
        while (!takeShare()) state.first { !it.exclusiveHeld }
        try {
            return block()
        } finally {
            giveShareBack()
        }
    }

    /** Changes when a reset invalidates work that was already running. */
    val epoch: Long get() = epochValue.get()

    /** Marks running work stale, so it stops before starting another store step. */
    fun beginReset() {
        epochValue.incrementAndGet()
    }

    suspend fun <T> exclusive(block: suspend () -> T): T {
        if (currentCoroutineContext()[exclusiveKey] != null) return block()
        while (!takeExclusive()) state.first { it.shares == 0 && !it.exclusiveHeld }
        try {
            return withContext(ExclusiveHold()) { block() }
        } finally {
            giveExclusiveBack()
        }
    }

    /** Takes a share unless an exclusive block is running. Plain lock; never suspends. */
    private fun takeShare(): Boolean = synchronized(lock) {
        val current = state.value
        if (current.exclusiveHeld) return false
        state.value = current.copy(shares = current.shares + 1)
        true
    }

    /** Gives the share back under the plain lock, so cancellation cannot strand it. */
    private fun giveShareBack() {
        synchronized(lock) {
            val current = state.value
            state.value = current.copy(shares = (current.shares - 1).coerceAtLeast(0))
        }
    }

    /** Takes the store alone when nothing else holds a share. Plain lock; never suspends. */
    private fun takeExclusive(): Boolean = synchronized(lock) {
        val current = state.value
        if (current.exclusiveHeld || current.shares > 0) return false
        state.value = current.copy(exclusiveHeld = true)
        true
    }

    private fun giveExclusiveBack() {
        synchronized(lock) { state.value = state.value.copy(exclusiveHeld = false) }
    }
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

    /** Enqueues the background work again once the store is clean. */
    suspend fun restartBackgroundWork() = Unit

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

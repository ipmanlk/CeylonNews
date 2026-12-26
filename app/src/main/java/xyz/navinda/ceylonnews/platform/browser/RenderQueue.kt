package xyz.navinda.ceylonnews.platform.browser

import xyz.navinda.ceylonnews.ingest.engine.Lane

/**
 * Orders waiting renders by lane priority and keeps at most one active render.
 * A higher-priority entry starts after the active one finishes.
 */
internal class RenderQueue<T> {
    class Entry<T> internal constructor(val lane: Lane, val sequence: Long, val value: T)

    private var nextSequence = 0L
    private var active: Entry<T>? = null
    private val waiting = mutableListOf<Entry<T>>()

    fun add(lane: Lane, value: T): Entry<T> {
        val entry = Entry(lane, nextSequence++, value)
        waiting += entry
        return entry
    }

    fun active(): Entry<T>? = active

    /** Marks the highest-priority waiting entry active, or gives none while one runs. */
    fun next(): Entry<T>? {
        if (active != null) return null
        val best = waiting.minWithOrNull(
            compareBy<Entry<T>> { it.lane.ordinal }.thenBy { it.sequence }
        ) ?: return null
        waiting.remove(best)
        active = best
        return best
    }

    /** Removes an entry. True means it was the active one. */
    fun remove(entry: Entry<T>): Boolean {
        if (active === entry) {
            active = null
            return true
        }
        waiting.remove(entry)
        return false
    }

    fun finish(entry: Entry<T>) {
        if (active === entry) active = null
    }

    /** Removes every waiting entry and returns them in queue order. */
    fun takeWaiting(): List<Entry<T>> {
        val taken = waiting.sortedWith(
            compareBy<Entry<T>> { it.lane.ordinal }.thenBy { it.sequence }
        )
        waiting.clear()
        return taken
    }

    fun isEmpty(): Boolean = active == null && waiting.isEmpty()
}

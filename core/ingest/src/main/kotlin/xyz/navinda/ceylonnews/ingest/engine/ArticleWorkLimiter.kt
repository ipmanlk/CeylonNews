package xyz.navinda.ceylonnews.ingest.engine

import java.util.concurrent.Semaphore
import kotlinx.coroutines.delay

/** Limits how many articles are cleaned and converted at once. */
class ArticleWorkLimiter(permits: Int = 2) {
    private val semaphore = Semaphore(permits)

    init {
        require(permits > 0) { "permits must be positive" }
    }

    fun <T> withPermit(block: () -> T): T {
        semaphore.acquire()
        try {
            return block()
        } finally {
            semaphore.release()
        }
    }

    suspend fun <T> withPermitSuspend(block: () -> T): T {
        while (!semaphore.tryAcquire()) {
            delay(1)
        }
        try {
            return block()
        } finally {
            semaphore.release()
        }
    }

    companion object {
        val shared = ArticleWorkLimiter(2)
    }
}

/** Cooperative stopping point for the per-article processing limit. */
internal class ArticleTimeout : RuntimeException()

internal class ArticleDeadline(limitNanos: Long, private val nanoTime: () -> Long) {
    private val limit = limitNanos.coerceAtLeast(0)
    private var spent = 0L
    private var runningSince: Long? = null

    fun resume() {
        if (runningSince == null) runningSince = nanoTime()
    }

    fun pause() {
        val start = runningSince ?: return
        spent += (nanoTime() - start).coerceAtLeast(0)
        runningSince = null
    }

    fun tick() {
        if (elapsed() >= limit) throw ArticleTimeout()
    }

    private fun elapsed(): Long {
        val running = runningSince?.let { (nanoTime() - it).coerceAtLeast(0) } ?: 0L
        return spent + running
    }
}

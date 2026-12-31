package xyz.navinda.ceylonnews.data.store

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Shared store work runs beside itself; exclusive work waits and never overlaps it. */
class StoreWorkTest {
    @Test
    fun `shared work runs beside other shared work`() = runBlocking {
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val one = launch(Dispatchers.Default) {
            StoreWork.shared {
                first.complete(Unit)
                release.await()
            }
        }
        val two = launch(Dispatchers.Default) {
            StoreWork.shared {
                second.complete(Unit)
                release.await()
            }
        }

        withTimeout(STEP_TIMEOUT_MILLIS) {
            first.await()
            second.await()
        }
        release.complete(Unit)
        withTimeout(STEP_TIMEOUT_MILLIS) { listOf(one, two).joinAll() }
    }

    @Test
    fun `beginning a reset changes the epoch`() {
        val before = StoreWork.epoch
        StoreWork.beginReset()
        assertTrue(StoreWork.epoch > before)
    }

    @Test
    fun `exclusive work waits for shared work while a later shared call gets in`() =
        runBlocking {
            val holderIn = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val holder = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                StoreWork.shared {
                    holderIn.complete(Unit)
                    release.await()
                }
            }
            withTimeout(STEP_TIMEOUT_MILLIS) { holderIn.await() }

            val exclusiveIn = CompletableDeferred<Unit>()
            val exclusive = launch(
                Dispatchers.Default,
                start = CoroutineStart.UNDISPATCHED
            ) {
                StoreWork.exclusive { exclusiveIn.complete(Unit) }
            }
            assertFalse(exclusiveIn.isCompleted)

            // A waiting exclusive block does not hold the store, so this must not wait.
            withTimeout(STEP_TIMEOUT_MILLIS) { StoreWork.shared { } }
            assertFalse(exclusiveIn.isCompleted)

            release.complete(Unit)
            withTimeout(STEP_TIMEOUT_MILLIS) { exclusiveIn.await() }
            withTimeout(STEP_TIMEOUT_MILLIS) { listOf(holder, exclusive).joinAll() }
        }

    @Test
    fun `shared work called inside exclusive work does not deadlock`() = runBlocking {
        withTimeout(STEP_TIMEOUT_MILLIS) {
            StoreWork.exclusive { StoreWork.shared { } }
        }
    }

    @Test
    fun `a cancelled holder gives the store back to the work waiting on it`() = runBlocking {
        withTimeout(WHOLE_TIMEOUT_MILLIS) {
            repeat(ITERATIONS) {
                cancelledHolderReleasesWaiters(holderIsShared = true)
                cancelledHolderReleasesWaiters(holderIsShared = false)
            }
        }
    }

    @Test
    fun `a cancelled waiter does not block the work queued behind it`() = runBlocking {
        withTimeout(WHOLE_TIMEOUT_MILLIS) {
            repeat(ITERATIONS) {
                cancelledWaitersDoNotBlock(holderIsShared = true)
                cancelledWaitersDoNotBlock(holderIsShared = false)
            }
        }
    }

    @Test
    fun `exclusive work never overlaps shared work`() = runBlocking {
        val sharesNow = AtomicInteger()
        val exclusiveNow = AtomicInteger()
        val workers = (0 until 64).map { worker ->
            launch(Dispatchers.Default) {
                repeat(8) { step ->
                    if ((worker + step) % 3 == 0) {
                        StoreWork.exclusive {
                            assertEquals(0, sharesNow.get())
                            assertEquals(0, exclusiveNow.getAndIncrement())
                            yield()
                            exclusiveNow.decrementAndGet()
                        }
                    } else {
                        StoreWork.shared {
                            assertEquals(0, exclusiveNow.get())
                            sharesNow.incrementAndGet()
                            yield()
                            sharesNow.decrementAndGet()
                        }
                    }
                }
            }
        }

        withTimeout(WHOLE_TIMEOUT_MILLIS) { workers.joinAll() }
        assertEquals(0, sharesNow.get())
        assertEquals(0, exclusiveNow.get())
    }

    /** A holder that is cancelled while held lets its queued work of the other kind run. */
    private suspend fun CoroutineScope.cancelledHolderReleasesWaiters(holderIsShared: Boolean) {
        val holderIn = CompletableDeferred<Unit>()
        val holder = launch(Dispatchers.Default) {
            hold(holderIsShared) {
                holderIn.complete(Unit)
                awaitCancellation()
            }
        }
        withTimeout(STEP_TIMEOUT_MILLIS) { holderIn.await() }

        val finished = AtomicInteger()
        val waiters = (0 until WAITERS).map {
            launch(Dispatchers.Default) {
                hold(!holderIsShared) { finished.incrementAndGet() }
            }
        }
        holder.cancelAndJoin()
        withTimeout(STEP_TIMEOUT_MILLIS) { waiters.joinAll() }
        assertEquals(WAITERS, finished.get())
    }

    /** Waiters cancelled before the holder lets go never hold the store or block later work. */
    private suspend fun CoroutineScope.cancelledWaitersDoNotBlock(holderIsShared: Boolean) {
        val holderIn = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val holder = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            hold(holderIsShared) {
                holderIn.complete(Unit)
                release.await()
            }
        }
        withTimeout(STEP_TIMEOUT_MILLIS) { holderIn.await() }

        val finished = AtomicInteger()
        val waiters = (0 until WAITERS).map {
            launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                hold(!holderIsShared) { finished.incrementAndGet() }
            }
        }
        waiters.take(WAITERS / 2).forEach { it.cancelAndJoin() }
        release.complete(Unit)
        withTimeout(STEP_TIMEOUT_MILLIS) { holder.join() }
        withTimeout(STEP_TIMEOUT_MILLIS) { waiters.drop(WAITERS / 2).joinAll() }
        assertEquals(WAITERS / 2, finished.get())

        withTimeout(STEP_TIMEOUT_MILLIS) { StoreWork.shared { } }
        withTimeout(STEP_TIMEOUT_MILLIS) { StoreWork.exclusive { } }
    }

    private suspend fun hold(shared: Boolean, block: suspend () -> Unit) {
        if (shared) StoreWork.shared(block) else StoreWork.exclusive(block)
    }

    private companion object {
        const val ITERATIONS = 200
        const val WAITERS = 4
        const val STEP_TIMEOUT_MILLIS = 5_000L
        const val WHOLE_TIMEOUT_MILLIS = 60_000L
    }
}

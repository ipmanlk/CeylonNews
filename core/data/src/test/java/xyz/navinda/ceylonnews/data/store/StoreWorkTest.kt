package xyz.navinda.ceylonnews.data.store

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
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
    fun `nested shared work runs without a special hold`() = runBlocking {
        withTimeout(STEP_TIMEOUT_MILLIS) {
            StoreWork.shared { StoreWork.shared { } }
        }
    }

    @Test
    fun `a cancelled shared holder gives the store back`() = runBlocking {
        withTimeout(WHOLE_TIMEOUT_MILLIS) {
            repeat(ITERATIONS) {
                val holderIn = CompletableDeferred<Unit>()
                val holder = launch(Dispatchers.Default) {
                    StoreWork.shared {
                        holderIn.complete(Unit)
                        awaitCancellation()
                    }
                }
                withTimeout(STEP_TIMEOUT_MILLIS) { holderIn.await() }

                val finished = AtomicInteger()
                val waiters = (0 until WAITERS).map {
                    launch(Dispatchers.Default) {
                        StoreWork.exclusive { finished.incrementAndGet() }
                    }
                }
                holder.cancelAndJoin()
                withTimeout(STEP_TIMEOUT_MILLIS) { waiters.joinAll() }
                assertEquals(WAITERS, finished.get())
            }
        }
    }

    @Test
    fun `a cancelled exclusive holder gives the store back`() = runBlocking {
        withTimeout(WHOLE_TIMEOUT_MILLIS) {
            repeat(ITERATIONS) {
                val holderIn = CompletableDeferred<Unit>()
                val holder = launch(Dispatchers.Default) {
                    StoreWork.exclusive {
                        holderIn.complete(Unit)
                        awaitCancellation()
                    }
                }
                withTimeout(STEP_TIMEOUT_MILLIS) { holderIn.await() }

                val finished = AtomicInteger()
                val waiters = (0 until WAITERS).map {
                    launch(Dispatchers.Default) {
                        StoreWork.shared { finished.incrementAndGet() }
                    }
                }
                holder.cancelAndJoin()
                withTimeout(STEP_TIMEOUT_MILLIS) { waiters.joinAll() }
                assertEquals(WAITERS, finished.get())
            }
        }
    }

    @Test
    fun `a cancelled shared waiter does not block the store`() = runBlocking {
        withTimeout(WHOLE_TIMEOUT_MILLIS) {
            repeat(ITERATIONS) {
                val holderIn = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                val holder = launch(
                    Dispatchers.Default,
                    start = CoroutineStart.UNDISPATCHED
                ) {
                    StoreWork.exclusive {
                        holderIn.complete(Unit)
                        release.await()
                    }
                }
                withTimeout(STEP_TIMEOUT_MILLIS) { holderIn.await() }

                val waiters = (0 until WAITERS).map {
                    launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                        StoreWork.shared { }
                    }
                }
                waiters.take(WAITERS / 2).forEach { it.cancelAndJoin() }
                release.complete(Unit)
                withTimeout(STEP_TIMEOUT_MILLIS) { holder.join() }
                withTimeout(STEP_TIMEOUT_MILLIS) {
                    waiters.drop(WAITERS / 2).joinAll()
                }

                withTimeout(STEP_TIMEOUT_MILLIS) { StoreWork.shared { } }
                withTimeout(STEP_TIMEOUT_MILLIS) { StoreWork.exclusive { } }
            }
        }
    }

    @Test
    fun `a cancelled exclusive waiter does not block the store`() = runBlocking {
        withTimeout(WHOLE_TIMEOUT_MILLIS) {
            repeat(ITERATIONS) {
                val holderIn = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                val holder = launch(
                    Dispatchers.Default,
                    start = CoroutineStart.UNDISPATCHED
                ) {
                    StoreWork.shared {
                        holderIn.complete(Unit)
                        release.await()
                    }
                }
                withTimeout(STEP_TIMEOUT_MILLIS) { holderIn.await() }

                val finished = AtomicInteger()
                val waiters = (0 until WAITERS).map {
                    launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                        StoreWork.exclusive { finished.incrementAndGet() }
                    }
                }
                waiters.take(WAITERS / 2).forEach { it.cancelAndJoin() }
                release.complete(Unit)
                withTimeout(STEP_TIMEOUT_MILLIS) { holder.join() }
                withTimeout(STEP_TIMEOUT_MILLIS) {
                    waiters.drop(WAITERS / 2).joinAll()
                }
                assertEquals(WAITERS / 2, finished.get())

                withTimeout(STEP_TIMEOUT_MILLIS) { StoreWork.shared { } }
                withTimeout(STEP_TIMEOUT_MILLIS) { StoreWork.exclusive { } }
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

    private companion object {
        const val ITERATIONS = 200
        const val WAITERS = 4
        const val STEP_TIMEOUT_MILLIS = 5_000L
        const val WHOLE_TIMEOUT_MILLIS = 60_000L
    }
}

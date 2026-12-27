package xyz.navinda.ceylonnews.ingest.net

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.Lane

class RequestSchedulerTest {
    private fun scheduler(clock: MutableClock, wait: RecordingWait) =
        RequestScheduler(nowMillis = { clock.millis() }, wait = { wait.wait(it) })

    @Test
    fun `each lane waits its own minimum host gap`() {
        val gaps = mapOf(
            Lane.TAP to 500L,
            Lane.SCROLL to 1_000L,
            Lane.REFRESH to 2_000L,
            Lane.BACKGROUND to 5_000L
        )
        gaps.forEach { (lane, expected) ->
            val clock = MutableClock(0L)
            val wait = RecordingWait(clock)
            val scheduler = scheduler(clock, wait)
            runBlocking {
                scheduler.withPermit(HostScope.of("localhost", "s1"), Lane.TAP) {}
                scheduler.withPermit(HostScope.of("localhost", "s1"), lane) {}
            }
            assertEquals("gap for $lane", expected, wait.waits.last())
        }
    }

    @Test
    fun `crawl delay applies and one tap may go ahead once`() = runBlocking {
        val clock = MutableClock(0L)
        val wait = RecordingWait(clock)
        val scheduler = scheduler(clock, wait)
        val scope = HostScope.of("localhost", "s1")

        scheduler.withPermit(scope, Lane.TAP) {}
        scheduler.withPermit(scope, Lane.TAP, extraDelayMillis = 10_000L) {}
        scheduler.withPermit(scope, Lane.TAP, extraDelayMillis = 10_000L) {}

        assertEquals(listOf(500L, 10_000L), wait.waits)
    }

    @Test
    fun `crawl delay still applies longer to other lanes`() = runBlocking {
        val clock = MutableClock(0L)
        val wait = RecordingWait(clock)
        val scheduler = scheduler(clock, wait)
        val scope = HostScope.of("localhost", "s1")

        scheduler.withPermit(scope, Lane.REFRESH) {}
        scheduler.withPermit(scope, Lane.REFRESH, extraDelayMillis = 10_000L) {}

        assertEquals(10_000L, wait.waits.last())
    }

    @Test
    fun `four run at once, three lower lanes, with one slot kept for foreground`() = runBlocking {
        val clock = MutableClock(0L)
        val wait = RecordingWait(clock)
        val scheduler = scheduler(clock, wait)
        val gates = List(6) { CompletableDeferred<Unit>() }
        val started = List(6) { CompletableDeferred<Unit>() }
        val jobs = mutableListOf<kotlinx.coroutines.Job>()

        fun start(index: Int, lane: Lane, host: String) {
            jobs += launch {
                scheduler.withPermit(HostScope.of(host, "s1"), lane) {
                    started[index].complete(Unit)
                    gates[index].await()
                }
            }
        }

        start(0, Lane.BACKGROUND, "h0")
        start(1, Lane.BACKGROUND, "h1")
        start(2, Lane.BACKGROUND, "h2")
        repeat(5) { yield() }
        assertTrue(started[0].isCompleted)
        assertTrue(started[1].isCompleted)
        assertTrue(started[2].isCompleted)

        start(3, Lane.BACKGROUND, "h3")
        repeat(5) { yield() }
        assertFalse(started[3].isCompleted)

        start(4, Lane.TAP, "h4")
        repeat(5) { yield() }
        assertTrue(started[4].isCompleted)
        assertFalse(started[3].isCompleted)

        start(5, Lane.TAP, "h5")
        repeat(5) { yield() }
        assertFalse(started[5].isCompleted)

        gates.forEach { it.complete(Unit) }
        jobs.forEach { it.join() }
    }

    @Test
    fun `two requests per host scope and sources keep separate host limits`() = runBlocking {
        val clock = MutableClock(0L)
        val wait = RecordingWait(clock)
        val scheduler = scheduler(clock, wait)
        val gates = List(5) { CompletableDeferred<Unit>() }
        val started = List(5) { CompletableDeferred<Unit>() }
        val jobs = mutableListOf<kotlinx.coroutines.Job>()

        fun start(index: Int, source: String) {
            jobs += launch {
                scheduler.withPermit(HostScope.of("shared.example", source), Lane.TAP) {
                    started[index].complete(Unit)
                    gates[index].await()
                }
            }
        }

        start(0, "one")
        start(1, "one")
        repeat(5) { yield() }
        start(2, "one")
        repeat(5) { yield() }
        assertTrue(started[0].isCompleted)
        assertTrue(started[1].isCompleted)
        assertFalse(started[2].isCompleted)

        start(3, "two")
        start(4, "two")
        repeat(5) { yield() }
        assertTrue(started[3].isCompleted)
        assertTrue(started[4].isCompleted)
        assertFalse(started[2].isCompleted)

        gates.forEach { it.complete(Unit) }
        jobs.forEach { it.join() }
    }

    @Test
    fun `a waiting tap starts before a waiting background when a slot frees`() = runBlocking {
        val clock = MutableClock(0L)
        val wait = RecordingWait(clock)
        val scheduler = scheduler(clock, wait)
        val activeGates = List(4) { CompletableDeferred<Unit>() }
        val activeStarted = List(4) { CompletableDeferred<Unit>() }
        val jobs = mutableListOf<kotlinx.coroutines.Job>()
        val backgroundStarted = CompletableDeferred<Unit>()
        val tapStarted = CompletableDeferred<Unit>()
        val backgroundGate = CompletableDeferred<Unit>()
        val tapGate = CompletableDeferred<Unit>()

        activeStarted.forEachIndexed { index, started ->
            jobs += launch {
                scheduler.withPermit(HostScope.of("busy$index", "s1"), Lane.TAP) {
                    started.complete(Unit)
                    activeGates[index].await()
                }
            }
        }
        repeat(8) { yield() }
        assertTrue(activeStarted.all { it.isCompleted })

        jobs += launch {
            scheduler.withPermit(HostScope.of("background", "s1"), Lane.BACKGROUND) {
                backgroundStarted.complete(Unit)
                backgroundGate.await()
            }
        }
        repeat(5) { yield() }
        jobs += launch {
            scheduler.withPermit(HostScope.of("tap", "s1"), Lane.TAP) {
                tapStarted.complete(Unit)
                tapGate.await()
            }
        }
        repeat(5) { yield() }
        assertFalse(backgroundStarted.isCompleted)
        assertFalse(tapStarted.isCompleted)

        activeGates[0].complete(Unit)
        repeat(8) { yield() }
        assertTrue(tapStarted.isCompleted)
        assertFalse(backgroundStarted.isCompleted)

        activeGates[1].complete(Unit)
        repeat(8) { yield() }
        assertTrue(backgroundStarted.isCompleted)

        tapGate.complete(Unit)
        backgroundGate.complete(Unit)
        activeGates.drop(2).forEach { it.complete(Unit) }
        jobs.forEach { it.join() }
    }

    @Test
    fun `cancellation during release does not leak a permit`() = runBlocking {
        val releaseLock = CountDownLatch(1)
        val enteringLock = CountDownLatch(1)
        val blockNextNow = AtomicBoolean(false)
        val scheduler = RequestScheduler(
            globalLimit = 2,
            perHostLimit = 2,
            nowMillis = {
                if (blockNextNow.compareAndSet(true, false)) {
                    enteringLock.countDown()
                    releaseLock.await(5, TimeUnit.SECONDS)
                }
                0L
            }
        )
        val aStarted = CompletableDeferred<Unit>()
        val aBody = CompletableDeferred<Unit>()
        val aJob = launch(Dispatchers.Default) {
            scheduler.withPermit(HostScope.of("a", "s"), Lane.TAP) {
                aStarted.complete(Unit)
                aBody.await()
            }
        }
        aStarted.await()
        blockNextNow.set(true)
        val bStarted = CompletableDeferred<Unit>()
        val bGate = CompletableDeferred<Unit>()
        val bJob = launch(Dispatchers.Default) {
            scheduler.withPermit(HostScope.of("b", "s"), Lane.TAP) {
                bStarted.complete(Unit)
                bGate.await()
            }
        }
        var cJob: kotlinx.coroutines.Job? = null
        val cGate = CompletableDeferred<Unit>()
        try {
            assertTrue(enteringLock.await(5, TimeUnit.SECONDS))
            aJob.cancel()
            withContext(Dispatchers.Default) {
                repeat(100) { yield() }
            }
            releaseLock.countDown()
            val granted = withTimeoutOrNull(2_000) { bStarted.await() } != null
            assertTrue("second permit should be granted", granted)
            withContext(Dispatchers.Default) {
                repeat(100) { yield() }
            }
            val cStarted = CompletableDeferred<Unit>()
            cJob = launch(Dispatchers.Default) {
                scheduler.withPermit(HostScope.of("c", "s"), Lane.TAP) {
                    cStarted.complete(Unit)
                    cGate.await()
                }
            }
            val thirdGranted = withTimeoutOrNull(2_000) { cStarted.await() } != null
            assertTrue("cancelled permit was not released", thirdGranted)
        } finally {
            releaseLock.countDown()
            aJob.cancelAndJoin()
            bGate.complete(Unit)
            bJob.cancelAndJoin()
            cGate.complete(Unit)
            cJob?.cancelAndJoin()
        }
    }

    @Test
    fun `host delay blocks lower lanes on that host only`() = runBlocking {
        val clock = MutableClock(0L)
        val never = CompletableDeferred<Unit>()
        val scheduler = RequestScheduler(
            nowMillis = { clock.millis() },
            wait = { never.await() }
        )
        val slow = HostScope.of("slow.example", "s1")
        scheduler.withPermit(slow, Lane.TAP) {}

        val highStarted = CompletableDeferred<Unit>()
        val highGate = CompletableDeferred<Unit>()
        val highJob = launch {
            scheduler.withPermit(slow, Lane.TAP, extraDelayMillis = 30_000L) {
                highStarted.complete(Unit)
                highGate.await()
            }
        }
        val otherStarted = CompletableDeferred<Unit>()
        val otherGate = CompletableDeferred<Unit>()
        val otherJob = launch {
            scheduler.withPermit(HostScope.of("fast.example", "s1"), Lane.REFRESH) {
                otherStarted.complete(Unit)
                otherGate.await()
            }
        }
        val sameStarted = CompletableDeferred<Unit>()
        val sameGate = CompletableDeferred<Unit>()
        val sameJob = launch {
            scheduler.withPermit(slow, Lane.REFRESH) {
                sameStarted.complete(Unit)
                sameGate.await()
            }
        }
        try {
            repeat(10) { yield() }
            assertFalse(highStarted.isCompleted)
            assertTrue("another host should not wait", otherStarted.isCompleted)
            assertFalse("same host lower lane should wait", sameStarted.isCompleted)
        } finally {
            highJob.cancelAndJoin()
            sameJob.cancelAndJoin()
            otherGate.complete(Unit)
            otherJob.cancelAndJoin()
            highGate.cancel()
            sameGate.cancel()
        }
    }

    @Test
    fun `tap bypass returns after the full host delay`() = runBlocking {
        val clock = MutableClock(0L)
        val wait = RecordingWait(clock)
        val scheduler = scheduler(clock, wait)
        val scope = HostScope.of("localhost", "s1")

        scheduler.withPermit(scope, Lane.TAP) {}
        scheduler.withPermit(scope, Lane.TAP, extraDelayMillis = 10_000L) {}
        scheduler.withPermit(scope, Lane.TAP, extraDelayMillis = 10_000L) {}
        scheduler.withPermit(scope, Lane.TAP, extraDelayMillis = 10_000L) {}

        assertEquals(listOf(500L, 10_000L, 500L), wait.waits)
    }

    @Test
    fun `requests raised while running give their lower slot back`() = runBlocking {
        val clock = MutableClock(0L)
        val scheduler = scheduler(clock, RecordingWait(clock))
        repeat(4) { index ->
            val request = RequestScheduler.LaneRequest(Lane.REFRESH)
            scheduler.withPermit(HostScope.of("host-$index", "s$index"), request) {
                scheduler.raiseLane(request, Lane.SCROLL)
            }
        }

        val ran = withTimeoutOrNull(2_000L) {
            scheduler.withPermit(HostScope.of("next", "next"), Lane.REFRESH) { true }
        }

        assertEquals(true, ran)
    }
}

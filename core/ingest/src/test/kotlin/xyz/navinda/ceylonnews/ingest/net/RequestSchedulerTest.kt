package xyz.navinda.ceylonnews.ingest.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
}

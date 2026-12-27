package xyz.navinda.ceylonnews.platform.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.Lane

class RenderQueueTest {
    @Test
    fun `a waiting tap starts before waiting refresh work`() {
        val queue = RenderQueue<String>()
        queue.add(Lane.REFRESH, "refresh-one")
        val tap = queue.add(Lane.TAP, "tap")
        queue.add(Lane.SCROLL, "scroll")

        val started = queue.next()

        assertSame(tap, started)
        assertSame(tap, queue.active())
        assertNull(queue.next())
    }

    @Test
    fun `work in the same lane keeps its arrival order`() {
        val queue = RenderQueue<String>()
        val first = queue.add(Lane.REFRESH, "first")
        val second = queue.add(Lane.REFRESH, "second")
        val third = queue.add(Lane.REFRESH, "third")

        assertSame(first, queue.next())
        queue.finish(first)
        assertSame(second, queue.next())
        queue.finish(second)
        assertSame(third, queue.next())
        queue.finish(third)
        assertTrue(queue.isEmpty())
    }

    @Test
    fun `a higher priority entry goes next after the active render finishes`() {
        val queue = RenderQueue<String>()
        val active = queue.add(Lane.REFRESH, "active")
        assertSame(active, queue.next())
        queue.add(Lane.BACKGROUND, "background")
        val tap = queue.add(Lane.TAP, "tap")
        queue.add(Lane.SCROLL, "scroll")

        assertNull(queue.next())
        queue.finish(active)

        assertSame(tap, queue.next())
        queue.finish(tap)
        assertEquals("scroll", queue.next()?.value)
    }

    @Test
    fun `removing waiting work leaves the active entry alone`() {
        val queue = RenderQueue<String>()
        val active = queue.add(Lane.TAP, "active")
        queue.next()
        val waiting = queue.add(Lane.REFRESH, "waiting")

        assertFalse(queue.remove(waiting))
        assertSame(active, queue.active())
        assertNull(queue.next())
        assertTrue(queue.remove(active))
        assertTrue(queue.isEmpty())
    }

    @Test
    fun `taking waiting work returns priority order and clears the wait list`() {
        val queue = RenderQueue<String>()
        val active = queue.add(Lane.TAP, "active")
        queue.next()
        queue.add(Lane.BACKGROUND, "background")
        queue.add(Lane.REFRESH, "refresh")
        queue.add(Lane.TAP, "tap-again")
        queue.add(Lane.REFRESH, "refresh-later")

        val taken = queue.takeWaiting().map { it.value }

        assertEquals(listOf("tap-again", "refresh", "refresh-later", "background"), taken)
        assertSame(active, queue.active())
        assertNull(queue.next())
        queue.finish(active)
        assertTrue(queue.isEmpty())
    }
}

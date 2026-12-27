package xyz.navinda.ceylonnews.platform.browser

import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.RenderRequest
import xyz.navinda.ceylonnews.ingest.engine.RenderResult
import xyz.navinda.ceylonnews.ingest.net.BotChecks
import xyz.navinda.ceylonnews.ingest.recipe.Browser

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class WebViewPageRendererTest {
    private val loads = mutableListOf<String>()
    private val renderer = WebViewPageRenderer(
        BotChecks(),
        emptySet(),
        PageLoader { _, url -> loads += url },
        webViewVersion = { "140.0.0" }
    )

    private fun request(path: String, lane: Lane = Lane.TAP) =
        RenderRequest("https://news.lk/$path", Browser(), lane)

    private fun activity(): ComponentActivity =
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

    /** Runs the posted work: the storage clear, its settle delay and any queued handler tasks. */
    private fun idle() {
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
    }

    private fun assertRefused(result: RenderResult, detail: String) {
        assertEquals(
            RenderResult.Failed(FailureKind.NEEDS_FOREGROUND, detail = detail),
            result
        )
    }

    @Test
    fun `a page is refused at once when no activity is attached`() = runBlocking {
        assertRefused(renderer.render(request("a")), "needs_foreground")
        assertTrue(loads.isEmpty())
    }

    @Test
    fun `a page that is running ends as needs foreground when the app stops`() = runBlocking {
        val host = FrameLayout(activity())
        renderer.attach(activity(), host)
        val pending = async { renderer.render(request("a")) }
        yield()
        idle()
        assertEquals(listOf("https://news.lk/a"), loads)

        renderer.cancelForBackground()

        assertRefused(pending.await(), "activity_background")
    }

    @Test
    fun `a page running when its activity is recreated ends as needs foreground`() =
        runBlocking {
            val firstHost = FrameLayout(activity())
            renderer.attach(activity(), firstHost)
            val pending = async { renderer.render(request("a")) }
            yield()
            idle()
            assertEquals(1, loads.size)

            renderer.detach(firstHost)

            assertRefused(pending.await(), "activity_stopped")
            assertEquals(0, firstHost.childCount)

            val secondHost = FrameLayout(activity())
            renderer.attach(activity(), secondHost)
            val again = async { renderer.render(request("b")) }
            yield()
            idle()
            assertEquals(2, loads.size)
            assertEquals(1, secondHost.childCount)

            renderer.cancelForBackground()
            assertRefused(again.await(), "activity_background")
        }

    @Test
    fun `a waiting tap renders before waiting refresh work`() = runBlocking {
        renderer.attach(activity(), FrameLayout(activity()))
        val active = launch { renderer.render(request("active", Lane.REFRESH)) }
        yield()
        idle()
        val refresh = async { renderer.render(request("refresh", Lane.REFRESH)) }
        val tap = async { renderer.render(request("tap", Lane.TAP)) }
        yield()

        active.cancel()
        idle()

        assertEquals(
            listOf("https://news.lk/active", "https://news.lk/tap"),
            loads
        )
        renderer.cancelForBackground()
        assertRefused(refresh.await(), "activity_background")
        assertRefused(tap.await(), "activity_background")
    }

    private fun sourceRequest(path: String, sourceId: String) =
        RenderRequest("https://news.lk/$path", Browser(), Lane.TAP, sourceId)

    @Test
    fun `a refused render is counted as one failed render of its source`() = runBlocking {
        renderer.render(sourceRequest("a", "ada"))

        val counts = renderer.renderCounts().single()
        assertEquals("ada", counts.sourceId)
        assertEquals(1L, counts.renders)
        assertEquals(1L, counts.failures)
        assertTrue(counts.elapsedMillis >= 0)
    }

    @Test
    fun `a page ended by backgrounding is counted as a failed render`() = runBlocking {
        renderer.attach(activity(), FrameLayout(activity()))
        val pending = async { renderer.render(sourceRequest("a", "ada")) }
        yield()
        idle()

        renderer.cancelForBackground()
        assertRefused(pending.await(), "activity_background")

        val counts = renderer.renderCounts().single()
        assertEquals(1L, counts.renders)
        assertEquals(1L, counts.failures)
    }

    @Test
    fun `clearing counts also clears render totals`() = runBlocking {
        renderer.render(sourceRequest("a", "ada"))
        assertEquals(1, renderer.renderCounts().size)

        renderer.clearCounts()

        assertTrue(renderer.renderCounts().isEmpty())
    }

    @Test
    fun `no browser view is added until a page needs one`() {
        val host = FrameLayout(activity())
        renderer.attach(activity(), host)

        assertEquals(0, host.childCount)
        assertTrue(renderer.browserCounts().isEmpty())

        renderer.detach(host)
    }
}

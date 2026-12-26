package xyz.navinda.ceylonnews.platform.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.engine.RenderRequest
import xyz.navinda.ceylonnews.ingest.engine.RenderResult
import xyz.navinda.ceylonnews.ingest.recipe.Browser

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ForegroundPageRendererTest {
    private class RecordingRenderer : PageRenderer {
        val seen = mutableListOf<RenderRequest>()

        override suspend fun render(request: RenderRequest): RenderResult {
            seen += request
            return RenderResult.Data("text")
        }
    }

    private val request = RenderRequest("https://news.lk/story", Browser())

    @Test
    fun `a page is refused at once and nothing is prepared while no activity shows the browser`() =
        runBlocking {
            val next = RecordingRenderer()
            var prepared = 0
            val renderer =
                ForegroundPageRenderer(next, foreground = { false }, prepare = { prepared++ })

            val result = renderer.render(request)

            assertEquals(
                RenderResult.Failed(FailureKind.NEEDS_FOREGROUND, detail = "needs_foreground"),
                result
            )
            assertTrue(next.seen.isEmpty())
            assertEquals(0, prepared)
        }

    @Test
    fun `a page is prepared and then passed on while the app is in front`() = runBlocking {
        val next = RecordingRenderer()
        var prepared = 0
        val renderer = ForegroundPageRenderer(next, foreground = { true }, prepare = { prepared++ })

        val result = renderer.render(request)

        assertEquals(RenderResult.Data("text"), result)
        assertEquals(listOf(request), next.seen)
        assertEquals(1, prepared)
    }

    @Test
    fun `a changed catalog value is offered once and the same value is skipped`() {
        val applied = mutableListOf<String>()
        val tracker = ChangeTracker<String> { applied += it }
        val first = String(charArrayOf('a'))
        val second = String(charArrayOf('b'))

        tracker.offer(first)
        tracker.offer(first)
        tracker.offer(second)

        assertEquals(listOf("a", "b"), applied)
    }
}

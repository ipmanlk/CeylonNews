package xyz.navinda.ceylonnews.ingest.engine

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleImage

class ArticleGuardTest {
    private val support = ArticleTestSupport
    private val url = "https://example.lk/news/42/harbour"

    @Test
    fun `processing stops at the article time limit`() {
        var now = 0L
        val runner = support.runner(
            processingLimit = Duration.ofSeconds(2),
            nanoTime = {
                now += 1_000_000_000L
                now
            }
        )
        val raw = RawArticle(
            url = url,
            content = support.pageHtml(
                "<p>Residents inspected the new harbour gate before the evening ferry.</p>"
            ),
            kind = ArticleAs.PAGE
        )

        val result = runner.process(
            support.recipe(image = ArticleImage(from = emptyList())),
            raw
        )

        assertTrue(result is ArticleResult.Failed)
        val failure = result as ArticleResult.Failed
        assertEquals(FailureKind.TIMEOUT, failure.kind)
        assertEquals("processing_timeout", failure.detail)
        assertTrue(failure.tried.contains("page:processing_timeout"))
    }

    @Test
    fun `fetch stops at the article time limit`() = runTest {
        var now = 0L
        val page = support.pageHtml(
            "<p>Residents inspected the new harbour gate before the evening ferry.</p>"
        )
        val renderer = RecordingRenderer { RenderResult.Data(page, finalUrl = url) }
        val runner = support.runner(
            renderer = renderer,
            processingLimit = Duration.ofSeconds(2),
            nanoTime = {
                now += 1_000_000_000L
                now
            }
        )
        val recipe = support.recipe(image = ArticleImage(from = emptyList()))

        val fetched = runner.fetch(recipe, ArticleRef(url = url), Lane.TAP)

        assertEquals(FailureKind.TIMEOUT, fetched.failure)
        assertEquals("processing_timeout", fetched.detail)
        assertTrue(fetched.tried.contains("page:processing_timeout"))
        val processed = runner.process(recipe, fetched)
        assertTrue(processed is ArticleResult.Failed)
        assertEquals(FailureKind.TIMEOUT, (processed as ArticleResult.Failed).kind)
    }

    @Test
    fun `two articles run at once and a third waits for a permit`() {
        val limiter = ArticleWorkLimiter(2)
        val firstTwo = CountDownLatch(2)
        val release = CountDownLatch(1)
        val thirdStarted = CountDownLatch(1)
        val thirdDone = CountDownLatch(1)
        val thirdEntered = AtomicBoolean(false)
        val executor = Executors.newFixedThreadPool(3)
        try {
            repeat(2) {
                executor.submit {
                    limiter.withPermit {
                        firstTwo.countDown()
                        release.await(5, TimeUnit.SECONDS)
                    }
                }
            }
            assertTrue(firstTwo.await(5, TimeUnit.SECONDS))
            executor.submit {
                thirdStarted.countDown()
                limiter.withPermit {
                    thirdEntered.set(true)
                    thirdDone.countDown()
                }
            }
            assertTrue(thirdStarted.await(5, TimeUnit.SECONDS))
            assertFalse(thirdDone.await(100, TimeUnit.MILLISECONDS))
            assertFalse(thirdEntered.get())
            release.countDown()
            assertTrue(thirdDone.await(5, TimeUnit.SECONDS))
            assertTrue(thirdEntered.get())
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }
}

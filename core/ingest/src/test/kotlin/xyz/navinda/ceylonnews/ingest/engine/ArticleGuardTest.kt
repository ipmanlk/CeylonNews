package xyz.navinda.ceylonnews.ingest.engine

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

        val fetched = runner.fetch(recipe, "test-source", ArticleRef(url = url), Lane.TAP)

        assertEquals(FailureKind.TIMEOUT, fetched.failure)
        assertEquals("processing_timeout", fetched.detail)
        assertTrue(fetched.tried.contains("page:processing_timeout"))
        val processed = runner.process(recipe, fetched)
        assertTrue(processed is ArticleResult.Failed)
        assertEquals(FailureKind.TIMEOUT, (processed as ArticleResult.Failed).kind)
    }

    @Test
    fun `two articles run at once and a third waits for a permit`() = runBlocking {
        val limiter = ArticleWorkLimiter(2)
        val started = CountDownLatch(2)
        val release = CompletableDeferred<Unit>()
        val thirdStarted = CountDownLatch(1)
        val thirdDone = CompletableDeferred<Unit>()
        val thirdEntered = AtomicBoolean(false)
        val holding = List(2) {
            launch(Dispatchers.Default) {
                limiter.withPermit {
                    started.countDown()
                    release.await()
                }
            }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val third = launch(Dispatchers.Default) {
            thirdStarted.countDown()
            limiter.withPermit {
                thirdEntered.set(true)
                thirdDone.complete(Unit)
            }
        }
        assertTrue(thirdStarted.await(5, TimeUnit.SECONDS))
        assertNull(withTimeoutOrNull(100) { thirdDone.await() })
        assertFalse(thirdEntered.get())
        release.complete(Unit)
        withTimeout(5_000) { thirdDone.await() }
        assertTrue(thirdEntered.get())
        holding.forEach { it.join() }
        third.join()
    }

    @Test
    fun `article work runs on the default dispatcher`() = runBlocking {
        val name = ArticleWorkLimiter(1).withPermit { Thread.currentThread().name }

        assertTrue(name.startsWith("DefaultDispatcher-worker"))
    }

    @Test
    fun `processLimited waits for a permit while process stays pure`() = runBlocking {
        val limiter = ArticleWorkLimiter(1)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val holder = launch {
            limiter.withPermit {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()
        val recipe = support.recipe(image = ArticleImage(from = emptyList()))
        val raw = RawArticle(
            url = url,
            content = support.pageHtml(
                "<p>Residents inspected the new harbour gate before the evening ferry.</p>"
            ),
            kind = ArticleAs.PAGE
        )
        val runner = support.runner(limiter = limiter)

        val pure = runner.process(recipe, raw)
        assertTrue(pure is ArticleResult.Success)
        val limited = async { runner.processLimited(recipe, raw) }
        assertNull(withTimeoutOrNull(150) { limited.await() })
        release.complete(Unit)
        val done = withTimeout(5_000) { limited.await() }
        assertTrue(done is ArticleResult.Success)
        holder.join()
    }
}

package xyz.navinda.ceylonnews.sources.tools

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import okhttp3.Interceptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.net.FetchResult
import xyz.navinda.ceylonnews.ingest.net.RobotsDownloader

class RobotsCommandTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-26T06:00:00Z"), java.time.ZoneOffset.UTC)

    @Test
    fun `an allow all robots file passes and downloads once for one host`() {
        val sources = TestSources.withPublishers("newswire")
        val out = CapturedOutput()
        val downloader = CountingRobotsDownloader(FakeRobots("User-agent: *\nAllow: /\n", clock))

        val passed = runCommand(sources, out, downloader)

        assertTrue(out.text(), passed)
        assertTrue(out.text(), "PASS robots" in out.text())
        assertEquals(1, runBlocking { downloader.counts().values.sum() })
        assertTrue(out.text(), "1 request(s) for 1 host(s)" in out.text())
    }

    @Test
    fun `a disallowed address fails with its phase`() {
        val sources = TestSources.withPublishers("newswire")
        val out = CapturedOutput()
        val downloader = CountingRobotsDownloader(
            FakeRobots("User-agent: *\nDisallow: /wp-json/\n", clock)
        )

        val passed = runCommand(sources, out, downloader)

        assertFalse(passed)
        assertTrue(out.text(), "FAIL robots" in out.text())
        assertTrue(out.text(), "latest:" in out.text())
        assertTrue(out.text(), "disallowed by robots.txt" in out.text())
    }

    private fun runCommand(
        sources: File,
        out: CapturedOutput,
        downloader: RobotsDownloader
    ): Boolean {
        val corpus = Corpus(sources.resolve("corpus/index"), sources.resolve("corpus/pages"))
        corpus.writeExpected(
            "newswire/en",
            ExpectedPipeline(
                articles = listOf(ExpectedArticle(url = "https://www.newswire.lk/story/"))
            )
        )
        val command = RobotsCommand(
            catalog = PipelineCatalog(sources),
            corpus = corpus,
            out = out.stream,
            client = liveClient(Interceptor { chain -> chain.proceed(chain.request()) }),
            clock = clock,
            robotsDownloader = downloader
        )
        return runBlocking { command.run(listOf("newswire/en")) }
    }

    private class CapturedOutput {
        private val bytes = ByteArrayOutputStream()
        val stream = PrintStream(bytes, true, Charsets.UTF_8)

        fun text(): String = bytes.toString(Charsets.UTF_8)
    }

    private class FakeRobots(private val body: String, private val clock: Clock) :
        RobotsDownloader {
        override suspend fun download(url: String): FetchResult = FetchResult.Success(
            url = url,
            status = 200,
            headers = Headers.headersOf("Content-Type", "text/plain"),
            body = body.toByteArray(Charsets.UTF_8),
            fetchedAt = clock.instant()
        )
    }
}

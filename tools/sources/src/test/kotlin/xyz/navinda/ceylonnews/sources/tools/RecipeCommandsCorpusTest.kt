package xyz.navinda.ceylonnews.sources.tools

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeCommandsCorpusTest {
    @Test
    fun `saved pages replay, accept new results and report a changed answer`() {
        val sources = TestSources.withPublishers("newswire")
        val root = Files.createTempDirectory("source-corpus").toFile()
        val corpus = Corpus(root.resolve("index"), root.resolve("pages"))
        val catalog = PipelineCatalog(sources)

        val capture = runCommand { out ->
            CaptureCommand(
                catalog,
                corpus,
                out,
                client = fakeClient(FakeWordpressPublisher())
            ).run("newswire/en")
        }
        assertTrue(capture.second, capture.second.contains("saved"))
        val entry = checkNotNull(corpus.read("newswire/en")) { "no committed index after capture" }
        assertTrue(entry.pages.isNotEmpty())
        entry.pages.forEach { page ->
            assertTrue("saved page ${page.file}", corpus.pageFile(page).isFile)
            assertTrue(page.url.startsWith("https://"))
            assertTrue(page.sha256.length == 64)
            assertTrue(
                "headers ${page.headers}",
                page.headers.keys.all { it in CorpusFiles.STORED_HEADERS }
            )
        }
        assertTrue(entry.pages.any { page -> page.url.endsWith("/robots.txt") })
        assertTrue(entry.expected.lists.isEmpty())

        val accepted = runCommand { out ->
            TestCommand(catalog, corpus, out, workers = 1).run(
                listOf("newswire/en"),
                accept = true
            )
        }
        assertTrue(accepted.second, accepted.second.contains("PASS newswire/en"))
        assertTrue(accepted.second, accepted.second.contains("section digests"))
        val expected = checkNotNull(corpus.readExpected("newswire/en")) { "no expected file" }
        val index = checkNotNull(corpus.read("newswire/en")) { "no committed index after accept" }
        val summary = index.expected
        assertTrue(summary.lists.any { it.section == "latest:main" })
        assertTrue(summary.lists.any { it.section.startsWith("history:main:") })
        assertTrue(summary.articles.isNotEmpty())
        assertTrue(summary.articles.all { it.sha256.length == 64 })
        assertNull(digestMismatch(summary, expected))

        val committed = corpus.indexFile("newswire/en").readText(Charsets.UTF_8)
        assertTrue(committed, committed.contains("https://www.newswire.lk"))
        assertFalse(committed, committed.contains("Cabinet approves the new tax plan"))
        assertFalse(committed, committed.contains("Port city opens a second terminal"))

        val replayed = runCommand { out ->
            TestCommand(catalog, corpus, out, workers = 1).run(
                listOf("newswire/en"),
                accept = false
            )
        }
        assertTrue(replayed.second, replayed.second.contains("PASS newswire/en"))
        assertTrue(replayed.second, replayed.second.contains("matches"))

        val latest = entry.pages.first { page ->
            page.phase == "latest:main" && page.url.contains("/wp-json/wp/v2/posts?")
        }
        corpus.pageFile(latest).writeText(ONE_STORY, Charsets.UTF_8)

        val changed = runCommand { out ->
            TestCommand(catalog, corpus, out, workers = 1).run(
                listOf("newswire/en"),
                accept = false
            )
        }
        assertFalse(changed.second, changed.second.contains("PASS newswire/en"))
        assertTrue(changed.second, changed.second.contains("expected 2 entries, got 1"))
    }

    @Test
    fun `a corpus without its pages or expected results says what is missing`() {
        val sources = TestSources.withPublishers("newswire")
        val root = Files.createTempDirectory("source-corpus").toFile()
        val corpus = Corpus(root.resolve("index"), root.resolve("pages"))
        val catalog = PipelineCatalog(sources)
        runCommand { out ->
            CaptureCommand(
                catalog,
                corpus,
                out,
                client = fakeClient(FakeWordpressPublisher())
            ).run("newswire/en")
        }

        val missingExpected = runCommand { out ->
            TestCommand(catalog, corpus, out, workers = 1).run(
                listOf("newswire/en"),
                accept = false
            )
        }
        assertFalse(missingExpected.second, missingExpected.second.contains("PASS newswire/en"))
        assertTrue(
            missingExpected.second,
            missingExpected.second.contains("expected results are not beside the pages")
        )
        assertTrue(
            missingExpected.second,
            missingExpected.second.contains(corpus.expectedFile("newswire/en").absolutePath)
        )

        runCommand { out ->
            TestCommand(catalog, corpus, out, workers = 1).run(listOf("newswire/en"), accept = true)
        }
        val pages = corpus.pageDirectory("newswire/en")
        pages.walkBottomUp().forEach { it.delete() }
        corpus.expectedFile("newswire/en").delete()

        val missingPages = runCommand { out ->
            TestCommand(catalog, corpus, out, workers = 1).run(
                listOf("newswire/en"),
                accept = false
            )
        }
        assertFalse(missingPages.second, missingPages.second.contains("PASS newswire/en"))
        assertTrue(
            missingPages.second,
            missingPages.second.contains("saved pages are not on this machine")
        )
        assertTrue(missingPages.second, missingPages.second.contains("SOURCES_CORPUS"))
        assertTrue(missingPages.second, missingPages.second.contains(pages.absolutePath))
    }

    private fun runCommand(block: suspend (PrintStream) -> Boolean): Pair<Boolean, String> {
        val bytes = ByteArrayOutputStream()
        val out = PrintStream(bytes, true, StandardCharsets.UTF_8)
        val result = runBlocking { block(out) }
        out.flush()
        return result to bytes.toString(StandardCharsets.UTF_8)
    }

    private companion object {
        const val ONE_STORY = """
[{"id":101,"date_gmt":"2026-12-20T10:00:00","link":"https://www.newswire.lk/tax-plan/","title":{"rendered":"Cabinet approves the new tax plan"},"excerpt":{"rendered":"Reporters in Colombo filed this account."}}]
"""
    }
}

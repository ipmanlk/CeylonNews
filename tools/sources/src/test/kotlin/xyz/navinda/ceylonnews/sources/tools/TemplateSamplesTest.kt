package xyz.navinda.ceylonnews.sources.tools

import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs

/**
 * Hand-written answers in each shared template's shape. They carry invented stories, so
 * the template's list and article rules are checked without publisher pages.
 */
class TemplateSamplesTest {
    @Test
    fun `wordpress sample lists stories and reads one article`() = runBlocking {
        val (pipeline, engine) = sampleEngine(
            "newswire",
            Samples { path ->
                when {
                    path == "/wp-json/wp/v2/posts" ->
                        Answer(sample("wordpress-posts.json"), JSON)

                    path.startsWith("/wp-json/wp/v2/posts/") ->
                        Answer(sample("wordpress-post.json"), JSON)

                    else -> null
                }
            }
        )

        val page = readable(engine.list.latest(pipeline.recipe, "newswire"))
        assertEquals(2, page.items.size)
        assertEquals("Harbour report", page.items[0].title)
        assertEquals(
            "https://www.newswire.lk/2026/12/04/harbour-report/",
            page.items[0].url
        )
        assertEquals("2026-12-04T09:00:00Z", page.items[0].time?.at.toString())
        assertEquals("https://www.newswire.lk/media/harbour.jpg", page.items[0].image?.url)

        val article = engine.article.fetch(
            pipeline.recipe,
            "newswire",
            ArticleRef(
                url = "https://www.newswire.lk/2026/12/04/harbour-report/",
                ref = "101"
            ),
            Lane.BACKGROUND
        )
        val result = engine.article.process(pipeline.recipe, article)
        assertTrue(result is ArticleResult.Success)
        assertTrue(
            (result as ArticleResult.Success).text.contains(
                "First paragraph of the invented harbour report."
            )
        )
    }

    @Test
    fun `wordpress feed sample lists stories and reads inline or page`() = runBlocking {
        val (pipeline, engine) = sampleEngine(
            "mawrata",
            Samples { path ->
                when (path) {
                    "/feed/" -> Answer(sample("wordpress-feed.xml"), XML)

                    "/news/harbour-report/" ->
                        Answer(sample("wordpress-feed-harbour.html"), HTML)

                    "/news/terminal-report/" ->
                        Answer(sample("wordpress-feed-page.html"), HTML)

                    else -> null
                }
            }
        )

        val page = readable(engine.list.latest(pipeline.recipe, "mawrata"))
        assertEquals(2, page.items.size)
        assertEquals("Harbour report", page.items[0].title)
        assertEquals(
            "https://mawratanews.lk/news/harbour-report/",
            page.items[0].url
        )
        assertEquals("2026-12-25T13:30:27Z", page.items[0].time?.at.toString())
        assertEquals(
            "https://mawratanews.lk/wp-content/uploads/2026/12/harbour.jpg",
            page.items[0].image?.url
        )
        assertEquals(
            "https://mawratanews.lk/wp-content/uploads/2026/12/terminal-report.jpg",
            page.items[1].image?.url
        )
        assertTrue(page.items[0].inlineBody.orEmpty().contains("First paragraph"))
        assertTrue(page.items[0].rawArticle != null)
        assertTrue(page.items[1].rawArticle != null)

        val history = readable(engine.list.history(pipeline.recipe, "mawrata"))
        assertEquals(2, history.items.size)
        assertEquals(
            listOf(
                "https://mawratanews.lk/wp-content/uploads/2026/12/harbour.jpg",
                "https://mawratanews.lk/wp-content/uploads/2026/12/terminal-report.jpg"
            ),
            history.items.map { it.image?.url }
        )

        val inline = engine.article.fetch(
            pipeline.recipe,
            "mawrata",
            ArticleRef(
                url = page.items[0].url,
                title = page.items[0].title,
                time = page.items[0].time,
                image = page.items[0].image,
                inlineBody = page.items[0].inlineBody,
                excerpt = page.items[0].excerpt
            ),
            Lane.BACKGROUND
        )
        val inlineResult = engine.article.process(pipeline.recipe, inline)
        assertTrue(inlineResult is ArticleResult.Success)
        inlineResult as ArticleResult.Success
        assertEquals(ArticleAs.INLINE, inlineResult.source)
        assertEquals(
            "https://mawratanews.lk/wp-content/uploads/2026/12/harbour.jpg",
            inlineResult.image?.url
        )
        assertTrue(
            inlineResult.text.contains(
                "First paragraph of the invented harbour report."
            )
        )
        assertTrue(
            inlineResult.text.contains(
                "Third paragraph of the invented harbour report."
            )
        )
        assertFalse(inlineResult.text.contains("Sri Lanka Latest News"))

        val fromPage = engine.article.fetch(
            pipeline.recipe,
            "mawrata",
            ArticleRef(
                url = page.items[1].url,
                title = page.items[1].title,
                time = page.items[1].time,
                image = page.items[1].image,
                excerpt = page.items[1].excerpt
            ),
            Lane.BACKGROUND
        )
        val pageResult = engine.article.process(pipeline.recipe, fromPage)
        assertTrue(pageResult is ArticleResult.Success)
        pageResult as ArticleResult.Success
        assertEquals(ArticleAs.PAGE, pageResult.source)
        assertEquals(
            "https://mawratanews.lk/wp-content/uploads/2026/12/terminal-report.jpg",
            pageResult.image?.url
        )
        assertTrue(
            pageResult.text.contains(
                "First paragraph of the invented terminal report."
            )
        )
        assertTrue(
            pageResult.text.contains(
                "Third paragraph of the invented terminal report."
            )
        )
        assertFalse(pageResult.text.contains("Sri Lanka Latest News"))
    }

    @Test
    fun `wordpress feed fill rejects publisher images and keeps failed stories`() = runBlocking {
        val (pipeline, engine) = sampleEngine(
            "mawrata",
            Samples { path ->
                when (path) {
                    "/feed/" -> Answer(sample("wordpress-feed-unusable.xml"), XML)

                    "/news/logo-report/" -> Answer(
                        """
                        <html><head>
                          <meta property="og:image"
                            content="https://mawratanews.lk/wp-content/uploads/2022/07/mawrata-english-logo.png">
                        </head><body></body></html>
                        """.trimIndent(),
                        HTML
                    )

                    "/news/default-share-report/" -> Answer(
                        """
                        <html><head>
                          <meta property="og:image"
                            content="https://mawratanews.lk/wp-content/uploads/2019/06/mawurata_logo.jpg">
                        </head><body></body></html>
                        """.trimIndent(),
                        HTML
                    )

                    "/news/failed-fill-report/" ->
                        Answer("upstream unavailable\n", "text/plain", status = 503)

                    else -> null
                }
            }
        )

        val page = readable(engine.list.latest(pipeline.recipe, "mawrata"))
        assertEquals(3, page.items.size)
        assertEquals(
            listOf("Logo report", "Default share report", "Failed fill report"),
            page.items.map {
                it.title
            }
        )
        assertTrue(page.items.all { it.rejected == null && it.filled })
        assertTrue(page.items.all { it.image == null })
        assertEquals(null, page.items[0].rawArticle?.image)
        assertEquals(null, page.items[1].rawArticle?.image)
        assertEquals(null, page.items[2].rawArticle)
    }

    @Test
    fun `newsfirst sample lists stories from the json page`() = runBlocking {
        val (pipeline, engine) = sampleEngine(
            "newsfirst",
            Samples { path ->
                if (path.startsWith("/post/PostPagination/")) {
                    Answer(sample("newsfirst-page.json"), JSON)
                } else {
                    null
                }
            }
        )

        val page = readable(engine.list.latest(pipeline.recipe, "newsfirst"))
        assertEquals(2, page.items.size)
        assertEquals("Harbour report", page.items[0].title)
        assertEquals("2026-12-04T09:00:00Z", page.items[0].time?.at.toString())
        assertEquals(
            "https://cdn.newsfirst.lk/english-uploads/harbour.jpg",
            page.items[0].image?.url
        )
        assertTrue(page.items[0].inlineBody.orEmpty().contains("First paragraph"))
    }

    @Test
    fun `hiru sample lists stories from the json array and reads one article`() = runBlocking {
        val (pipeline, engine) = sampleEngine(
            "hiru-news",
            Samples { path ->
                when {
                    path.endsWith("/api/fetch_en_news.php") ->
                        Answer(sample("hiru-page.json"), JSON)

                    path == "/en/601/harbour-report" ->
                        Answer(sample("hiru-article.html"), HTML)

                    else -> null
                }
            }
        )

        val page = readable(engine.list.latest(pipeline.recipe, "hiru-news"))
        assertEquals(2, page.items.size)
        assertEquals("Harbour report", page.items[0].title)
        assertEquals(
            "https://www.hirunews.lk/en/601/harbour-report",
            page.items[0].url
        )
        assertEquals(
            "https://cdn.hirunews.lk/Data/News_Images/202612/harbour.jpg",
            page.items[0].image?.url
        )
        assertTrue(page.items[0].inlineBody.orEmpty().contains("First paragraph"))

        val article = engine.article.fetch(
            pipeline.recipe,
            "hiru-news",
            ArticleRef(
                url = "https://www.hirunews.lk/en/601/harbour-report",
                ref = "601"
            ),
            Lane.BACKGROUND
        )
        val result = engine.article.process(pipeline.recipe, article)
        assertTrue(result is ArticleResult.Success)
        result as ArticleResult.Success
        assertEquals(3, result.blocks.size)
        assertTrue(result.text.contains("First paragraph of the invented harbour report."))
        assertTrue(result.text.contains("Third paragraph of the invented harbour report."))
        assertFalse(result.text.contains("Share Post"))
        assertFalse(result.text.contains("Trending elsewhere"))
        assertEquals(
            "https://cdn.hirunews.lk/Data/News_Images/202612/harbour.jpg",
            result.image?.url
        )
    }

    @Test
    fun `firestore sample lists stories from the query answer`() = runBlocking {
        val (pipeline, engine) = sampleEngine(
            "the-morning",
            Samples { path ->
                if (path.endsWith("/documents:runQuery")) {
                    Answer(sample("firestore-page.json"), JSON)
                } else {
                    null
                }
            }
        )

        val page = readable(engine.list.latest(pipeline.recipe, "the-morning"))
        assertEquals(2, page.items.size)
        assertEquals("Harbour report", page.items[0].title)
        assertEquals("2026-12-04T09:00:00Z", page.items[0].time?.at.toString())
        assertEquals(
            "https://www.themorning.lk/articles/morning-harbour",
            page.items[0].url
        )
        assertEquals(
            "https://firebasestorage.googleapis.com/harbour.jpg",
            page.items[0].image?.url
        )
        assertTrue(page.items[0].inlineBody.orEmpty().contains("First paragraph"))
    }

    @Test
    fun `derana sample lists cards and reads one article`() = runBlocking {
        val (pipeline, engine) = sampleEngine(
            "derana",
            Samples { path ->
                when {
                    path.startsWith("/categories/") -> Answer(sample("derana-cards.html"), HTML)
                    path == "/news/701" -> Answer(sample("derana-article.html"), HTML)
                    else -> null
                }
            }
        )

        val page = readable(engine.list.history(pipeline.recipe, "derana"))
        assertEquals(2, page.items.size)
        assertEquals("Harbour report", page.items[0].title)
        assertEquals("2026-12-04T03:30:00Z", page.items[0].time?.at.toString())
        assertEquals(
            "https://media.adaderanaenglish.lk/articles/701/harbour.jpg",
            page.items[0].image?.url
        )

        val article = engine.article.fetch(
            pipeline.recipe,
            "derana",
            ArticleRef(url = "https://adaderana.lk/news/701"),
            Lane.BACKGROUND
        )
        val result = engine.article.process(pipeline.recipe, article)
        assertTrue(result is ArticleResult.Success)
        assertTrue(
            (result as ArticleResult.Success).text.contains(
                "First paragraph of the invented harbour report."
            )
        )
    }

    private fun sampleEngine(publisher: String, samples: Samples): Pair<ToolPipeline, ToolEngine> {
        val sources = TestSources.withPublishers(publisher)
        val pipeline = PipelineCatalog(sources).load("$publisher/en")
        val client = fakeClient(samples)(
            Interceptor { chain -> chain.proceed(chain.request()) }
        )
        val engine = ToolEngine(
            pipeline,
            client,
            fixedClock(Instant.parse("2026-12-04T12:00:00Z"))
        )
        return pipeline to engine
    }

    private fun readable(result: ListResult): ListResult.Page {
        assertTrue(result is ListResult.Page)
        return result as ListResult.Page
    }

    private fun sample(name: String): String =
        javaClass.getResource("/samples/$name")?.readText()
            ?: error("sample missing: $name")

    private data class Answer(val text: String, val type: String, val status: Int = 200)

    private class Samples(private val route: (String) -> Answer?) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val path = request.url.encodedPath
            val answer = if (path.endsWith("/robots.txt")) {
                Answer("User-agent: *\nAllow: /\n", "text/plain")
            } else {
                route(path)
            }
            if (answer == null) return notFound(request)
            return response(request, answer, answer.status)
        }

        private fun notFound(request: Request): Response = response(
            request,
            Answer("not found\n", "text/plain"),
            404
        )

        private fun response(request: Request, answer: Answer, status: Int = 200): Response =
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message(
                    when (status) {
                        200 -> "OK"
                        404 -> "Not Found"
                        else -> "Error $status"
                    }
                )
                .header("Content-Type", answer.type)
                .body(answer.text.toResponseBody(answer.type.toMediaTypeOrNull()))
                .build()
    }

    private companion object {
        const val JSON = "application/json; charset=utf-8"
        const val HTML = "text/html; charset=utf-8"
        const val XML = "application/rss+xml; charset=utf-8"
    }
}

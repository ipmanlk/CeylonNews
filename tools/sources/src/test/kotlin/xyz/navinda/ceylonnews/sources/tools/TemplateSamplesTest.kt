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
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult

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
        assertTrue(!result.text.contains("Share Post"))
        assertTrue(!result.text.contains("Trending elsewhere"))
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

    private data class Answer(val text: String, val type: String)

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
            return response(request, answer)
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
                .message(if (status == 200) "OK" else "Not Found")
                .header("Content-Type", answer.type)
                .body(answer.text.toResponseBody(answer.type.toMediaTypeOrNull()))
                .build()
    }

    private companion object {
        const val JSON = "application/json; charset=utf-8"
        const val HTML = "text/html; charset=utf-8"
    }
}

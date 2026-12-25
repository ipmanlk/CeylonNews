package xyz.navinda.ceylonnews.ingest.engine

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.net.TestTls

class ListRunnerRecipesTest {
    private val servers = mutableListOf<MockWebServer>()

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.close() } }
    }

    @Test
    fun `finished recipes run end to end`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = recipeServer(recorded)
        val origin = origin(server)
        val clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC)
        val runner = listRunner(fetcher(clock), clock = clock)

        val aljazeera = readable(
            runner.latest(loadedRecipe("aljazeera-en", origin), "aljazeera", lane = Lane.BACKGROUND)
        )
        assertEquals(2, aljazeera.items.size)
        assertEquals("Story one - 1,000 views", aljazeera.items[0].titleRaw)
        assertEquals("Story one", aljazeera.items[0].title)
        assertEquals("$origin/news/2026/12/one", aljazeera.items[0].url)
        assertEquals(Instant.parse("2026-12-04T10:00:00Z"), aljazeera.items[0].time?.at)
        assertEquals("$origin/img/one.jpg", aljazeera.items[0].image?.url)
        assertTrue(aljazeera.items[0].excerptRaw.orEmpty().contains("Excerpt one"))
        assertEquals("Excerpt one", aljazeera.items[0].excerpt)
        assertEquals("Story two", aljazeera.items[1].title)

        val newswire = loadedRecipe("newswire-en", origin)
        val latest = readable(runner.latest(newswire, "newswire", lane = Lane.BACKGROUND))
        assertEquals(2, latest.items.size)
        assertEquals("Wire one", latest.items[0].title)
        assertEquals(Instant.parse("2026-12-04T09:00:00Z"), latest.items[0].time?.at)
        assertEquals("$origin/img/wire-one.jpg", latest.items[0].image?.url)

        val older = readable(runner.history(newswire, "newswire"))
        assertEquals(2, older.items.size)
        assertEquals("main", older.listId)
        assertEquals("Wire older one", older.items[0].title)
        val olderRequest = recorded.firstOrNull { it.url.queryParameter("per_page") == "50" }
        assertNotNull(olderRequest)
        assertEquals("2026-12-04T12:00:01Z", olderRequest?.url?.queryParameter("before"))

        val bbc =
            readable(runner.latest(loadedRecipe("bbc-en", origin), "bbc", lane = Lane.BACKGROUND))
        assertEquals(3, bbc.items.size)
        assertEquals("Card one", bbc.items[0].title)
        assertEquals("$origin/news/articles/c1", bbc.items[0].url)
        assertEquals(3, bbc.items.count { it.rawArticle != null })
        assertEquals(3, bbc.items.count { it.time != null })

        val examiner = readable(runner.history(loadedRecipe("the-examiner-en", origin), "examiner"))
        assertEquals(3, examiner.items.size)
        assertEquals("main", examiner.listId)
        assertEquals("Exam ex1", examiner.items[0].title)
        assertEquals(Instant.parse("2026-12-04T08:00:00Z"), examiner.items[0].time?.at)
        assertEquals("$origin/img/ex1.jpg", examiner.items[0].image?.url)
        assertEquals(3, examiner.items.count { it.rawArticle != null })

        val aruna = readable(
            runner.latest(loadedRecipe("aruna-si", origin), "aruna", lane = Lane.BACKGROUND)
        )
        assertEquals(2, aruna.items.size)
        assertEquals("Aruna one", aruna.items[0].title)
        assertEquals(Instant.parse("2026-12-04T09:30:00Z"), aruna.items[0].time?.at)
        assertEquals("$origin/img/a1.jpg", aruna.items[0].image?.url)
        assertTrue(aruna.items[0].inlineBody.orEmpty().contains("Body one"))
        val post = recorded.lastOrNull { it.method == "POST" }
        assertNotNull(post)
        val body = post?.body?.utf8().orEmpty()
        assertFalse(body.contains("{before}"))
        assertTrue(body.contains("2026-12-04T12:00:00"))
    }

    private fun readable(result: ListResult): ListResult.Page {
        assertTrue(result is ListResult.Page)
        return result as ListResult.Page
    }

    private fun origin(server: MockWebServer): String =
        server.url("").toString().removeSuffix("/")

    private fun recipeServer(recorded: MutableList<RecordedRequest>): MockWebServer {
        val server = MockWebServer()
        server.useHttps(TestTls.serverSocketFactory)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                recorded += request
                val origin = server.url("").toString().removeSuffix("/")
                if (request.method == "POST") return jsonAnswer(arunaDocuments(origin))
                return when {
                    request.url.encodedPath == "/xml/rss/all.xml" ->
                        xmlAnswer(aljazeeraFeed(origin))

                    request.url.encodedPath == "/wp-json/wp/v2/posts" &&
                        request.url.queryParameter("per_page") == "50" ->
                        jsonAnswer(newswireOlder(origin))

                    request.url.encodedPath == "/wp-json/wp/v2/posts" ->
                        jsonAnswer(newswireLatest(origin))

                    request.url.encodedPath == "/news" ->
                        htmlAnswer(bbcListing)

                    request.url.encodedPath.startsWith("/news/articles/") ->
                        htmlAnswer(bbcArticle)

                    request.url.encodedPath == "/sitemap-posts.xml" ->
                        xmlAnswer(examinerSitemap(origin))

                    request.url.encodedPath.startsWith("/articles/") ->
                        htmlAnswer(
                            examinerArticle(origin, request.url.encodedPath.substringAfterLast('/'))
                        )

                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
        servers += server
        return server
    }

    private fun aljazeeraFeed(origin: String): String = """
        <rss xmlns:media="http://search.yahoo.com/mrss/">
          <channel>
            <item>
              <title>Story one - 1,000 views</title>
              <link>$origin/news/2026/12/one?traffic_source=feed</link>
              <description><![CDATA[<p>Excerpt one</p>]]></description>
              <pubDate>Fri, 04 Dec 2026 10:00:00 GMT</pubDate>
              <media:content url="$origin/img/one.jpg" medium="image"/>
            </item>
            <item>
              <title>Story two</title>
              <link>$origin/news/2026/12/two?traffic_source=feed</link>
              <description><![CDATA[<p>Excerpt two</p>]]></description>
              <pubDate>Fri, 04 Dec 2026 09:00:00 GMT</pubDate>
            </item>
          </channel>
        </rss>
    """.trimIndent()

    private fun newswireLatest(origin: String): String = """
        [
          {
            "id": 101,
            "link": "$origin/news/one",
            "title": {"rendered": "Wire one"},
            "excerpt": {"rendered": "<p>Wire excerpt</p>"},
            "date_gmt": "2026-12-04T09:00:00",
            "_embedded": {"wp:featuredmedia": [{"source_url": "$origin/img/wire-one.jpg"}]}
          },
          {
            "id": 102,
            "link": "$origin/news/two",
            "title": {"rendered": "Wire two"},
            "excerpt": {"rendered": "<p>Second excerpt</p>"},
            "date_gmt": "2026-12-04T08:00:00",
            "_embedded": {"wp:featuredmedia": [{"source_url": "$origin/img/wire-two.jpg"}]}
          }
        ]
    """.trimIndent()

    private fun newswireOlder(origin: String): String = """
        [
          {
            "id": 91,
            "link": "$origin/news/older-one",
            "title": {"rendered": "Wire older one"},
            "date_gmt": "2026-12-03T09:00:00"
          },
          {
            "id": 92,
            "link": "$origin/news/older-two",
            "title": {"rendered": "Wire older two"},
            "date_gmt": "2026-12-03T08:00:00"
          }
        ]
    """.trimIndent()

    private val bbcListing = """
        <html><body>
          <div><a href="/news/articles/c1">
            <img src="https://ichef.bbci.co.uk/c1.jpg">
            <h3 data-testid="card-headline">Card one</h3>
          </a></div>
          <div><a href="/news/articles/c2">
            <img src="https://ichef.bbci.co.uk/c2.jpg">
            <h3 data-testid="card-headline">Card two</h3>
          </a></div>
          <div><a href="/news/articles/c3">
            <img src="https://ichef.bbci.co.uk/c3.jpg">
            <h3 data-testid="card-headline">Card three</h3>
          </a></div>
        </body></html>
    """.trimIndent()

    private val bbcArticle = """
        <html><head>
          <meta property="og:title" content="A card page">
          <script type="application/ld+json">
            {"@type":"NewsArticle","datePublished":"2026-12-04T06:00:00Z"}
          </script>
        </head><body></body></html>
    """.trimIndent()

    private fun examinerSitemap(origin: String): String = """
        <urlset xmlns:news="http://www.google.com/schemas/sitemap-news/0.9">
          <url><loc>$origin/articles/ex1</loc><lastmod>2026-12-04T08:00:00Z</lastmod></url>
          <url><loc>$origin/articles/ex2</loc><lastmod>2026-12-04T07:00:00Z</lastmod></url>
          <url><loc>$origin/articles/ex3</loc><lastmod>2026-12-04T06:00:00Z</lastmod></url>
        </urlset>
    """.trimIndent()

    private fun examinerArticle(origin: String, name: String): String = """
        <html><head>
          <meta property="og:title" content="Exam $name">
          <meta property="og:image" content="$origin/img/$name.jpg">
        </head><body></body></html>
    """.trimIndent()

    private fun arunaDocuments(origin: String): String = """
        [
          {
            "document": {
              "name": "projects/aruna-81457/databases/(default)/documents/articles/a1",
              "fields": {
                "title": {"stringValue": "Aruna one"},
                "meta": {"mapValue": {"fields": {
                  "excerpt": {"stringValue": "First excerpt"},
                  "createdAt": {"timestampValue": "2026-12-04T09:30:00Z"}
                }}},
                "media": {"stringValue": "$origin/img/a1.jpg"},
                "content": {"stringValue": "<p>Body one</p>"}
              }
            }
          },
          {
            "document": {
              "name": "projects/aruna-81457/databases/(default)/documents/articles/a2",
              "fields": {
                "title": {"stringValue": "Aruna two"},
                "meta": {"mapValue": {"fields": {
                  "excerpt": {"stringValue": "Second excerpt"},
                  "createdAt": {"timestampValue": "2026-12-04T08:30:00Z"}
                }}},
                "media": {"stringValue": "$origin/img/a2.jpg"},
                "content": {"stringValue": "<p>Body two</p>"}
              }
            }
          }
        ]
    """.trimIndent()
}

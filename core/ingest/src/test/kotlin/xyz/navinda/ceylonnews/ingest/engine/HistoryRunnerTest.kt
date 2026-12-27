package xyz.navinda.ceylonnews.ingest.engine

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.net.MutableClock
import xyz.navinda.ceylonnews.ingest.net.TestTls
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.HistoryParse
import xyz.navinda.ceylonnews.ingest.recipe.LinkOp
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Value
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.EndReason
import xyz.navinda.ceylonnews.ingest.timeline.HistoryPager
import xyz.navinda.ceylonnews.ingest.timeline.HistoryRules
import xyz.navinda.ceylonnews.ingest.timeline.HistoryStep
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage
import xyz.navinda.ceylonnews.ingest.timeline.StepStatus
import xyz.navinda.ceylonnews.ingest.timeline.recordHistory

class HistoryRunnerTest {
    private val servers = mutableListOf<MockWebServer>()
    private val clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC)

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.close() } }
    }

    @Test
    fun `time pager sends the boundary in UTC and reports the oldest story`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, origin ->
            recorded += request
            if (request.url.encodedPath == "/wp-json/wp/v2/posts" &&
                request.url.queryParameter("per_page") == "50"
            ) {
                jsonAnswer(newswireOlder(origin))
            } else {
                jsonAnswer(newswireLatest(origin))
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = loadedRecipe("newswire-en", origin(server))

        val first = page(runner.history(recipe, "newswire"))
        assertEquals(2, first.items.size)
        val firstRequest = recorded.last { it.url.queryParameter("per_page") == "50" }
        assertEquals("2026-12-04T12:00:01Z", firstRequest.url.queryParameter("before"))
        val next = first.next as Cursor.Time
        assertEquals(Instant.parse("2026-12-03T08:00:00Z"), next.before)

        val boundary = Instant.parse("2026-12-03T09:00:01Z")
        val second = page(runner.history(recipe, "newswire", Cursor.Time(before = boundary)))
        assertEquals(2, second.items.size)
        val cursorRequest = recorded.last { it.url.queryParameter("per_page") == "50" }
        assertEquals("2026-12-03T09:00:01Z", cursorRequest.url.queryParameter("before"))
    }

    @Test
    fun `the firestore body carries the time cursor and one second is reported alone`() =
        runBlocking {
            val recorded = mutableListOf<RecordedRequest>()
            val server = server { request, origin ->
                recorded += request
                jsonAnswer(firestorePage(origin))
            }
            val runner = listRunner(fetcher(clock), clock = clock)
            val recipe = loadedRecipe("the-morning-en", origin(server))

            val first = page(runner.history(recipe, "morning"))
            assertEquals(2, first.items.size)
            val firstBody = recorded.first { it.method == "POST" }.body?.utf8().orEmpty()
            assertFalse(firstBody.contains("{before}"))

            val boundary = Instant.parse("2026-12-03T10:00:00Z")
            val second = page(runner.history(recipe, "morning", Cursor.Time(before = boundary)))
            val body = recorded.last { it.method == "POST" }.body?.utf8().orEmpty()
            assertTrue(body.contains("2026-12-03T10:00:00Z"))
            assertFalse(body.contains("{before}"))
            assertEquals(boundary, second.singleTime)
            assertEquals(boundary, (second.next as Cursor.Time).before)
        }

    @Test
    fun `page pager asks the next page and a JSON empty answer ends it`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, _ ->
            recorded += request
            if (request.url.encodedPath.endsWith("/0/50/")) {
                jsonAnswer(newsFirstPage)
            } else {
                jsonAnswer("[]")
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = newsfirstRecipe(origin(server))
        val pages = recipe.history as History.Pages
        val routed = recipe.copy(
            history = pages.copy(
                fetch = Fetch(url = origin(server) + "/post/PostPagination/{page}/50/")
            )
        )

        val first = page(runner.history(routed, "newsfirst"))
        assertEquals(3, first.items.size)
        assertNull(first.end)
        assertEquals(1, (first.next as Cursor.Page).page)
        assertEquals("/post/PostPagination/0/50/", recorded.last().url.encodedPath)

        val past = page(runner.history(routed, "newsfirst", Cursor.Page(page = 2)))
        assertTrue(past.items.isEmpty())
        assertEquals(EndReason.EMPTY_PAGE, past.end?.reason)
        assertEquals("/post/PostPagination/2/50/", recorded.last().url.encodedPath)
    }

    @Test
    fun `offset pager steps by the recipe amount and an empty page is not an end`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, _ ->
            recorded += request
            val offset = request.url.encodedPath.substringAfterLast('/').toIntOrNull() ?: 0
            if (offset == 0 || offset == 30 || offset == 60) {
                htmlAnswer(offsetPage(offset))
            } else {
                htmlAnswer("<html><body></body></html>")
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = loadedRecipe("lankadeepa-si", origin(server))

        val first = page(runner.history(recipe, "lankadeepa"))
        assertEquals(2, first.items.size)
        assertEquals(30, (first.next as Cursor.Offset).offset)

        val second = page(runner.history(recipe, "lankadeepa", Cursor.Offset(offset = 30)))
        assertEquals(2, second.items.size)
        assertEquals(60, (second.next as Cursor.Offset).offset)

        val empty = page(runner.history(recipe, "lankadeepa", Cursor.Offset(offset = 90)))
        assertTrue(empty.items.isEmpty())
        assertNull(empty.end)
        assertEquals(120, (empty.next as Cursor.Offset).offset)
    }

    @Test
    fun `next pager joins its token, ends without one and detects a repeated page`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, origin ->
            recorded += request
            when (request.url.encodedPath) {
                "/api/list" -> jsonAnswer(
                    """{"next":"/page/2","postResponseDto":[${newsFirstStory(1)}]}"""
                )

                "/page/2" -> jsonAnswer(newsFirstPage)

                "/page/3" -> jsonAnswer(
                    """{"next":"/page/3","postResponseDto":[${newsFirstStory(3)}]}"""
                )

                "/page/4" -> jsonAnswer("[]")

                else -> MockResponse.Builder().code(404).build()
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val base = newsfirstRecipe(origin(server))
        val pages = base.history as History.Pages
        val recipe = base.copy(
            history = pages.copy(
                fetch = Fetch(url = "{next}"),
                pager = Pager.Next(
                    take = Value.One(Extractor(json = "next")),
                    first = origin(server) + "/api/list"
                )
            )
        )

        val first = page(runner.history(recipe, "newsfirst"))
        assertEquals(1, first.items.size)
        assertEquals(origin(server) + "/page/2", (first.next as Cursor.Next).token)

        val token = Cursor.Next(origin(server) + "/page/2")
        val second = page(runner.history(recipe, "newsfirst", token))
        assertEquals(3, second.items.size)
        assertEquals(EndReason.NEXT_ENDED, second.end?.reason)

        val repeated = page(
            runner.history(recipe, "newsfirst", Cursor.Next(origin(server) + "/page/3"))
        )
        assertEquals(1, repeated.items.size)
        assertEquals(EndReason.EMPTY_PAGE, repeated.end?.reason)

        val past =
            page(runner.history(recipe, "newsfirst", Cursor.Next(origin(server) + "/page/4")))
        assertTrue(past.items.isEmpty())
        assertEquals(EndReason.EMPTY_PAGE, past.end?.reason)
    }

    @Test
    fun `weekly date pager starts on the recipe weekday and steps back a week`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, _ ->
            recorded += request
            if (request.url.encodedPath == "/261122/news") {
                htmlAnswer("<html><body></body></html>")
            } else {
                htmlAnswer(datePage(request.url.encodedPath))
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = loadedRecipe("sunday-times-en", origin(server))

        val first = page(runner.history(recipe, "sunday-times"))
        assertEquals(1, first.items.size)
        assertEquals("/261129/news", recorded.last().url.encodedPath)
        assertEquals(LocalDate.parse("2026-11-22"), (first.next as Cursor.Date).day)

        val second = page(
            runner.history(recipe, "sunday-times", Cursor.Date(LocalDate.parse("2026-11-22")))
        )
        assertTrue(second.items.isEmpty())
        assertNull(second.end)
        assertEquals(LocalDate.parse("2026-11-15"), (second.next as Cursor.Date).day)
    }

    @Test
    fun `a missing weekly issue reads the previous issue`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, _ ->
            recorded += request
            when (request.url.encodedPath) {
                "/261129/news" -> MockResponse.Builder().code(404).build()
                "/261122/news" -> htmlAnswer(datePage("/261122/news"))
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = loadedRecipe("sunday-times-en", origin(server))

        val result = runner.latest(recipe, "sunday-times", lane = Lane.BACKGROUND)

        val page = page(result)
        assertEquals(1, page.items.size)
        assertEquals(
            listOf("/261129/news", "/261122/news"),
            recorded.map { it.url.encodedPath }
        )
        val period = checkNotNull(page.period)
        assertTrue(period.previous)
        assertEquals(Instant.parse("2026-11-15T18:30:00Z"), period.start)
        assertEquals(Instant.parse("2026-11-22T18:30:00Z"), period.end)
    }

    @Test
    fun `a missing issue with no previous issue is missing`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, _ ->
            recorded += request
            MockResponse.Builder().code(410).build()
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = loadedRecipe("sunday-times-en", origin(server))

        val result = runner.latest(recipe, "sunday-times", lane = Lane.BACKGROUND)

        assertTrue("Expected a missing issue but got $result", result is ListResult.Missing)
        val missing = result as ListResult.Missing
        assertEquals(410, missing.status)
        assertEquals(
            listOf("/261129/news", "/261122/news"),
            recorded.map { it.url.encodedPath }
        )
    }

    @Test
    fun `a missing issue over a failed previous issue is a failure`() = runBlocking {
        val server = server { request, _ ->
            when (request.url.encodedPath) {
                "/261129/news" -> MockResponse.Builder().code(404).build()
                else -> MockResponse.Builder().code(500).build()
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = loadedRecipe("sunday-times-en", origin(server))

        val result = runner.latest(recipe, "sunday-times", lane = Lane.BACKGROUND)

        assertTrue("Expected a failure but got $result", result is ListResult.Failed)
        assertEquals(500, (result as ListResult.Failed).status)
    }

    @Test
    fun `a failed current issue never reads the previous one`() = runBlocking {
        for (code in listOf(403, 500)) {
            val recorded = mutableListOf<RecordedRequest>()
            val server = server { request, _ ->
                recorded += request
                MockResponse.Builder().code(code).build()
            }
            val runner = listRunner(fetcher(clock), clock = clock)
            val recipe = loadedRecipe("sunday-times-en", origin(server))

            val result = runner.latest(recipe, "sunday-times", lane = Lane.BACKGROUND)

            assertTrue("Expected a failure but got $result", result is ListResult.Failed)
            assertEquals(code, (result as ListResult.Failed).status)
            assertTrue(recorded.isNotEmpty())
            assertTrue(
                "Read a previous issue: ${recorded.map { it.url.encodedPath }}",
                recorded.all { it.url.encodedPath == "/261129/news" }
            )
        }
    }

    @Test
    fun `an empty dated issue falls back to the previous issue`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, _ ->
            recorded += request
            when (request.url.encodedPath) {
                "/261129/news" -> htmlAnswer("<html><body></body></html>")
                "/261122/news" -> htmlAnswer(datePage("/261122/news"))
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = loadedRecipe("sunday-times-en", origin(server))

        val result = runner.latest(recipe, "sunday-times", lane = Lane.BACKGROUND)

        val page = page(result)
        assertEquals(1, page.items.size)
        assertEquals(
            listOf("/261129/news", "/261122/news"),
            recorded.map { it.url.encodedPath }
        )
        val period = checkNotNull(page.period)
        assertTrue(period.previous)
        assertEquals(Instant.parse("2026-11-15T18:30:00Z"), period.start)
        assertEquals(Instant.parse("2026-11-22T18:30:00Z"), period.end)
    }

    @Test
    fun `an empty dated issue over an empty previous issue is missing`() = runBlocking {
        val server = server { _, _ ->
            htmlAnswer("<html><body></body></html>")
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = loadedRecipe("sunday-times-en", origin(server))

        val result = runner.latest(recipe, "sunday-times", lane = Lane.BACKGROUND)

        assertTrue("Expected a missing issue but got $result", result is ListResult.Missing)
        assertEquals(DATE_EMPTY_DETAIL, (result as ListResult.Missing).detail)
    }

    @Test
    fun `a missing history issue is reported missing`() = runBlocking {
        val server = server { _, _ -> MockResponse.Builder().code(404).build() }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = loadedRecipe("sunday-times-en", origin(server))

        val result = runner.history(
            recipe,
            "sunday-times",
            Cursor.Date(LocalDate.parse("2026-11-29"))
        )

        assertTrue("Expected a missing issue but got $result", result is ListResult.Missing)
        assertEquals(404, (result as ListResult.Missing).status)
    }

    @Test
    fun `a wordpress invalid page is an end but other failures are not`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, _ ->
            recorded += request
            jsonAnswer(
                """{"code":"rest_post_invalid_page_number","message":"No more pages"}""",
                code = 400
            )
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = loadedRecipe("newswire-en", origin(server))

        val page = page(runner.history(recipe, "newswire", Cursor.Time(before = now())))
        assertTrue(page.items.isEmpty())
        assertEquals(EndReason.EMPTY_PAGE, page.end?.reason)
        assertTrue(page.end?.detail.orEmpty().contains("rest_post_invalid_page_number"))
    }

    @Test
    fun `a server error or an html answer never ends a list`() = runBlocking {
        val cases = listOf(
            "a server error" to jsonAnswer("{}", code = 500),
            "an html answer" to htmlAnswer("<html><body>not json</body></html>")
        )
        cases.forEach { (_, answer) ->
            val server = server { _, _ -> answer }
            val runner = listRunner(fetcher(clock), clock = clock)
            val recipe = loadedRecipe("newswire-en", origin(server))
            val result = runner.history(recipe, "newswire", Cursor.Time(before = now()))
            assertFalse(result is ListResult.Page)
            assertTrue(result is ListResult.Failed)
        }
    }

    @Test
    fun `sitemap index reads numbered segments newest first and probes above the highest`() =
        runBlocking {
            val recorded = mutableListOf<RecordedRequest>()
            val server = server { request, origin ->
                recorded += request
                when (request.url.encodedPath) {
                    "/sitemap-index.xml" -> xmlAnswer(indexSitemap(origin))

                    "/sitemap-5.xml" -> xmlAnswer(
                        storySitemap(origin, "late", 2, Instant.parse("2026-12-02T00:00:00Z"))
                    )

                    "/sitemap-3.xml" -> xmlAnswer(daySitemap(origin))

                    "/sitemap-1.xml" -> xmlAnswer(
                        storySitemap(origin, "a", 60, Instant.parse("2026-12-03T00:00:00Z"))
                    )

                    else -> MockResponse.Builder().code(404).build()
                }
            }
            val runner = listRunner(fetcher(clock), clock = clock)
            val recipe = sitemapRecipe(origin(server), "/sitemap-index.xml")

            val first = page(runner.history(recipe, "examiner"))
            assertEquals(2, first.items.size)
            assertEquals(origin(server) + "/articles/late1", first.items.first().url)
            assertEquals(
                origin(server) + "/sitemap-3.xml",
                (first.next as Cursor.Segments).segment
            )
            val firstPaths = recorded.map { it.url.encodedPath }
            assertTrue(firstPaths.indexOf("/sitemap-4.xml") < firstPaths.indexOf("/sitemap-5.xml"))
            assertTrue("/sitemap-5.xml" in firstPaths)
            assertFalse("/sitemap-3.xml" in firstPaths)
            assertFalse("/sitemap-1.xml" in firstPaths)

            val second = page(runner.history(recipe, "examiner", first.next))
            assertEquals(3, second.items.size)
            assertTrue(second.items.all { it.time?.precision == TimePrecision.DAY })
            assertEquals(
                origin(server) + "/sitemap-1.xml",
                (second.next as Cursor.Segments).segment
            )
            val secondPaths = recorded.map { it.url.encodedPath }
            assertTrue(
                secondPaths.indexOf("/sitemap-5.xml") < secondPaths.indexOf("/sitemap-3.xml")
            )
            assertTrue("/sitemap-3.xml" in secondPaths)
            assertFalse("/sitemap-1.xml" in secondPaths)

            val third = page(runner.history(recipe, "examiner", second.next))
            assertEquals(50, third.items.size)
            assertEquals(origin(server) + "/articles/a1", third.items.first().url)
            assertEquals(50, (third.next as Cursor.Segments).consumed)
            val thirdPaths = recorded.map { it.url.encodedPath }
            assertTrue(thirdPaths.indexOf("/sitemap-3.xml") < thirdPaths.indexOf("/sitemap-1.xml"))

            val fourth = page(runner.history(recipe, "examiner", third.next))
            assertEquals(10, fourth.items.size)
            assertNull(fourth.next)
        }

    @Test
    fun `probing finds every higher number and reads them highest first`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, origin ->
            recorded += request
            when (request.url.encodedPath) {
                "/sitemap-index.xml" -> xmlAnswer(indexSitemap(origin))

                "/sitemap-5.xml" -> xmlAnswer(
                    storySitemap(origin, "e", 2, Instant.parse("2026-12-02T00:00:00Z"))
                )

                "/sitemap-4.xml" -> xmlAnswer(
                    storySitemap(origin, "d", 2, Instant.parse("2026-12-01T00:00:00Z"))
                )

                "/sitemap-3.xml" -> xmlAnswer(daySitemap(origin))

                "/sitemap-1.xml" -> xmlAnswer(
                    storySitemap(origin, "a", 60, Instant.parse("2026-11-30T00:00:00Z"))
                )

                else -> MockResponse.Builder().code(404).build()
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = sitemapRecipe(origin(server), "/sitemap-index.xml")

        val first = page(runner.history(recipe, "examiner"))
        assertEquals(2, first.items.size)
        assertEquals(origin(server) + "/articles/e1", first.items.first().url)
        assertEquals(
            origin(server) + "/sitemap-4.xml",
            (first.next as Cursor.Segments).segment
        )

        val second = page(runner.history(recipe, "examiner", first.next))
        assertEquals(2, second.items.size)
        assertEquals(origin(server) + "/articles/d1", second.items.first().url)
        assertEquals(
            origin(server) + "/sitemap-3.xml",
            (second.next as Cursor.Segments).segment
        )

        val paths = recorded.map { it.url.encodedPath }
        assertTrue(paths.indexOf("/sitemap-4.xml") < paths.indexOf("/sitemap-5.xml"))
        assertEquals(1, paths.count { it == "/sitemap-4.xml" })
        assertEquals(1, paths.count { it == "/sitemap-5.xml" })
    }

    @Test
    fun `a sitemap walk recovers the index when its remainder is lost`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, origin ->
            recorded += request
            when (request.url.encodedPath) {
                "/sitemap-index.xml" ->
                    xmlAnswer(segmentIndexSitemap(origin, listOf(4, 3, 2, 1)))

                "/sitemap-4.xml" -> xmlAnswer(
                    storySitemap(origin, "d", 10, Instant.parse("2026-12-05T00:00:00Z"))
                )

                "/sitemap-3.xml" -> xmlAnswer(
                    storySitemap(origin, "c", 60, Instant.parse("2026-12-03T00:00:00Z"))
                )

                "/sitemap-2.xml" -> xmlAnswer(
                    storySitemap(origin, "b", 10, Instant.parse("2026-12-02T00:00:00Z"))
                )

                "/sitemap-1.xml" -> xmlAnswer(
                    storySitemap(origin, "a", 10, Instant.parse("2026-12-01T00:00:00Z"))
                )

                else -> MockResponse.Builder().code(404).build()
            }
        }
        val store = MemorySitemapRemainderStore()
        val runner = ListRunnerImpl(
            http = fetcher(clock),
            renderer = RecordingRenderer(),
            dates = ListRunnerTestDates.factory,
            clock = clock,
            remainders = store
        )
        val recipe = sitemapRecipe(origin(server), "/sitemap-index.xml")
        var coverage = ListCoverage(
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = now(),
                    oldestAt = Instant.parse("2026-12-04T12:00:00Z")
                )
            )
        )
        val rules = HistoryRules(
            pager = HistoryPager.Segments,
            pageSize = 50,
            zone = ZoneId.of("UTC")
        )
        val collected = mutableListOf<Item>()
        val steps = mutableListOf<HistoryStep>()
        while (true) {
            val step = recordHistory(coverage, rules, now(), storedAhead = 0) { cursor ->
                runner.history(recipe, "examiner", cursor, listId = "main")
            }
            steps += step
            collected += step.items
            coverage = step.coverage
            if (steps.size == 1) {
                val firstCursor = step.coverage.top?.cursor as Cursor.Segments
                assertEquals(origin(server) + "/sitemap-3.xml", firstCursor.segment)
                assertEquals(50, firstCursor.consumed)
                store.remove("examiner::main")
            }
            if (step.status is StepStatus.Ended) break
            if (steps.size > 10) assertTrue("the walk did not end", false)
        }

        assertEquals(90, collected.size)
        assertEquals(90, collected.map { it.url }.toSet().size)
        val expected = (1..10).map { origin(server) + "/articles/d$it" } +
            (1..60).map { origin(server) + "/articles/c$it" } +
            (1..10).map { origin(server) + "/articles/b$it" } +
            (1..10).map { origin(server) + "/articles/a$it" }
        assertEquals(expected.toSet(), collected.map { it.url }.toSet())
        val paths = recorded.map { it.url.encodedPath }
        assertTrue(paths.count { it == "/sitemap-index.xml" } >= 2)
        assertTrue("/sitemap-1.xml" in paths)
    }

    @Test
    fun `a stale probed sitemap is downloaded again after its cache window`() = runBlocking {
        val live = MutableClock(Instant.parse("2026-12-26T00:00:00Z").toEpochMilli())
        var updated = false
        val server = server { request, origin ->
            when (request.url.encodedPath) {
                "/sitemap-index.xml" -> xmlAnswer(
                    if (updated) {
                        segmentIndexSitemap(origin, listOf(4, 3, 1))
                    } else {
                        indexSitemap(origin)
                    }
                )

                "/sitemap-5.xml" -> if (updated) {
                    MockResponse.Builder().code(404).build()
                } else {
                    xmlAnswer(
                        storySitemap(origin, "e", 2, Instant.parse("2026-12-02T00:00:00Z"))
                    )
                }

                "/sitemap-4.xml" -> {
                    val four = storySitemap(
                        origin,
                        "d",
                        2,
                        Instant.parse("2026-12-01T00:00:00Z")
                    )
                    val extra = if (updated) {
                        "<url><loc>$origin/articles/dnew</loc>" +
                            "<lastmod>2026-12-20T00:00:00Z</lastmod></url>"
                    } else {
                        ""
                    }
                    xmlAnswer(four.replace("</urlset>", "$extra</urlset>"))
                }

                "/sitemap-3.xml" -> xmlAnswer(daySitemap(origin))

                "/sitemap-1.xml" -> xmlAnswer(
                    storySitemap(origin, "a", 60, Instant.parse("2026-11-30T00:00:00Z"))
                )

                else -> MockResponse.Builder().code(404).build()
            }
        }
        val runner = ListRunnerImpl(
            http = fetcher(live),
            renderer = RecordingRenderer(),
            dates = ListRunnerTestDates.factory,
            clock = live,
            remainders = MemorySitemapRemainderStore()
        )
        val recipe = sitemapRecipe(origin(server), "/sitemap-index.xml")

        val first = page(runner.history(recipe, "examiner"))
        assertEquals(origin(server) + "/articles/e1", first.items.first().url)

        updated = true
        live.advance(Duration.ofMinutes(11).toMillis())
        val later = page(runner.history(recipe, "examiner"))
        assertEquals(3, later.items.size)
        assertTrue(later.items.any { it.url == origin(server) + "/articles/dnew" })
    }

    @Test
    fun `an index whose children cannot be ordered is a failure`() = runBlocking {
        val server = server { request, origin ->
            when (request.url.encodedPath) {
                "/sitemap-index.xml" -> xmlAnswer(unorderedIndexSitemap(origin))
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = sitemapRecipe(origin(server), "/sitemap-index.xml")

        val result = runner.history(recipe, "examiner")
        assertTrue(result is ListResult.Failed)
        assertEquals(FailureKind.WRONG_TYPE, (result as ListResult.Failed).kind)
        assertEquals("sitemap_order", result.detail)
    }

    @Test
    fun `a single sitemap ends on the page past its last slice`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, origin ->
            recorded += request
            xmlAnswer(daySitemap(origin))
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = sitemapRecipe(origin(server), "/sitemap-posts.xml")

        val first = page(runner.history(recipe, "examiner"))
        assertEquals(3, first.items.size)
        assertNull(first.next)
        assertNull(first.end)
        assertEquals(origin(server) + "/articles/day1", first.items.first().url)
        assertTrue(first.items.all { !it.filled })

        val end = page(
            runner.history(
                recipe,
                "examiner",
                Cursor.Segments(origin(server) + "/sitemap-posts.xml", consumed = 3)
            )
        )
        assertEquals(0, end.items.size)
        assertEquals(EndReason.SEGMENTS_ENDED, end.end?.reason)
        assertEquals(1, recorded.size)
    }

    @Test
    fun `a filled sitemap page defers the stories beyond its fill limit`() = runBlocking {
        val newest = Instant.parse("2026-12-03T00:00:00Z")
        val server = server { request, origin ->
            if (request.url.encodedPath == "/sitemap-posts.xml") {
                xmlAnswer(storySitemap(origin, "a", 12, newest))
            } else {
                val name = request.url.encodedPath.substringAfterLast('/')
                htmlAnswer(storyPage("Filled $name"))
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val base = filledSitemapRecipe(origin(server))
        val baseHistory = base.history as History.Pages
        val recipe = base.copy(
            history = baseHistory.copy(
                parse = HistoryParse.Given(
                    (baseHistory.parse as HistoryParse.Given).parse.copy(titleFromUrl = false)
                )
            )
        )
        val coverage = ListCoverage(
            "main",
            listOf(CoverageRange(listId = "main", newestAt = now(), oldestAt = now()))
        )
        val rules = HistoryRules(
            pager = HistoryPager.Segments,
            pageSize = 30,
            zone = ZoneId.of("UTC")
        )

        val step = recordHistory(coverage, rules, now(), storedAhead = 0) { cursor ->
            runner.history(recipe, "examiner", cursor, listId = "main")
        }

        assertEquals(StepStatus.More, step.status)
        assertEquals(10, step.items.size)
        assertEquals(newest.plusSeconds(2), step.coverage.top?.oldestAt)
        assertEquals(
            Cursor.Segments(origin(server) + "/sitemap-posts.xml", 10),
            step.coverage.top?.cursor
        )
    }

    @Test
    fun `slow story pages are left for the next request instead of losing the page`() =
        runBlocking {
            val time = MutableJavaClock(clock.instant())
            val newest = Instant.parse("2026-12-03T00:00:00Z")
            val server = server { request, origin ->
                if (request.url.encodedPath == "/sitemap-posts.xml") {
                    xmlAnswer(storySitemap(origin, "a", 12, newest))
                } else {
                    time.advanceMillis(1_500)
                    val name = request.url.encodedPath.substringAfterLast('/')
                    htmlAnswer(storyPage("Filled $name"))
                }
            }
            val runner = listRunner(fetcher(clock), clock = time)
            val base = filledSitemapRecipe(origin(server))
            val pages = base.history as History.Pages
            val recipe = base.copy(
                history = pages.copy(
                    parse = HistoryParse.Given(
                        (pages.parse as HistoryParse.Given).parse.copy(titleFromUrl = false)
                    )
                )
            )

            val first = runner.history(recipe, "examiner", null, listId = "main")
                as ListResult.Page
            val second = runner.history(recipe, "examiner", first.next, listId = "main")
                as ListResult.Page

            assertEquals(3, first.items.size)
            assertEquals(3, second.items.size)
            assertEquals(6, (first.items + second.items).map { it.url }.distinct().size)

            // A new runner has none of the stories the first one still held in memory.
            val restarted = listRunner(fetcher(clock), clock = time)
            val third = restarted.history(recipe, "examiner", second.next, listId = "main")
                as ListResult.Page

            assertEquals(
                (1..9).map { "a$it" },
                (first.items + second.items + third.items).map { it.url.substringAfterLast('/') }
            )
        }

    @Test
    fun `a filled single sitemap returns its stories in order across slices`() = runBlocking {
        val newest = Instant.parse("2026-12-03T00:00:00Z")
        val server = server { request, origin ->
            if (request.url.encodedPath == "/sitemap-posts.xml") {
                xmlAnswer(storySitemap(origin, "a", 60, newest))
            } else {
                val name = request.url.encodedPath.substringAfterLast('/')
                htmlAnswer(storyPage("Filled $name"))
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val base = filledSitemapRecipe(origin(server))
        val baseHistory = base.history as History.Pages
        val recipe = base.copy(
            history = baseHistory.copy(
                parse = HistoryParse.Given(
                    (baseHistory.parse as HistoryParse.Given).parse.copy(titleFromUrl = false)
                )
            )
        )

        val first = page(runner.history(recipe, "examiner"))
        assertEquals((1..10).map { "Filled a$it" }, first.items.map { it.title })

        val second = page(runner.history(recipe, "examiner", first.next))
        assertEquals((11..20).map { "Filled a$it" }, second.items.map { it.title })

        val third = page(runner.history(recipe, "examiner", second.next))
        assertEquals((21..30).map { "Filled a$it" }, third.items.map { it.title })
    }

    @Test
    fun `a gone story page is rejected so the sitemap place moves past it`() = runBlocking {
        val newest = Instant.parse("2026-12-03T00:00:00Z")
        val server = server { request, origin ->
            when (request.url.encodedPath) {
                "/sitemap-posts.xml" -> xmlAnswer(storySitemap(origin, "a", 3, newest))
                "/articles/a1" -> MockResponse.Builder().code(404).build()
                else -> htmlAnswer(storyPage("Filled"))
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = filledSitemapRecipe(origin(server))

        val first = page(runner.history(recipe, "examiner"))
        assertEquals(3, first.items.size)
        assertEquals("gone", first.items[0].rejected)
        assertFalse(first.items[0].filled)
        assertTrue(first.items[1].filled)
        assertTrue(first.items[2].filled)
        assertNull(first.next)
    }

    @Test
    fun `link rule rejections keep their keys and never end a json list`() = runBlocking {
        val server = server { _, origin -> jsonAnswer(newswireOlder(origin)) }
        val runner = listRunner(fetcher(clock), clock = clock)
        val base = loadedRecipe("newswire-en", origin(server))
        val pages = base.history as History.Pages
        val recipe = base.copy(
            history = pages.copy(links = listOf(LinkOp(drop = RecipePattern("/news/"))))
        )
        val coverage = ListCoverage(
            "main",
            listOf(CoverageRange(listId = "main", newestAt = now(), oldestAt = now()))
        )
        val rules = HistoryRules(
            pager = HistoryPager.Time(Duration.ofSeconds(1), hasTies = true),
            pageSize = 50,
            zone = ZoneId.of("Asia/Colombo")
        )

        val step = recordHistory(coverage, rules, now(), storedAhead = 0) { cursor ->
            runner.history(recipe, "newswire", cursor, listId = "main")
        }

        assertEquals(StepStatus.More, step.status)
        assertEquals(2, step.items.size)
        assertTrue(step.items.all { it.rejected == "link_rule" })
        assertTrue(step.items.all { it.keys.isNotEmpty() })
        assertTrue(step.items.all { it.time != null })
        assertEquals(
            Instant.parse("2026-12-03T08:00:00Z"),
            step.coverage.top?.oldestAt
        )
    }

    @Test
    fun `latest with only link rule rejections is no items`() = runBlocking {
        val server = server { _, origin -> jsonAnswer(newswireOlder(origin)) }
        val runner = listRunner(fetcher(clock), clock = clock)
        val base = loadedRecipe("newswire-en", origin(server))
        val listing = base.latest as Listing.Own
        val recipe = base.copy(
            latest = listing.copy(links = listOf(LinkOp(drop = RecipePattern("/news/"))))
        )

        val result = runner.latest(recipe, "newswire", lane = Lane.BACKGROUND)
        assertTrue(result is ListResult.Failed)
        assertEquals(FailureKind.NO_ITEMS, (result as ListResult.Failed).kind)
    }

    @Test
    fun `a parsed sitemap remainder keeps only the stories still unread`() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val server = server { request, origin ->
            recorded += request
            xmlAnswer(
                storySitemap(origin, "a", 60, Instant.parse("2026-12-03T00:00:00Z"))
            )
        }
        val store = MemorySitemapRemainderStore()
        val runner = ListRunnerImpl(
            http = fetcher(clock),
            renderer = RecordingRenderer(),
            dates = ListRunnerTestDates.factory,
            clock = clock,
            remainders = store
        )
        val recipe = sitemapRecipe(origin(server), "/sitemap-posts.xml")

        val first = page(runner.history(recipe, "examiner"))
        assertEquals(50, first.items.size)
        val stored = store.read("examiner::main", now())
        assertTrue(stored is SitemapRemainder)
        assertEquals(10, (stored as SitemapRemainder).stories?.size)
        assertEquals(50, stored.offset)

        val beforeSecond = recorded.size
        val second = page(runner.history(recipe, "examiner", first.next))
        assertEquals(10, second.items.size)
        assertEquals(beforeSecond, recorded.size)
    }

    @Test
    fun `a failed sitemap fill is deferred while later stories advance`() = runBlocking {
        var articleRequests = 0
        var failedUrl: String? = null
        val articlePaths = mutableListOf<String>()
        val server = server { request, origin ->
            when {
                request.url.encodedPath == "/sitemap-posts.xml" ->
                    xmlAnswer(storySitemap(origin, "a", 60, Instant.parse("2026-12-03T00:00:00Z")))

                request.url.encodedPath.startsWith("/articles/") -> {
                    articleRequests++
                    articlePaths += request.url.encodedPath
                    if (articleRequests == 4) {
                        failedUrl = request.url.encodedPath
                        MockResponse.Builder().code(503).build()
                    } else {
                        htmlAnswer(storyPage("Filled ${request.url.encodedPath}"))
                    }
                }

                else -> MockResponse.Builder().code(404).build()
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val base = filledSitemapRecipe(origin(server))
        val baseHistory = base.history as History.Pages
        val recipe = base.copy(
            history = baseHistory.copy(
                parse = HistoryParse.Given(
                    (baseHistory.parse as HistoryParse.Given).parse.copy(titleFromUrl = false)
                )
            )
        )

        val first = page(runner.history(recipe, "examiner"))
        assertTrue(failedUrl != null)
        assertEquals(10, first.items.size)
        assertTrue(first.items.all { it.filled && it.title.isNotBlank() })
        assertEquals(Cursor.Segments(origin(server) + "/sitemap-posts.xml", 10), first.next)

        val second = page(runner.history(recipe, "examiner", first.next))
        assertEquals(10, second.items.size)
        assertTrue(second.items.all { it.filled && it.title.isNotBlank() })
        assertEquals(Cursor.Segments(origin(server) + "/sitemap-posts.xml", 20), second.next)

        var cursor = second.next
        var retried = false
        repeat(8) {
            if (cursor == null || retried) return@repeat
            val next = page(runner.history(recipe, "examiner", cursor))
            assertTrue(next.items.all { it.filled && it.title.isNotBlank() })
            if (articlePaths.count { it == failedUrl } > 1) retried = true
            cursor = next.next
        }
        assertTrue(retried)
    }

    @Test
    fun `a duplicate before an unfilled sitemap story keeps the later story`() = runBlocking {
        val server = server { request, origin ->
            when {
                request.url.encodedPath == "/sitemap-posts.xml" -> xmlAnswer(
                    """
                    <urlset>
                      <url><loc>$origin/articles/a-one</loc></url>
                      <url><loc>$origin/articles/a-one</loc></url>
                      <url><loc>$origin/articles/b-two</loc></url>
                    </urlset>
                    """.trimIndent()
                )

                request.url.encodedPath.startsWith("/articles/") ->
                    htmlAnswer(storyPage("Filled ${request.url.encodedPath}"))

                else -> MockResponse.Builder().code(404).build()
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val base = filledSitemapRecipe(origin(server))
        val pages = base.history as History.Pages
        val recipe = base.copy(
            history = pages.copy(
                parse = HistoryParse.Given(
                    (pages.parse as HistoryParse.Given).parse.copy(titleFromUrl = false)
                ),
                fill = pages.fill?.map { fill ->
                    if (fill is xyz.navinda.ceylonnews.ingest.recipe.Fill.FromPage) {
                        fill.copy(max = 1)
                    } else {
                        fill
                    }
                }
            )
        )

        val first = page(runner.history(recipe, "examiner"))
        assertEquals(
            listOf("/articles/a-one"),
            first.items.map { it.url.substringAfter(origin(server)) }
        )
        assertEquals(Cursor.Segments(origin(server) + "/sitemap-posts.xml", 2), first.next)

        val second = page(runner.history(recipe, "examiner", first.next))
        assertEquals(1, second.items.size)
        assertTrue(second.items.single().url.endsWith("/articles/b-two"))
        assertTrue(second.items.single().filled)
    }

    @Test
    fun `a sitemap story that cannot be filled eventually advances to the end`() = runBlocking {
        val server = server { request, origin ->
            if (request.url.encodedPath == "/sitemap-posts.xml") {
                xmlAnswer(
                    "<urlset><url><loc>$origin/articles/never-fills</loc></url></urlset>"
                )
            } else {
                MockResponse.Builder().code(503).build()
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val base = filledSitemapRecipe(origin(server))
        val pages = base.history as History.Pages
        val recipe = base.copy(
            history = pages.copy(
                parse = HistoryParse.Given(
                    (pages.parse as HistoryParse.Given).parse.copy(titleFromUrl = false)
                )
            )
        )

        val first = page(runner.history(recipe, "examiner"))
        assertTrue(first.items.isEmpty())
        assertEquals(Cursor.Segments(origin(server) + "/sitemap-posts.xml", 0), first.next)

        var cursor = first.next
        var end: ListResult.Page? = null
        repeat(60) {
            if (cursor == null) return@repeat
            val next = page(runner.history(recipe, "examiner", cursor))
            cursor = next.next
            if (next.end != null) end = next
        }
        assertNull(cursor)
        assertEquals(EndReason.SEGMENTS_ENDED, end?.end?.reason)
    }

    @Test
    fun `the history walk extends coverage through the runner`() = runBlocking {
        val server = server { request, origin ->
            if (request.url.queryParameter("before") == "2026-12-04T10:00:01Z") {
                jsonAnswer(newswireOlder(origin))
            } else {
                jsonAnswer(newswireLatest(origin))
            }
        }
        val runner = listRunner(fetcher(clock), clock = clock)
        val recipe = loadedRecipe("newswire-en", origin(server))
        val coverage = ListCoverage(
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = now(),
                    oldestAt = Instant.parse("2026-12-04T10:00:00Z")
                )
            )
        )
        val rules = HistoryRules(
            pager = HistoryPager.Time(Duration.ofSeconds(1), hasTies = true),
            pageSize = 50,
            zone = ZoneId.of("Asia/Colombo")
        )

        val step = recordHistory(coverage, rules, now(), storedAhead = 0) { cursor ->
            runner.history(recipe, "newswire", cursor, listId = "main")
        }

        assertEquals(StepStatus.More, step.status)
        assertEquals(2, step.items.size)
        assertEquals(
            Instant.parse("2026-12-03T08:00:00Z"),
            step.coverage.top?.oldestAt
        )
        assertEquals(
            Cursor.Time(before = Instant.parse("2026-12-03T08:00:01Z")),
            step.coverage.top?.cursor
        )
    }

    @Test
    fun `a stored sitemap remainder is kept for one day`() {
        val store = MemorySitemapRemainderStore()
        val at = now()
        val value = SitemapRemainder(
            answerNow = at,
            storedAt = at,
            segment = "https://example.test/sitemap-1.xml"
        )
        store.write("examiner::main", value)
        assertEquals(value, store.read("examiner::main", at.plus(Duration.ofHours(23))))
        assertNull(store.read("examiner::main", at.plus(Duration.ofHours(24).plusSeconds(1))))
    }

    private fun now(): Instant = clock.instant()

    private fun page(result: ListResult): ListResult.Page {
        assertTrue("Expected a page but got $result", result is ListResult.Page)
        return result as ListResult.Page
    }

    private fun origin(server: MockWebServer): String =
        server.url("").toString().removeSuffix("/")

    private fun server(answer: (RecordedRequest, String) -> MockResponse): MockWebServer {
        val server = MockWebServer()
        server.useHttps(TestTls.serverSocketFactory)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val origin = request.url.newBuilder()
                    .encodedPath("/")
                    .query(null)
                    .build()
                    .toString()
                    .removeSuffix("/")
                return answer(request, origin)
            }
        }
        server.start()
        servers += server
        return server
    }

    private fun newsfirstRecipe(origin: String): Recipe {
        val base = loadedRecipe("newsfirst-en", origin)
        val pages = base.history as History.Pages
        val given = pages.parse as HistoryParse.Given
        return base.copy(
            history = pages.copy(
                parse = HistoryParse.Given(given.parse.copy(base = "$origin/"))
            )
        )
    }

    private fun sitemapRecipe(origin: String, path: String): Recipe {
        val base = loadedRecipe("the-examiner-en", origin)
        val pages = base.history as History.Pages
        return base.copy(
            history = pages.copy(
                fetch = Fetch(url = origin + path),
                fill = null,
                pager = Pager.Segments()
            )
        )
    }

    private fun filledSitemapRecipe(origin: String): Recipe {
        val base = loadedRecipe("the-examiner-en", origin)
        val pages = base.history as History.Pages
        return base.copy(
            history = pages.copy(
                fetch = Fetch(url = "$origin/sitemap-posts.xml"),
                pager = Pager.Segments()
            )
        )
    }

    private fun storyPage(title: String): String = """
        <html><head><meta property="og:title" content="$title"></head>
        <body></body></html>
    """.trimIndent()

    private fun newswireLatest(origin: String): String = """
        [
          {
            "id": 101,
            "link": "$origin/news/one",
            "title": {"rendered": "Wire one"},
            "date_gmt": "2026-12-04T09:00:00"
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

    private fun firestorePage(origin: String): String {
        val at = "2026-12-03T10:00:00Z"
        fun document(id: String): String = """
            {
              "document": {
                "name": "projects/the-morning-39270/databases/(default)/documents/articles/$id",
                "fields": {
                  "title": {"stringValue": "Morning $id"},
                  "meta": {"mapValue": {"fields": {
                    "createdAt": {"timestampValue": "$at"}
                  }}},
                  "content": {"stringValue": "<p>Body</p>"}
                }
              }
            }
        """.trimIndent()
        return "[${document("m1")},${document("m2")}]"
    }

    private val newsFirstPage: String = """
        {
          "postResponseDto": [
            ${newsFirstStory(11)},
            ${newsFirstStory(12)},
            ${newsFirstStory(13)}
          ]
        }
    """.trimIndent()

    private fun newsFirstStory(id: Int): String = """
        {
          "id": $id,
          "post_url": "/news/story-$id",
          "title": {"rendered": "Page story $id"},
          "excerpt": {"rendered": "Teaser $id"},
          "date_gmt": "2026-12-03T10:00:00",
          "content": {"rendered": "<p>Body</p>"}
        }
    """.trimIndent()

    private fun offsetPage(offset: Int): String = """
        <html><body>
          <article class="cat-list-item">
            <div class="cat-list-text">
              <h3><a href="/news/offset-$offset-a">Offset $offset one</a></h3>
              <p class="cat-item-teaser">Teaser</p>
            </div>
          </article>
          <article class="cat-list-item">
            <div class="cat-list-text">
              <h3><a href="/news/offset-$offset-b">Offset $offset two</a></h3>
              <p class="cat-item-teaser">Teaser</p>
            </div>
          </article>
        </body></html>
    """.trimIndent()

    private fun datePage(path: String): String {
        val day = path.removePrefix("/").substringBefore('/')
        return """
            <html><body>
              <div class="post">
                <h2 class="entry_title">
                  <a href="/$day/news/story-12345.html">Sunday story</a>
                </h2>
                <p>Teaser</p>
              </div>
            </body></html>
        """.trimIndent()
    }

    private fun indexSitemap(origin: String): String = """
        <sitemapindex>
          <sitemap><loc>$origin/sitemap-3.xml</loc></sitemap>
          <sitemap><loc>$origin/sitemap-1.xml</loc></sitemap>
        </sitemapindex>
    """.trimIndent()

    private fun segmentIndexSitemap(origin: String, numbers: List<Int>): String = buildString {
        append("<sitemapindex>")
        for (number in numbers) append("<sitemap><loc>$origin/sitemap-$number.xml</loc></sitemap>")
        append("</sitemapindex>")
    }

    private fun unorderedIndexSitemap(origin: String): String = """
        <sitemapindex>
          <sitemap><loc>$origin/alpha.xml</loc></sitemap>
          <sitemap><loc>$origin/beta.xml</loc></sitemap>
        </sitemapindex>
    """.trimIndent()

    private fun storySitemap(origin: String, prefix: String, count: Int, newest: Instant): String =
        buildString {
            append("<urlset>")
            for (number in count downTo 1) {
                val at = newest.plusSeconds((count - number).toLong())
                append("<url><loc>$origin/articles/$prefix$number</loc>")
                append("<lastmod>$at</lastmod></url>")
            }
            append("</urlset>")
        }

    private fun daySitemap(origin: String): String = """
        <urlset>
          <url><loc>$origin/articles/day1</loc><lastmod>2026-12-04</lastmod></url>
          <url><loc>$origin/articles/day2</loc><lastmod>2026-12-03</lastmod></url>
          <url><loc>$origin/articles/day3</loc><lastmod>2026-12-02</lastmod></url>
        </urlset>
    """.trimIndent()
}

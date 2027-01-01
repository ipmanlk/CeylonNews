package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.catalog.CatalogInstall
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.catalog.cleanPendingCards
import xyz.navinda.ceylonnews.data.catalog.pendingCards
import xyz.navinda.ceylonnews.ingest.recipe.Card
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.TextOp

/**
 * Content breaks after launch, on a real test database. A fixed card recipe repairs the
 * stored titles from their own copies, with no list request. A fixed filter lets a story
 * the old recipe hid in at its own time, between the stories around it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class ContentBreakDrillsTest : FeedTestBase() {

    @Test
    fun `a fixed card recipe repairs stored titles without a list request`() = runTest {
        val broken = ownRecipe(covers = listOf("main"))
        val fixed = broken.copy(
            card = Card(title = listOf(TextOp(cutEnd = RecipePattern("""\s*\|\s*Daily Ledger"""))))
        )
        val catalog = loadCatalog(broken)
        var listRequests = 0
        val lists = StubLists(
            latestAnswer = {
                listRequests++
                pageAnswer(
                    items = listOf(
                        storyItem(
                            HARBOUR,
                            at = TEST_NOW.minusSeconds(3600),
                            title = "Harbour road reopens | Daily Ledger"
                        )
                    )
                )
            }
        )
        service(lists, catalog = catalog).refresh(RefreshRequest())
        assertEquals(1, listRequests)
        assertEquals(
            "Harbour road reopens | Daily Ledger",
            database.storedStories().getValue(HARBOUR).title
        )

        val installed = catalog.install(
            signedBundle(2, fixed, hashes = catalogHashes(card = "card-2"))
        )
        assertTrue(installed is CatalogInstall.Activated)
        assertEquals(1, catalog.pendingCards(TEST_PIPELINE))

        val cleaned = catalog.cleanPendingCards()

        assertEquals(1, cleaned)
        assertEquals(0, catalog.pendingCards(TEST_PIPELINE))
        assertEquals("Harbour road reopens", database.storedStories().getValue(HARBOUR).title)
        assertEquals(1, listRequests)
    }

    @Test
    fun `a missed story takes its place in the open feed once a different filter is installed`() =
        runTest {
            val hidingFilter = listRecipe(links = """{"keep": "/news/"}""")
            val fixedFilter = listRecipe(links = """{"drop": "/partner/"}""")
            val catalog = loadCatalog(hidingFilter)
            val rig = SessionRig(
                database,
                clock,
                catalog,
                realListRunner(database, clock, fakePublisher { newsPage })
            )
            rig.refresh.refresh(RefreshRequest())
            val handle = rig.sessions(backgroundScope).open(feedRequest())
            try {
                val ids = database.storedStories().mapValues { it.value.articleId }
                assertEquals(listOf(ids.getValue(PORT), ids.getValue(HARBOUR)), handle.visibleIds())

                val installed = catalog.install(
                    signedBundle(2, fixedFilter, hashes = catalogHashes(latest = "latest-2"))
                )
                assertTrue(installed is CatalogInstall.Activated)

                clock.advance(31)
                rig.refresh.refresh(RefreshRequest(force = true))
                handle.syncArrivals()
                val after = database.storedStories().mapValues { it.value.articleId }
                assertEquals(
                    listOf(after.getValue(PORT), after.getValue(HARBOUR)),
                    handle.visibleIds()
                )
                assertEquals(1, handle.state.value.heldCount)

                handle.releaseHeld()
                assertEquals(
                    listOf(after.getValue(PORT), after.getValue(BUS), after.getValue(HARBOUR)),
                    handle.visibleIds()
                )
            } finally {
                handle.close()
            }
        }

    /** The newest list of the publisher: two stories under /news/ and one under /live/ and /partner/. */
    private val newsPage = page(
        "<article class=\"story\"><a href=\"$HARBOUR\">" +
            "<h2>Harbour road reopens after repairs</h2></a>" +
            "<time datetime=\"2026-12-26T03:30:00Z\">3 hours ago</time></article>\n" +
            "<article class=\"story\"><a href=\"https://ada.example/live/202-bus-lanes\">" +
            "<h2>City council approves new bus lanes</h2></a>" +
            "<time datetime=\"2026-12-26T04:30:00Z\">2 hours ago</time></article>\n" +
            "<article class=\"story\"><a href=\"$PORT\">" +
            "<h2>Port reports record week for containers</h2></a>" +
            "<time datetime=\"2026-12-26T05:30:00Z\">1 hour ago</time></article>\n" +
            "<article class=\"story\"><a href=\"https://ada.example/partner/offer-1\">" +
            "<h2>Partner offer: fuel card</h2></a>" +
            "<time datetime=\"2026-12-26T05:45:00Z\">45 minutes ago</time></article>"
    )

    private fun page(body: String): String =
        "<!doctype html><html><head><meta charset=\"utf-8\"><title>News</title></head>" +
            "<body><main>$body</main></body></html>"

    /** A finished recipe for the newest list, with the given link rule and no older stories. */
    private fun listRecipe(links: String): Recipe = RecipeJson.format.decodeFromString(
        Recipe.serializer(),
        """
        {
          "site": {"domains": ["ada.example"], "timezone": "Asia/Colombo"},
          "dates": {"formats": [], "zones": {}, "order": "dmy"},
          "words": "words-en",
          "browser": {},
          "latest": {
            "fetch": {"via": ["http"], "url": "https://ada.example/news/"},
            "parse": {
              "as": "html",
              "items": "article.story",
              "url": {"css": "a", "attr": "href"},
              "title": {"css": "h2"},
              "time": {"css": "time", "attr": "datetime"}
            },
            "links": [$links]
          },
          "history": {"none": "No older list is available"},
          "card": {},
          "article": {
            "from": [{"as": "page", "fetch": {"via": ["http"], "url": "{url}"}}],
            "body": [{"css": "article", "text": "html"}]
          }
        }
        """.trimIndent()
    )

    private companion object {
        const val HARBOUR = "https://ada.example/news/201-harbour-road"
        const val BUS = "https://ada.example/live/202-bus-lanes"
        const val PORT = "https://ada.example/news/203-port-week"
    }
}

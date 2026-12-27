package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.catalog.CatalogInstall
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.catalog.cleanPendingCards
import xyz.navinda.ceylonnews.data.catalog.pendingCards
import xyz.navinda.ceylonnews.ingest.recipe.Card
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
    private val harbour = "https://ada.example/news/201-harbour-road"
    private val bus = "https://ada.example/news/202-bus-lanes"
    private val port = "https://ada.example/news/203-port-week"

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
                            harbour,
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
            database.storedStories().getValue(harbour).title
        )

        val installed = catalog.install(
            signedBundle(2, fixed, hashes = catalogHashes(card = "card-2"))
        )
        assertTrue(installed is CatalogInstall.Activated)
        assertEquals(1, catalog.pendingCards(TEST_PIPELINE))

        val cleaned = catalog.cleanPendingCards()

        assertEquals(1, cleaned)
        assertEquals(0, catalog.pendingCards(TEST_PIPELINE))
        assertEquals("Harbour road reopens", database.storedStories().getValue(harbour).title)
        assertEquals(1, listRequests)
    }

    @Test
    fun `a missed story appears between its neighbours once the fixed filter is installed`() =
        runTest {
            val hidingRecipe = ownRecipe(covers = listOf("main"))
            val catalog = loadCatalog(hidingRecipe)
            val before = StubLists(
                latestAnswer = {
                    pageAnswer(
                        items = listOf(
                            storyItem(harbour, at = TEST_NOW.minusSeconds(3 * 3600)),
                            storyItem(
                                bus,
                                at = TEST_NOW.minusSeconds(2 * 3600),
                                rejected = "link does not match keep"
                            ),
                            storyItem(port, at = TEST_NOW.minusSeconds(3600))
                        )
                    )
                }
            )
            service(before, catalog = catalog).refresh(RefreshRequest())
            assertEquals(2, database.articleDao().countInPipeline(TEST_PIPELINE))
            assertNull(database.storedStories()[bus])

            val installed = catalog.install(
                signedBundle(2, hidingRecipe, hashes = catalogHashes(latest = "latest-2"))
            )
            assertTrue(installed is CatalogInstall.Activated)

            clock.advance(31)
            val after = StubLists(
                latestAnswer = {
                    pageAnswer(
                        items = listOf(
                            storyItem(harbour, at = TEST_NOW.minusSeconds(3 * 3600)),
                            storyItem(bus, at = TEST_NOW.minusSeconds(2 * 3600)),
                            storyItem(port, at = TEST_NOW.minusSeconds(3600))
                        )
                    )
                }
            )
            service(after, catalog = catalog).refresh(RefreshRequest(force = true))

            assertEquals(3, database.articleDao().countInPipeline(TEST_PIPELINE))
            val order = database.feedDao().readStories(listOf(TEST_PIPELINE))
                .sortedBy { it.sortAt }
                .map { it.url }
            assertEquals(listOf(harbour, bus, port), order)
            val sortAt = database.feedDao().readStories(listOf(TEST_PIPELINE))
                .associate { it.url to it.sortAt }
            assertEquals(TEST_NOW.minusSeconds(2 * 3600).toEpochMilli(), sortAt.getValue(bus))
        }
}

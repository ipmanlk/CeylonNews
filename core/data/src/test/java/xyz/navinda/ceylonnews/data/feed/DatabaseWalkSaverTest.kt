package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage
import xyz.navinda.ceylonnews.ingest.timeline.SaveAnswer

/** The walker's saving path against a real store. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class DatabaseWalkSaverTest : FeedTestBase() {
    private val saver: DatabaseWalkSaver
        get() = DatabaseWalkSaver(
            database = database,
            catalog = checkNotNull(catalog),
            clock = clock
        )

    private lateinit var catalog: xyz.navinda.ceylonnews.data.catalog.CatalogStore

    private suspend fun load(): DatabaseWalkSaver {
        catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        return saver
    }

    @Test
    fun `a first newest answer saves the story and the coverage it proves`() = runTest {
        val walker = load()
        val item = storyItem("https://ada.example/one", at = TEST_NOW.minusSeconds(60))
        val coverage = ListCoverage("main").recordLatest(
            startedAt = TEST_NOW,
            page = coveragePage(listOf(item)),
            slack = Duration.ZERO
        )

        val answer = walker.save(
            pipelineId = TEST_PIPELINE,
            listId = "main",
            from = ListCoverage("main"),
            coverage = coverage,
            items = listOf(item)
        )

        assertEquals(SaveAnswer.Saved, answer)
        assertEquals(1, database.articleDao().countInPipeline(TEST_PIPELINE))
        assertNotNull(database.storedStories()["https://ada.example/one"])
        val saved = CoverageStore(database).loadList(TEST_PIPELINE, "main")
        assertEquals(coverage, saved)
    }

    @Test
    fun `a re-seen story keeps its stored place when an older page lists it again`() = runTest {
        val walker = load()
        val item = storyItem("https://ada.example/one", at = TEST_NOW.minusSeconds(60))
        val first = ListCoverage("main").recordLatest(
            startedAt = TEST_NOW,
            page = coveragePage(listOf(item)),
            slack = Duration.ZERO
        )
        walker.save(
            pipelineId = TEST_PIPELINE,
            listId = "main",
            from = ListCoverage("main"),
            coverage = first,
            items = listOf(item)
        )
        val stored = checkNotNull(database.storedStories()["https://ada.example/one"])

        val older = storyItem(
            "https://ada.example/one",
            at = TEST_NOW.minusSeconds(3600),
            title = "An updated headline"
        )
        val answer = walker.save(
            pipelineId = TEST_PIPELINE,
            listId = "main",
            from = first,
            coverage = first.extendedTo(TEST_NOW.minusSeconds(3600)),
            items = listOf(older)
        )

        assertEquals(SaveAnswer.Saved, answer)
        assertEquals(1, database.articleDao().countInPipeline(TEST_PIPELINE))
        val again = checkNotNull(database.storedStories()["https://ada.example/one"])
        assertEquals(stored.sortAt, again.sortAt)
        assertEquals(stored.firstSeenAt, again.firstSeenAt)
        assertEquals(stored.rowId, again.rowId)
    }

    @Test
    fun `case 11 an old story re-dated to today keeps its place and is stored once`() = runTest {
        val walker = load()
        val old = storyItem("https://ada.example/old", at = TEST_NOW.minusSeconds(3 * 86_400L))
        val first = ListCoverage("main").recordLatest(
            startedAt = TEST_NOW,
            page = coveragePage(listOf(old)),
            slack = Duration.ZERO
        )
        walker.save(
            pipelineId = TEST_PIPELINE,
            listId = "main",
            from = ListCoverage("main"),
            coverage = first,
            items = listOf(old)
        )
        val stored = checkNotNull(database.storedStories()["https://ada.example/old"])

        val redated = storyItem("https://ada.example/old", at = TEST_NOW.minusSeconds(60))
        val answer = walker.save(
            pipelineId = TEST_PIPELINE,
            listId = "main",
            from = first,
            coverage = first.recordLatest(
                startedAt = TEST_NOW,
                page = coveragePage(listOf(redated)),
                slack = Duration.ZERO
            ),
            items = listOf(redated)
        )

        assertEquals(SaveAnswer.Saved, answer)
        assertEquals(1, database.articleDao().countInPipeline(TEST_PIPELINE))
        val again = checkNotNull(database.storedStories()["https://ada.example/old"])
        assertEquals(stored.rowId, again.rowId)
        assertEquals(stored.sortAt, again.sortAt)
    }

    @Test
    fun `another write that moved the list wins and the walk reports its coverage`() = runTest {
        val walker = load()
        val item = storyItem("https://ada.example/one", at = TEST_NOW.minusSeconds(60))
        val first = ListCoverage("main").recordLatest(
            startedAt = TEST_NOW,
            page = coveragePage(listOf(item)),
            slack = Duration.ZERO
        )
        walker.save(
            pipelineId = TEST_PIPELINE,
            listId = "main",
            from = ListCoverage("main"),
            coverage = first,
            items = listOf(item)
        )
        val from = checkNotNull(walker.coverage(TEST_PIPELINE, "main"))

        val later = TEST_NOW.plusSeconds(30)
        val moved = first.recordLatest(
            startedAt = later,
            page = coveragePage(listOf(item.copy(url = "https://ada.example/two"))),
            slack = Duration.ZERO
        )
        CoverageStore(database).saveList(TEST_PIPELINE, "main", moved.ranges, later.toEpochMilli())

        val newItem = storyItem("https://ada.example/three", at = later.minusSeconds(10))
        val answer = walker.save(
            pipelineId = TEST_PIPELINE,
            listId = "main",
            from = from,
            coverage = from,
            items = listOf(newItem)
        )

        assertTrue(answer is SaveAnswer.Changed)
        val changed = answer as SaveAnswer.Changed
        assertEquals(moved.top?.newestAt, changed.coverage.top?.newestAt)
        assertTrue(database.storedStories().containsKey("https://ada.example/three"))
        assertEquals(
            moved.ranges,
            CoverageStore(database).loadList(TEST_PIPELINE, "main").ranges
        )
    }

    @Test
    fun `a recipe change after reading coverage makes the save stale`() = runTest {
        val walker = load()
        val item = storyItem("https://ada.example/one", at = TEST_NOW.minusSeconds(60))
        val first = ListCoverage("main").recordLatest(
            startedAt = TEST_NOW,
            page = coveragePage(listOf(item)),
            slack = Duration.ZERO
        )
        walker.save(
            pipelineId = TEST_PIPELINE,
            listId = "main",
            from = ListCoverage("main"),
            coverage = first,
            items = listOf(item)
        )
        val from = checkNotNull(walker.coverage(TEST_PIPELINE, "main"))

        catalog.install(
            signedBundle(
                2,
                ownRecipe(covers = listOf("main")),
                hashes = catalogHashes(latest = "latest-2")
            )
        )

        val newItem = storyItem("https://ada.example/two", at = TEST_NOW.minusSeconds(30))
        val answer = walker.save(
            pipelineId = TEST_PIPELINE,
            listId = "main",
            from = from,
            coverage = from,
            items = listOf(newItem)
        )

        assertTrue(answer is SaveAnswer.Changed)
        assertFalse(database.storedStories().containsKey("https://ada.example/two"))
    }

    @Test
    fun `a recipe change between two saves of one step makes the second stale`() = runTest {
        val walker = load()
        val item = storyItem("https://ada.example/one", at = TEST_NOW.minusSeconds(60))
        val first = ListCoverage("main").recordLatest(
            startedAt = TEST_NOW,
            page = coveragePage(listOf(item)),
            slack = Duration.ZERO
        )
        suspend fun save(url: String, from: ListCoverage) = walker.save(
            pipelineId = TEST_PIPELINE,
            listId = "main",
            from = from,
            coverage = first,
            items = listOf(storyItem(url, at = TEST_NOW.minusSeconds(60)))
        )
        walker.coverage(TEST_PIPELINE, "main")
        assertEquals(SaveAnswer.Saved, save("https://ada.example/one", ListCoverage("main")))

        catalog.install(
            signedBundle(
                2,
                ownRecipe(covers = listOf("main")),
                hashes = catalogHashes(latest = "latest-2")
            )
        )

        assertTrue(save("https://ada.example/two", first) is SaveAnswer.Changed)
        assertFalse(database.storedStories().containsKey("https://ada.example/two"))

        // The next step reads coverage again and saves under the new recipe.
        val next = walker.coverage(TEST_PIPELINE, "main") ?: ListCoverage("main")
        save("https://ada.example/three", next)
        assertTrue(database.storedStories().containsKey("https://ada.example/three"))
    }

    @Test
    fun `a list without stored rows has no coverage to read`() = runTest {
        val walker = load()

        assertEquals(null, walker.coverage(TEST_PIPELINE, "main"))
        assertFalse(database.coverageDao().rangeCount(TEST_PIPELINE, "main") > 0)
    }

    @Test
    fun `a stale walk save discards raw files prepared before the transaction`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val store = rawStore()
        val walker = DatabaseWalkSaver(database, catalog, clock, store)
        val firstItem = storyItem("https://ada.example/one", at = TEST_NOW.minusSeconds(60))
        val first = ListCoverage("main").recordLatest(
            startedAt = TEST_NOW,
            page = coveragePage(listOf(firstItem)),
            slack = Duration.ZERO
        )
        walker.save(TEST_PIPELINE, "main", ListCoverage("main"), first, listOf(firstItem))
        val from = checkNotNull(walker.coverage(TEST_PIPELINE, "main"))
        catalog.install(
            signedBundle(
                2,
                ownRecipe(covers = listOf("main")),
                hashes = catalogHashes(latest = "latest-2")
            )
        )
        val url = "https://ada.example/two"
        val raw = RawArticle(
            url = url,
            finalUrl = url,
            content = "<p>filled page</p>",
            fetchedAt = TEST_NOW,
            answerNow = TEST_NOW
        )
        val item = storyItem(url, at = TEST_NOW.minusSeconds(30))
            .copy(rawArticle = raw)
        val answer = walker.save(
            pipelineId = TEST_PIPELINE,
            listId = "main",
            from = from,
            coverage = from,
            items = listOf(item)
        )

        assertTrue(answer is SaveAnswer.Changed)
        assertEquals(0, rawDirectory.listFiles().orEmpty().count { it.isFile })
        assertFalse(database.storedStories().containsKey(url))
    }
}

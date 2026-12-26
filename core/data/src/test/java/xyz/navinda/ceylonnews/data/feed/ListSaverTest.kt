package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.nio.charset.StandardCharsets
import java.time.Duration
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleContentBlock
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleSpan
import xyz.navinda.ceylonnews.ingest.engine.block.blocksJson
import xyz.navinda.ceylonnews.ingest.engine.time.StoryOrigin
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage

/** The shared saving path's coverage writes against a real store. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class ListSaverTest : FeedTestBase() {
    private val main = "main"

    private suspend fun seedAndMove(): ListCoverage {
        val early = TEST_NOW.minusSeconds(7200)
        val first = ListCoverage(main).recordLatest(
            startedAt = early,
            page = coveragePage(
                listOf(storyItem("https://ada.example/early", at = early.minusSeconds(60)))
            ),
            slack = Duration.ZERO
        )
        CoverageStore(database).saveList(TEST_PIPELINE, main, first.ranges, early.toEpochMilli())
        val from = CoverageStore(database).loadList(TEST_PIPELINE, main)

        val movedAt = TEST_NOW.minusSeconds(3600)
        val moved = from.recordLatest(
            startedAt = movedAt,
            page = coveragePage(
                listOf(storyItem("https://ada.example/moved", at = movedAt.minusSeconds(60)))
            ),
            slack = Duration.ZERO
        )
        CoverageStore(database).saveList(TEST_PIPELINE, main, moved.ranges, movedAt.toEpochMilli())
        return from
    }

    @Test
    fun `a newest answer applies to the ranges found when it is written`() = runTest {
        val from = seedAndMove()
        val saver = ListSaver(database, clock::nowMillis)

        saver.save(
            ListSavePlan(
                info = fallbackInfo(TEST_PIPELINE),
                pages = emptyList(),
                origin = StoryOrigin.LATEST,
                now = TEST_NOW,
                coverage = listOf(
                    CoverageWrite.Latest(
                        listId = main,
                        startedAt = TEST_NOW,
                        page = coveragePage(
                            listOf(
                                storyItem(
                                    "https://ada.example/later",
                                    at = TEST_NOW.minusSeconds(60)
                                )
                            )
                        ),
                        slack = Duration.ZERO
                    )
                ),
                from = mapOf(main to from)
            )
        )

        val saved = CoverageStore(database).loadList(TEST_PIPELINE, main)
        assertEquals(TEST_NOW, saved.top?.newestAt)
    }

    @Test
    fun `a not modified answer applies to the ranges found when it is written`() = runTest {
        val from = seedAndMove()
        val saver = ListSaver(database, clock::nowMillis)

        saver.save(
            ListSavePlan(
                info = fallbackInfo(TEST_PIPELINE),
                pages = emptyList(),
                origin = StoryOrigin.LATEST,
                now = TEST_NOW,
                coverage = listOf(CoverageWrite.NotModified(main, TEST_NOW)),
                from = mapOf(main to from)
            )
        )

        val saved = CoverageStore(database).loadList(TEST_PIPELINE, main)
        assertEquals(TEST_NOW, saved.top?.newestAt)
    }

    @Test
    fun `a prepared fill raw is written before the save and bound to the saved row`() = runTest {
        val store = rawStore()
        val saver = ListSaver(database, clock::nowMillis, store)
        val url = "https://ada.example/filled-page"
        val pageRaw = RawArticle(
            url = url,
            finalUrl = url,
            content = "<p>filled page body</p>",
            fetchedAt = TEST_NOW,
            answerNow = TEST_NOW
        )
        val item = storyItem(url).copy(rawArticle = pageRaw)
        val plan = ListSavePlan(
            info = fallbackInfo(TEST_PIPELINE),
            pages = listOf(PageItems(listOf(item), TEST_NOW)),
            origin = StoryOrigin.LATEST,
            now = TEST_NOW
        )

        val prepared = saver.prepare(plan)

        assertEquals(1, rawDirectory.listFiles().orEmpty().count { it.isFile })
        val outcome = saver.save(plan, prepared)
        prepared.commitCleanup()

        assertEquals(1, outcome.stats.stories)
        val row = checkNotNull(database.storedStories()[url])
        val entity = checkNotNull(database.articleContentDao().rawFor(row.rowId))
        assertEquals("page", entity.kind)
        assertTrue(store.exists(entity.file))
        assertEquals(pageRaw.content, store.load(entity)?.content)
        assertNull(store.load(entity)?.failure)
    }

    @Test
    fun `prepared inline and fill copies prefer the fill page and drop unused files`() = runTest {
        val store = rawStore()
        val saver = ListSaver(database, clock::nowMillis, store)
        val usedUrl = "https://ada.example/preferred"
        val unusedUrl = "https://ada.example/unused-inline"
        val pageRaw = RawArticle(
            url = usedUrl,
            finalUrl = usedUrl,
            content = "<p>fill page body</p>",
            fetchedAt = TEST_NOW,
            answerNow = TEST_NOW
        )
        val item = storyItem(usedUrl, inlineBody = "inline list body")
            .copy(rawArticle = pageRaw)
        val text = "inline list body"
        val blocks = listOf(
            ArticleContentBlock.Paragraph(listOf(ArticleSpan(text)))
        ).blocksJson().toString().toByteArray(StandardCharsets.UTF_8)
        val preparedBodies = listOf(
            PreparedBody(
                url = usedUrl,
                blocks = blocks,
                text = text,
                extractor = "inline",
                fetchedAt = TEST_NOW,
                raw = RawArticle(
                    url = usedUrl,
                    finalUrl = usedUrl,
                    inlineBody = text,
                    kind = ArticleAs.INLINE,
                    fetchedAt = TEST_NOW,
                    answerNow = TEST_NOW
                )
            ),
            PreparedBody(
                url = unusedUrl,
                blocks = blocks,
                text = text,
                extractor = "inline",
                fetchedAt = TEST_NOW,
                raw = RawArticle(
                    url = unusedUrl,
                    finalUrl = unusedUrl,
                    inlineBody = text,
                    kind = ArticleAs.INLINE,
                    fetchedAt = TEST_NOW,
                    answerNow = TEST_NOW
                )
            )
        )
        val plan = ListSavePlan(
            info = fallbackInfo(TEST_PIPELINE),
            pages = listOf(PageItems(listOf(item), TEST_NOW)),
            origin = StoryOrigin.LATEST,
            now = TEST_NOW,
            preparedBodies = preparedBodies
        )

        val prepared = saver.prepare(plan)

        assertEquals(2, rawDirectory.listFiles().orEmpty().count { it.isFile })
        val outcome = saver.save(plan, prepared)
        prepared.commitCleanup()

        assertEquals(1, outcome.stats.bodies)
        val row = checkNotNull(database.storedStories()[usedUrl])
        val entity = checkNotNull(database.articleContentDao().rawFor(row.rowId))
        assertEquals("page", entity.kind)
        assertEquals(pageRaw.content, store.load(entity)?.content)
        assertEquals(1, rawDirectory.listFiles().orEmpty().count { it.isFile })
        assertNull(database.storedStories()[unusedUrl])
    }

    @Test
    fun `an inline writer prepares raw files and discards refused copies`() = runTest {
        val store = rawStore()
        val writer = InlineBodyWriter(database, store)
        val url = "https://ada.example/inline-raw"
        val text = "inline raw text"
        val blocks = listOf(
            ArticleContentBlock.Paragraph(listOf(ArticleSpan(text)))
        ).blocksJson().toString().toByteArray(StandardCharsets.UTF_8)
        val body = PreparedBody(
            url = url,
            blocks = blocks,
            text = text,
            extractor = "inline",
            fetchedAt = TEST_NOW,
            raw = RawArticle(
                url = url,
                finalUrl = url,
                inlineBody = text,
                kind = ArticleAs.INLINE,
                fetchedAt = TEST_NOW,
                answerNow = TEST_NOW
            )
        )

        val prepared = writer.prepare(emptyList(), listOf(body), TEST_NOW)

        assertEquals(1, rawDirectory.listFiles().orEmpty().count { it.isFile })
        prepared.discardAll()
        assertEquals(0, rawDirectory.listFiles().orEmpty().count { it.isFile })
    }
}

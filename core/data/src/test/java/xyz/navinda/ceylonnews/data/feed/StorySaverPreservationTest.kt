package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.ArticleWriter
import xyz.navinda.ceylonnews.data.store.StoredKeys
import xyz.navinda.ceylonnews.data.store.testArticle
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind
import xyz.navinda.ceylonnews.ingest.engine.time.StoryOrigin

/** Saving a story again keeps fields the newer list answer did not carry. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class StorySaverPreservationTest : FeedTestBase() {
    private val url = "https://ada.example/story"
    private val publisherKey = ArticleKey("story-1", ArticleKeyKind.PUBLISHER)
    private val publishedAt = TEST_NOW.minusSeconds(900)

    private suspend fun seedStoredStory(): Long {
        val row = testArticle(
            articleId = "stored",
            pipelineId = TEST_PIPELINE,
            title = "Stored title",
            sortAt = publishedAt.toEpochMilli()
        ).copy(
            url = url,
            titleRaw = "Stored title raw",
            imageUrl = "https://img.example/stored.jpg",
            imageWidth = 1024,
            imageHeight = 768,
            publishedAt = publishedAt.toEpochMilli(),
            timePrecision = "exact",
            timeConfidence = 3,
            timeSource = "page",
            timeStatus = "exact",
            timeRaw = "Published time",
            timeZone = "UTC",
            placement = "exact",
            origin = "latest"
        )
        val saved = ArticleWriter(database).saveStory(
            row,
            listOf(
                StoredKeys.of(ArticleKey(url), TEST_PIPELINE),
                StoredKeys.of(publisherKey, TEST_PIPELINE)
            )
        )
        database.readHistoryDao().markRead(
            saved.rowId,
            TEST_NOW.minusSeconds(300).toEpochMilli(),
            0.25f
        )
        return saved.rowId
    }

    @Test
    fun `a list item without image or time keeps the stored ones and read state`() = runTest {
        val rowId = seedStoredStory()
        val item = storyItem(url, at = null, title = "Updated title", image = null).copy(
            keys = listOf(ArticleKey(url), publisherKey)
        )

        StorySaver(database, clock::nowMillis).save(
            info = fallbackInfo(TEST_PIPELINE),
            pages = listOf(PageItems(listOf(item), TEST_NOW)),
            origin = StoryOrigin.LATEST,
            now = TEST_NOW.plusSeconds(60)
        )

        val row = checkNotNull(database.articleDao().byRowId(rowId))
        assertEquals("Updated title", row.title)
        assertEquals("https://img.example/stored.jpg", row.imageUrl)
        assertEquals(1024, row.imageWidth)
        assertEquals(768, row.imageHeight)
        assertEquals(publishedAt.toEpochMilli(), row.publishedAt)
        assertEquals("exact", row.timePrecision)
        assertEquals(3, row.timeConfidence)
        assertEquals("page", row.timeSource)
        assertEquals("exact", row.timeStatus)
        assertEquals(1, database.articleDao().countInPipeline(TEST_PIPELINE))
        val read = checkNotNull(database.readHistoryDao().byRow(rowId))
        assertEquals(TEST_NOW.minusSeconds(300).toEpochMilli(), read.firstReadAt)
    }

    @Test
    fun `a gone story keeps its stored row and read state and records the rejection`() = runTest {
        val rowId = seedStoredStory()
        val before = checkNotNull(database.articleDao().byRowId(rowId))
        val gone = storyItem(
            url,
            at = null,
            title = "",
            filled = false,
            rejected = "gone"
        ).copy(keys = listOf(ArticleKey(url), publisherKey))

        StorySaver(database, clock::nowMillis).save(
            info = fallbackInfo(TEST_PIPELINE),
            pages = listOf(PageItems(listOf(gone), TEST_NOW)),
            origin = StoryOrigin.LATEST,
            now = TEST_NOW.plusSeconds(60)
        )

        assertEquals(before, database.articleDao().byRowId(rowId))
        assertEquals(1, database.articleDao().countInPipeline(TEST_PIPELINE))
        val rejection = database.rejectedDao().byKey(url)
        assertNotNull(rejection)
        assertEquals("gone", rejection?.reason)
        assertEquals(TEST_PIPELINE, rejection?.pipelineId)
        val read = checkNotNull(database.readHistoryDao().byRow(rowId))
        assertEquals(TEST_NOW.minusSeconds(300).toEpochMilli(), read.firstReadAt)
    }
}

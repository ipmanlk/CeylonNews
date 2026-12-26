package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.ingest.engine.time.StoryOrigin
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
}

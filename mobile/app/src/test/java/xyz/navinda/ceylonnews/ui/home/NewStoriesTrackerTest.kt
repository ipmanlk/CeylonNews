package xyz.navinda.ceylonnews.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

class NewStoriesTrackerTest {
    @Test
    fun `a refresh at the top moves the baseline without counting`() {
        val tracker = NewStoriesTracker()

        tracker.onSnapshot(listOf(article("1")), firstVisibleIndex = 0)
        tracker.onSnapshot(listOf(article("2"), article("1")), firstVisibleIndex = 0)

        assertEquals(0, tracker.count)
        assertFalse(tracker.visible)
    }

    @Test
    fun `rows inserted above the remembered top are counted`() {
        val tracker = NewStoriesTracker()
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 0)
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 2)

        tracker.onSnapshot(
            listOf(article("5"), article("4"), article("3"), article("2"), article("1")),
            firstVisibleIndex = 2
        )

        assertEquals(2, tracker.count)
        assertTrue(tracker.visible)
    }

    @Test
    fun `a scroll that adds nothing keeps the current count`() {
        val tracker = NewStoriesTracker()
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 0)
        tracker.onSnapshot(
            listOf(article("5"), article("4"), article("3"), article("2"), article("1")),
            firstVisibleIndex = 1
        )
        assertEquals(2, tracker.count)

        tracker.onSnapshot(
            listOf(article("5"), article("4"), article("3"), article("2"), article("1")),
            firstVisibleIndex = 3
        )

        assertEquals(2, tracker.count)
    }

    @Test
    fun `a baseline that scrolled out of the loaded page counts nothing`() {
        val tracker = NewStoriesTracker()
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 0)
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 2)

        tracker.onSnapshot(listOf(article("9"), article("8")), firstVisibleIndex = 1)

        assertEquals(0, tracker.count)
    }

    @Test
    fun `clear hides the count`() {
        val tracker = NewStoriesTracker()
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 0)
        tracker.onSnapshot(
            listOf(article("4"), article("3"), article("2"), article("1")),
            firstVisibleIndex = 2
        )
        assertTrue(tracker.visible)

        tracker.clear()

        assertEquals(0, tracker.count)
        assertFalse(tracker.visible)
    }

    @Test
    fun `returning to the top clears new rows counted while away`() {
        val tracker = NewStoriesTracker()
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 0)
        tracker.onSnapshot(
            listOf(article("5"), article("4"), article("3"), article("2"), article("1")),
            firstVisibleIndex = 2
        )
        assertEquals(2, tracker.count)

        tracker.onSnapshot(
            listOf(article("5"), article("4"), article("3"), article("2"), article("1")),
            firstVisibleIndex = 0
        )

        assertEquals(0, tracker.count)
        assertFalse(tracker.visible)
    }

    private fun article(id: String) = ArticleEntity(
        id = id,
        sourceId = "source",
        sourceName = "Source",
        title = "Story $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = 1_700_000_000_000,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = 1_700_000_000_000
    )

    private fun NewStoriesTracker.onSnapshot(
        items: List<ArticleEntity>,
        firstVisibleIndex: Int
    ) {
        onSnapshot(
            items.firstOrNull()?.id,
            firstVisibleIndex,
            indexOfId = { id -> items.indexOfFirst { it.id == id } }
        )
    }
}

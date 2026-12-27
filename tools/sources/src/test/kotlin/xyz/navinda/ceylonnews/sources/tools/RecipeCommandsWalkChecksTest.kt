package xyz.navinda.ceylonnews.sources.tools

import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind
import xyz.navinda.ceylonnews.ingest.engine.Item

/** The walk's measurements and the check's grouping, without a network. */
class RecipeCommandsWalkChecksTest {
    private fun story(id: String, at: String) = WalkStory(
        page = "page 1",
        title = "Story $id",
        url = "http://127.0.0.1/article/$id",
        identity = "http://127.0.0.1/article/$id",
        at = Instant.parse(at)
    )

    @Test
    fun cleanListNeedsNoSlack() {
        val stories = listOf(
            story("a", "2026-12-25T10:00:00Z"),
            story("b", "2026-12-25T09:00:00Z"),
            story("c", "2026-12-25T08:00:00Z")
        )
        val order = measureOrder(stories)
        assertNull(order.pair)
        assertEquals(0, order.suggestedMinutes)
    }

    @Test
    fun pinnedStoryIsLeftOut() {
        val pinned = story("pin", "2026-12-24T20:00:00Z")
        val stories = listOf(
            pinned,
            story("a", "2026-12-25T09:00:00Z"),
            story("b", "2026-12-25T08:00:00Z"),
            story("c", "2026-12-25T07:00:00Z")
        )
        val order = measureOrder(stories)
        assertNull(order.pair)
        assertEquals(listOf(pinned), order.outliers)
        assertEquals(
            setOf(
                story("a", "2026-12-25T09:00:00Z").identity,
                story("b", "2026-12-25T08:00:00Z").identity,
                story("c", "2026-12-25T07:00:00Z").identity
            ),
            orderedIdentities(stories)
        )
    }

    @Test
    fun boundaryRepeatsAreMeasuredOnceInOrder() {
        val stories = listOf(
            story("a", "2026-12-25T10:00:00Z"),
            story("b", "2026-12-25T09:00:00Z"),
            story("c", "2026-12-25T08:00:00Z"),
            story("b", "2026-12-25T09:00:00Z"),
            story("c", "2026-12-25T08:00:00Z"),
            story("d", "2026-12-25T07:00:00Z"),
            story("e", "2026-12-25T06:00:00Z")
        )
        val order = measureOrder(stories)
        assertNull(order.pair)
        assertTrue(order.outliers.isEmpty())
    }

    @Test
    fun lateStorySuggestsFourteenHours() {
        val stories = listOf(
            story("a", "2026-12-25T00:00:00Z"),
            story("b", "2026-12-25T14:00:00Z")
        )
        val order = measureOrder(stories)
        assertEquals(Duration.ofHours(14), order.distance)
        assertEquals(14L * 60L, order.suggestedMinutes)
        assertTrue(order.outliers.isEmpty())
    }

    @Test
    fun aStoryIdMatchesListsWhoseUrlsDiffer() {
        val listing = Item(
            keys = listOf(
                ArticleKey("example.com/list/story-id-dropped/1-123456"),
                ArticleKey("1-123456", ArticleKeyKind.PUBLISHER)
            ),
            url = "https://example.com/list/story-id-dropped/1-123456",
            titleRaw = "Story"
        )
        val feed = Item(
            keys = listOf(
                ArticleKey("example.com/list/sinhala-headline/1-123456"),
                ArticleKey("1-123456", ArticleKeyKind.PUBLISHER)
            ),
            url = "https://example.com/list/sinhala-headline/1-123456",
            titleRaw = "Story"
        )
        assertEquals("1-123456", identityOf(listing))
        assertEquals(identityOf(listing), identityOf(feed))
        val plain = Item(
            keys = listOf(ArticleKey("example.com/article/one")),
            url = "https://example.com/article/one",
            titleRaw = "Story"
        )
        assertEquals("example.com/article/one", identityOf(plain))
    }

    @Test
    fun batchesKeepOnePipelinePerHost() {
        val hosts = listOf("a", "a", "b", "c")
        val groups = batchesOf(hosts, { it }, 2)
        assertEquals(2, groups.size)
        groups.forEach { group ->
            assertTrue(group.size <= 2)
            assertEquals(group.size, group.toSet().size)
        }
        assertEquals(hosts.sorted(), groups.flatten().sorted())
    }

    @Test
    fun finishedReportResumesOnItsLines() {
        val file = Files.createTempFile("check-report", ".jsonl").toFile()
        file.writeText(
            """{"pipeline":"alpha","ok":true}""" + "\n" +
                "not json\n" +
                """{"pipeline":"beta","ok":false}""" + "\n",
            Charsets.UTF_8
        )
        val finished = finishedPipelines(file, Json { ignoreUnknownKeys = true })
        assertEquals(setOf("alpha", "beta"), finished)
    }
}

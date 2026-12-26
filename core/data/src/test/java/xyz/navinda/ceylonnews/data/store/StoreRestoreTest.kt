package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.article.ArticleMaintenance
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.article.ReprocessReport
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/** After a restore, page places go, time places stay and unknown pipelines are cleaned. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoreRestoreTest {
    private val file = File("build/tmp/store/restore.db")
    private val base = 1_700_000_000_000L
    private lateinit var database: NewsDatabase
    private lateinit var rawDirectory: File
    private lateinit var rawStore: RawCopyStore
    private lateinit var marker: File

    @Before
    fun setUp() {
        deleteTestDatabase(file)
        File(file.parentFile, "raw-restore").deleteRecursively()
        rawDirectory = File(file.parentFile, "raw-restore")
        database = openTestDatabase(file)
        rawStore = RawCopyStore(rawDirectory, database, Clock { base })
        marker = File(file.parentFile, "restore-marker")
        marker.delete()
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(file)
        rawDirectory.deleteRecursively()
        marker.delete()
    }

    @Test
    fun `a missing marker drops page places and cleans an unknown pipeline`() = runTest {
        val writer = ArticleWriter(database)
        val knownTop = writer.saveStory(
            testArticle("known-top", sortAt = base),
            keys = emptyList(),
            searchText = ""
        ).rowId
        writer.saveStory(
            testArticle("known-old", sortAt = base - 15_000L),
            keys = emptyList(),
            searchText = ""
        )
        database.pipelineDao().insert(
            PipelineEntity(id = "pipe/en", sourceId = "source", language = "en")
        )
        database.pipelineDao().insert(
            PipelineEntity(id = "pipe-old/en", sourceId = "old", language = "en")
        )
        val savedRow = writer.saveStory(
            testArticle("old-saved", pipelineId = "pipe-old/en", sortAt = base - 1_000L),
            keys = emptyList(),
            searchText = ""
        ).rowId
        val readRow = writer.saveStory(
            testArticle("old-read", pipelineId = "pipe-old/en", sortAt = base - 2_000L),
            keys = emptyList(),
            searchText = ""
        ).rowId
        val openRow = writer.saveStory(
            testArticle("old-open", pipelineId = "pipe-old/en", sortAt = base - 3_000L),
            keys = emptyList(),
            searchText = ""
        ).rowId
        database.savedArticleDao().save(
            SavedArticleEntity(
                articleId = "old-saved",
                savedAt = base,
                title = "Saved",
                sourceName = "Publisher",
                ingestedAt = base
            )
        )
        database.readHistoryDao().markRead(readRow, base, null)
        rawDirectory.mkdirs()
        File(rawDirectory, "old-open.gz").writeText("open")
        File(rawDirectory, "old-saved.gz").writeText("saved")
        database.withWriteTransaction {
            database.articleContentDao().saveRaw(
                ArticleRawEntity(articleRow = openRow, file = "old-open.gz", fetchedAt = base)
            )
            database.articleContentDao().saveRaw(
                ArticleRawEntity(articleRow = savedRow, file = "old-saved.gz", fetchedAt = base)
            )
        }
        val coverage = CoverageStore(database)
        coverage.saveList(
            "pipe/en",
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = java.time.Instant.ofEpochMilli(base),
                    oldestAt = java.time.Instant.ofEpochMilli(base - 5_000L),
                    cursor = Cursor.Page(page = 2, markKeys = listOf("known-top"))
                ),
                CoverageRange(
                    listId = "main",
                    newestAt = java.time.Instant.ofEpochMilli(base - 10_000L),
                    oldestAt = java.time.Instant.ofEpochMilli(base - 20_000L),
                    cursor = Cursor.Time(java.time.Instant.ofEpochMilli(base - 20_000L))
                )
            ),
            base
        )
        coverage.saveList(
            "pipe-old/en",
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = java.time.Instant.ofEpochMilli(base - 1_000L),
                    oldestAt = java.time.Instant.ofEpochMilli(base - 3_000L),
                    cursor = Cursor.Page(page = 3)
                )
            ),
            base
        )
        database.recipeStateDao().save(RecipeStateEntity(pipelineId = "pipe-old/en"))
        database.rejectedDao().save(RejectedEntity(key = "old", pipelineId = "pipe-old/en"))
        database.fillAttemptDao().save(FillAttemptEntity(pipelineId = "pipe-old/en", key = "old"))

        val report = restore().repairIfRestored()

        assertTrue(report.repaired)
        assertEquals(1, report.pipelinesRemoved)
        assertEquals(1, report.storiesDeleted)
        assertEquals(1, report.coverageListsRewritten)
        assertTrue(marker.exists())
        assertTrue(database.pipelineDao().byId("pipe-old/en") == null)
        assertNull(database.recipeStateDao().byPipeline("pipe-old/en"))
        assertEquals(0, database.rejectedDao().rowsFor("pipe-old/en").size)
        assertEquals(0, database.fillAttemptDao().rowsForPipeline("pipe-old/en").size)
        assertEquals(0, database.coverageDao().rowsForPipeline("pipe-old/en").size)
        assertNull(database.articleDao().rowIdById("old-open"))
        assertTrue(database.articleDao().rowIdById("old-saved") != null)
        assertTrue(database.articleDao().rowIdById("old-read") != null)
        assertEquals(4, database.articleDao().count())
        assertFalse(File(rawDirectory, "old-open.gz").exists())
        assertTrue(File(rawDirectory, "old-saved.gz").isFile)
        val known = coverage.loadList("pipe/en", "main")
        assertEquals(2, known.ranges.size)
        assertNull(known.ranges[0].cursor)
        assertEquals(
            Cursor.Time(java.time.Instant.ofEpochMilli(base - 20_000L)),
            known.ranges[1].cursor
        )
        assertEquals(knownTop, database.articleDao().rowIdById("known-top") ?: -1L)
        assertEquals(1, database.pipelineDao().all().size)
    }

    @Test
    fun `a present marker leaves the store untouched`() = runTest {
        writeMarker()
        ArticleWriter(database).saveStory(
            testArticle("known", sortAt = base),
            keys = emptyList(),
            searchText = ""
        )
        database.pipelineDao().insert(
            PipelineEntity(id = "pipe-old/en", sourceId = "old", language = "en")
        )

        val report = restore(setOf("pipe/en")).repairIfRestored()

        assertFalse(report.repaired)
        assertTrue(database.pipelineDao().byId("pipe-old/en") != null)
        assertEquals(1, database.articleDao().count())
    }

    @Test
    fun `a second run does nothing`() = runTest {
        ArticleWriter(database).saveStory(
            testArticle("known", sortAt = base),
            keys = emptyList(),
            searchText = ""
        )
        database.pipelineDao().insert(
            PipelineEntity(id = "pipe/en", sourceId = "source", language = "en")
        )

        val first = restore().repairIfRestored()
        val second = restore().repairIfRestored()

        assertTrue(first.repaired)
        assertFalse(second.repaired)
        assertEquals(0, second.storiesDeleted)
    }

    @Test
    fun `an empty store only writes the marker`() = runTest {
        val report = restore().repairIfRestored()

        assertFalse(report.repaired)
        assertTrue(marker.exists())
        assertTrue(database.pipelineDao().all().isEmpty())
    }

    @Test
    fun `an unreadable catalog repairs nothing and writes no marker`() = runTest {
        ArticleWriter(database).saveStory(
            testArticle("old", pipelineId = "pipe-old/en", sortAt = base),
            keys = emptyList(),
            searchText = ""
        )
        database.pipelineDao().insert(
            PipelineEntity(id = "pipe-old/en", sourceId = "old", language = "en")
        )

        val report = restore(known = null).repairIfRestored()

        assertFalse(report.repaired)
        assertFalse(marker.exists())
        assertTrue(database.pipelineDao().byId("pipe-old/en") != null)
        assertEquals(1, database.articleDao().count())
        assertEquals(1, database.pipelineDao().all().size)
    }

    private fun writeMarker() {
        marker.parentFile?.mkdirs()
        marker.writeText("restored")
    }

    private fun restore(known: Set<String>? = setOf("pipe/en")): StoreRestore = StoreRestore(
        database = database,
        marker = marker,
        listedPipelines = { known },
        maintenance = maintenance(),
        storage = StorageSpace { Long.MAX_VALUE },
        clock = Clock { base }
    )

    private fun maintenance(): ArticleMaintenance = object : ArticleMaintenance {
        override suspend fun cleanRaw() = rawStore.clean()

        override suspend fun clearUnsavedRaw() = rawStore.dropUnsaved()

        override suspend fun deleteRawFiles(names: List<String>) {
            names.forEach(rawStore::deleteFile)
        }

        override suspend fun clearRawDirectory() = rawStore.clearAll()

        override suspend fun reprocess(limit: Int): ReprocessReport = ReprocessReport()
    }
}

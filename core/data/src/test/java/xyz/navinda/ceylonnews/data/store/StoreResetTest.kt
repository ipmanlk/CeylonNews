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
import xyz.navinda.ceylonnews.data.cache.HttpCache
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/** Reset clears every stored row, cache and copy, and fences work with the generation. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoreResetTest {
    private val file = File("build/tmp/store/reset.db")
    private val base = 1_700_000_000_000L
    private lateinit var database: NewsDatabase
    private lateinit var rawDirectory: File
    private lateinit var rawStore: RawCopyStore

    @Before
    fun setUp() {
        deleteTestDatabase(file)
        File(file.parentFile, "raw-reset").deleteRecursively()
        rawDirectory = File(file.parentFile, "raw-reset")
        database = openTestDatabase(file)
        rawStore = RawCopyStore(rawDirectory, database, Clock { base })
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(file)
        rawDirectory.deleteRecursively()
    }

    @Test
    fun `reset raises first then removes every row file and cache`() = runTest {
        val order = mutableListOf<String>()
        val writer = ArticleWriter(database)
        val savedRow = writer.saveStory(
            testArticle("saved", sortAt = base),
            keys = emptyList(),
            searchText = "saved body"
        ).rowId
        val openRow = writer.saveStory(
            testArticle("open", sortAt = base - 1_000L),
            keys = emptyList(),
            searchText = "open body"
        ).rowId
        database.pipelineDao().insert(
            PipelineEntity(id = "pipe/en", sourceId = "source", language = "en")
        )
        database.savedArticleDao().save(
            SavedArticleEntity(
                articleId = "saved",
                savedAt = base,
                title = "Saved",
                sourceName = "Publisher",
                ingestedAt = base
            )
        )
        database.readHistoryDao().markRead(openRow, base, null)
        database.withWriteTransaction {
            database.articleContentDao().saveBody(
                ArticleBodyEntity(articleRow = savedRow, text = "saved body", fetchedAt = base)
            )
            database.articleContentDao().saveBody(
                ArticleBodyEntity(articleRow = openRow, text = "open body", fetchedAt = base)
            )
        }
        rawDirectory.mkdirs()
        File(rawDirectory, "saved.gz").writeText("saved")
        File(rawDirectory, "open.gz").writeText("open")
        File(rawDirectory, "young-orphan.gz").writeText("young")
        database.withWriteTransaction {
            database.articleContentDao().saveRaw(
                ArticleRawEntity(articleRow = savedRow, file = "saved.gz", fetchedAt = base)
            )
            database.articleContentDao().saveRaw(
                ArticleRawEntity(articleRow = openRow, file = "open.gz", fetchedAt = base)
            )
        }
        CoverageStore(database).saveList(
            "pipe/en",
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = java.time.Instant.ofEpochMilli(base),
                    oldestAt = java.time.Instant.ofEpochMilli(base - 1_000L),
                    cursor = Cursor.Page(page = 1)
                )
            ),
            base
        )
        database.rejectedDao().save(RejectedEntity(key = "old", pipelineId = "pipe/en"))
        database.fillAttemptDao().save(FillAttemptEntity(pipelineId = "pipe/en", key = "old"))
        database.recipeStateDao().save(RecipeStateEntity(pipelineId = "pipe/en", generation = 10))
        database.catalogStateDao().save(CatalogStateEntity(etags = "etags"))
        val generation = object : GenerationControl {
            override suspend fun raise(): Long {
                order += "raise"
                return 11L
            }

            override suspend fun set(value: Long): Long {
                order += "set"
                return value
            }
        }
        val hooks = object : ResetHooks {
            override suspend fun cancelBackgroundWork() {
                order += "cancel"
            }

            override suspend fun clearBrowserStorage() {
                order += "browser"
            }

            override suspend fun refreshWidget() {
                order += "widget"
            }

            override suspend fun restartBackgroundWork() {
                order += "restart"
            }
        }
        val settings = SettingsReset { order += "settings" }
        val catalog = CatalogReset { order += "catalog" }
        val savedImages = FakeSavedImages()
        val http = FakeHttpCache()
        val image = FakeImageCache()
        val reset = StoreReset(
            database = database,
            maintenance = maintenance(),
            savedImages = savedImages,
            httpCache = http,
            imageCache = image,
            generation = generation,
            settings = settings,
            catalog = catalog,
            hooks = hooks,
            storage = StorageSpace { Long.MAX_VALUE },
            clock = Clock { base }
        )

        val report = reset.run()

        assertEquals(11L, report.generationRaisedTo)
        assertEquals(12L, report.generationFloor)
        assertEquals(2, report.storiesDeleted)
        assertEquals(3, report.rawFilesDeleted)
        assertEquals(0, rawDirectory.listFiles()?.size ?: 0)
        assertTrue(savedImages.clearedAll)
        assertTrue(http.cleared)
        assertTrue(image.cleared)
        assertEquals(0, database.articleDao().count())
        assertTrue(database.pipelineDao().all().isEmpty())
        assertEquals(0, database.savedArticleDao().count())
        assertEquals(0, database.readHistoryDao().count())
        assertEquals(0L, database.tableCount("coverage"))
        assertEquals(0L, database.tableCount("rejected"))
        assertEquals(0L, database.tableCount("fill_attempts"))
        assertEquals(0L, database.tableCount("article_bodies"))
        assertEquals(0L, database.tableCount("article_raw"))
        assertEquals(0, database.recipeStateDao().all().size)
        assertNull(database.catalogStateDao().read())
        assertFalse(File(rawDirectory, "saved.gz").exists())
        assertFalse(File(rawDirectory, "open.gz").exists())
        assertFalse(File(rawDirectory, "young-orphan.gz").exists())
        assertEquals("raise", order.first())
        assertEquals("cancel", order[1])
        assertTrue(order.indexOf("cancel") < order.indexOf("browser"))
        assertTrue(order.indexOf("catalog") < order.indexOf("set"))
        assertTrue(order.indexOf("set") > order.indexOf("settings"))
        assertEquals("widget", order[order.lastIndexOf("restart") - 1])
        assertEquals("restart", order.last())
    }

    @Test
    fun `reset sources only drops the stored bundle`() = runTest {
        ArticleWriter(database).saveStory(
            testArticle("story", sortAt = base),
            keys = emptyList(),
            searchText = ""
        )
        val order = mutableListOf<String>()
        val reset = StoreReset(
            database = database,
            generation = GenerationControl.None,
            catalog = CatalogReset { order += "sources" },
            settings = SettingsReset.None,
            hooks = ResetHooks.None,
            clock = Clock { base }
        )

        reset.resetSources()

        assertEquals(listOf("sources"), order)
        assertEquals(1, database.articleDao().count())
    }

    private fun maintenance(): ArticleMaintenance =
        object : ArticleMaintenance {
            override suspend fun cleanRaw() = rawStore.clean()

            override suspend fun clearUnsavedRaw() = rawStore.dropUnsaved()

            override suspend fun deleteRawFiles(names: List<String>) {
                error("a reset clears the raw directory without naming files")
            }

            override suspend fun clearRawDirectory() = rawStore.clearAll()

            override suspend fun reprocess(limit: Int): ReprocessReport = ReprocessReport()
        }

    private class FakeSavedImages : SavedImageStore {
        var clearedAll = false
            private set

        override suspend fun pin(
            articleId: String,
            imageUrl: String,
            referer: String?
        ): String? = null

        override suspend fun unpin(articleId: String) = Unit

        override suspend fun pruneOrphans(savedArticleIds: Set<String>) = Unit

        override suspend fun sizeBytes(): Long = 0L

        override suspend fun clearAll() {
            clearedAll = true
        }
    }

    private class FakeHttpCache : HttpCache {
        var cleared = false
            private set

        override fun sizeBytes(): Long = 0L

        override fun clear() {
            cleared = true
        }
    }

    private class FakeImageCache : ImageCache {
        var cleared = false
            private set

        override suspend fun sizeBytes(): Long = 0L

        override suspend fun clear() {
            cleared = true
        }
    }
}

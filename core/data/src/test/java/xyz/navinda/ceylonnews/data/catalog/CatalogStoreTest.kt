package xyz.navinda.ceylonnews.data.catalog

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.log.NoopLogger
import xyz.navinda.ceylonnews.data.store.ArticleKeyEntity
import xyz.navinda.ceylonnews.data.store.CoverageEntity
import xyz.navinda.ceylonnews.data.store.FillAttemptEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.RejectedEntity
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.store.StoredKeys
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.data.store.testArticle
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind
import xyz.navinda.ceylonnews.ingest.recipe.PipelineState
import xyz.navinda.ceylonnews.ingest.recipe.RetiredSource

/** Bundle choice, fallback, renames and the installed state after an interrupted install. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CatalogStoreTest {
    private val databaseFile = File("build/tmp/catalog/database.db")
    private val catalogDirectory = File("build/tmp/catalog/files")
    private lateinit var database: NewsDatabase

    @Before
    fun setUp() {
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
        database = openTestDatabase(databaseFile)
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
    }

    @Test
    fun `the packaged bundle supplies the catalog and its sources`() = runTest {
        val packaged = CatalogSigning.signed(
            catalogBundle(
                1,
                listOf(catalogPipeline("ada/en", "Ada"), catalogPipeline("hiru/si", "Hiru"))
            )
        )
        val state = store(packaged).load()

        assertEquals(1, state.version)
        assertEquals(1, state.packagedVersion)
        assertNull(state.downloadedVersion)
        assertEquals(1, state.highestSeen)
        assertEquals(listOf("en", "si"), state.languages)
        assertEquals(2, state.pipelines.size)
        assertEquals(CatalogStatus.ACTIVE, checkNotNull(state.pipeline("ada/en")).status)
        assertEquals(listOf("ada"), state.sourcesIn("en").map { it.id })
        assertEquals("Hiru", state.sources.single { it.id == "hiru" }.name)
        assertEquals(listOf("https://example.lk/recipes/v1"), state.updateUrls)
        assertEquals(30, state.policy.minRefreshMinutes)
    }

    @Test
    fun `a device without any bundle reports an empty catalog`() = runTest {
        val state = store(null).load()

        assertEquals(0, state.version)
        assertEquals(0, state.highestSeen)
        assertTrue(state.pipelines.isEmpty())
    }

    @Test
    fun `a higher downloaded bundle replaces the packaged one`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val store = store(packaged)
        store.load()

        val offered = CatalogSigning.signed(
            catalogBundle(2, listOf(catalogPipeline("ada/en"), catalogPipeline("beta/en")))
        )
        assertEquals(CatalogInstall.Activated(2), store.install(offered))

        val state = checkNotNull(store.state.value)
        assertEquals(2, state.version)
        assertEquals(2, state.downloadedVersion)
        assertEquals(2, state.highestSeen)
        assertEquals(2, state.pipelines.size)
        assertEquals(listOf("https://example.lk/recipes/v2"), state.updateUrls)
        assertEquals(2, store.load().version)
    }

    @Test
    fun `an unsupported pipeline falls back to its last good recipe then the packaged one`() =
        runTest {
            val packaged = CatalogSigning.signed(
                catalogBundle(1, listOf(catalogPipeline("ada/en"), catalogPipeline("beta/en")))
            )
            val store = store(packaged)
            store.load()
            assertTrue(store.markRecipeWorked("ada/en"))

            store.install(
                CatalogSigning.signed(
                    catalogBundle(
                        2,
                        listOf(
                            catalogPipeline("ada/en", hashes = catalogHashes(card = "card-2")),
                            catalogPipeline("beta/en", hashes = catalogHashes(card = "card-2"))
                        )
                    )
                )
            )
            assertTrue(store.markRecipeWorked("ada/en"))

            store.install(
                CatalogSigning.signed(
                    catalogBundle(
                        3,
                        listOf(
                            catalogPipeline("ada/en", minEngine = 2),
                            catalogPipeline("beta/en", minEngine = 2),
                            catalogPipeline("gamma/en", minEngine = 2)
                        )
                    )
                )
            )

            val state = checkNotNull(store.state.value)
            val ada = checkNotNull(state.pipeline("ada/en"))
            assertEquals(CatalogStatus.ACTIVE, ada.status)
            assertEquals(2, ada.supplyVersion)
            assertNotNull(ada.revision)
            val beta = checkNotNull(state.pipeline("beta/en"))
            assertEquals(CatalogStatus.ACTIVE, beta.status)
            assertEquals(1, beta.supplyVersion)
            assertNotNull(beta.revision)
            val gamma = checkNotNull(state.pipeline("gamma/en"))
            assertEquals(CatalogStatus.NEEDS_UPDATE, gamma.status)
            assertNull(gamma.supplyVersion)
            assertNull(gamma.revision)
            assertNotNull(gamma.detail)
        }

    @Test
    fun `a repeated pipeline id keeps the first entry`() = runTest {
        val packaged = CatalogSigning.signed(
            catalogBundle(
                1,
                listOf(
                    catalogPipeline("ada/en", "First"),
                    catalogPipeline("ada/en", "Second")
                )
            )
        )
        val state = store(packaged).load()

        assertEquals(1, state.pipelines.size)
        val ada = checkNotNull(state.pipeline("ada/en"))
        assertEquals("First", ada.sourceName)
        assertEquals(CatalogStatus.ACTIVE, ada.status)
    }

    @Test
    fun `the same or a lower version is skipped`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val store = store(packaged)
        store.load()
        val versionTwo = CatalogSigning.signed(catalogBundle(2, listOf(catalogPipeline("ada/en"))))
        assertEquals(CatalogInstall.Activated(2), store.install(versionTwo))

        assertEquals(
            CatalogInstall.Skipped(1, 2),
            store.install(
                CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
            )
        )
        assertEquals(
            CatalogInstall.Skipped(2, 2),
            store.install(
                CatalogSigning.signed(catalogBundle(2, listOf(catalogPipeline("ada/en"))))
            )
        )
        assertEquals(2, store.load().version)
    }

    @Test
    fun `a bundle with a bad signature is refused`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val store = store(packaged)
        store.load()
        val offered = catalogBundleBytes(catalogBundle(2, listOf(catalogPipeline("ada/en"))))
        val wrongSignature = CatalogSigning.sign(
            catalogBundleBytes(catalogBundle(2, listOf(catalogPipeline("beta/en"))))
        )
        val refused = store.install(SignedBundle(offered, wrongSignature))

        assertTrue(refused is CatalogInstall.Refused)
        assertTrue(
            (refused as CatalogInstall.Refused).reason is CatalogInstallFailure.InvalidBundle
        )
        assertEquals(1, store.load().version)
        assertFalse(File(catalogDirectory, "bundles/2").exists())
    }

    @Test
    fun `a bundle that cannot be stored is refused as a storage failure`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val store = store(packaged)
        store.load()
        catalogDirectory.mkdirs()
        File(catalogDirectory, "bundles").writeText("not a directory")

        val refused = store.install(
            CatalogSigning.signed(catalogBundle(2, listOf(catalogPipeline("ada/en"))))
        )

        assertTrue(refused is CatalogInstall.Refused)
        assertTrue(
            (refused as CatalogInstall.Refused).reason is CatalogInstallFailure.Storage
        )
        assertEquals(1, store.load().version)
        assertNull(database.catalogStateDao().read()?.downloaded)
    }

    @Test
    fun `a renamed pipeline keeps its stories coverage health and selection`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val selection = RecordingSelection()
        val store = store(packaged, selection = selection)
        store.load()

        val rowId = database.articleDao().insert(testArticle("story", pipelineId = "ada/en"))
        database.readHistoryDao().markRead(rowId, 500, null)
        database.coverageDao().insert(coverageRecords("ada/en"))
        val health = checkNotNull(database.pipelineDao().byId("ada/en"))
        database.pipelineDao().save(health.copy(lastOkAt = 777, failures = 2, etag = "\"tag\""))

        store.install(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(catalogPipeline("ada-en/en", "Ada New")),
                    retired = listOf(RetiredSource("ada/en", "ada-en/en"))
                )
            )
        )

        val moved = checkNotNull(database.articleDao().byId("story"))
        assertEquals("ada-en/en", moved.pipelineId)
        assertEquals("ada-en", moved.sourceId)
        assertEquals("Ada New", moved.sourceName)
        assertEquals("en", moved.language)
        assertNotNull(database.readHistoryDao().byRow(rowId))
        assertEquals(1, database.coverageDao().rowsForPipeline("ada-en/en").size)
        assertTrue(database.coverageDao().rowsForPipeline("ada/en").isEmpty())
        val renamedHealth = checkNotNull(database.pipelineDao().byId("ada-en/en"))
        assertEquals(777L, renamedHealth.lastOkAt)
        assertEquals(2, renamedHealth.failures)
        assertEquals("\"tag\"", renamedHealth.etag)
        assertNull(database.pipelineDao().byId("ada/en"))
        assertNull(database.recipeStateDao().byPipeline("ada/en"))
        assertEquals(
            2,
            checkNotNull(database.recipeStateDao().byPipeline("ada-en/en")).activeBundle
        )
        assertEquals(listOf("ada/en" to "ada-en/en"), selection.renamed)
        assertEquals(CatalogStatus.ACTIVE, checkNotNull(store.load().pipeline("ada-en/en")).status)
    }

    @Test
    fun `a rename chain follows every replacement to the pipeline in the bundle`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("a/en"))))
        val selection = RecordingSelection()
        val store = store(packaged, selection = selection)
        store.load()
        database.articleDao().insert(testArticle("story", pipelineId = "a/en"))

        store.install(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(catalogPipeline("c/en")),
                    retired = listOf(
                        RetiredSource("a/en", "b/en"),
                        RetiredSource("b/en", "c/en")
                    )
                )
            )
        )

        assertEquals("c/en", checkNotNull(database.articleDao().byId("story")).pipelineId)
        assertNull(database.pipelineDao().byId("a/en"))
        assertEquals(1, database.articleDao().countInPipeline("c/en"))
        assertEquals(listOf("a/en" to "c/en"), selection.renamed)
        assertEquals(listOf("c/en"), store.load().pipelines.map { it.id })
    }

    @Test
    fun `a rename into a source that already has stories combines them without duplicates`() =
        runTest {
            val packaged = CatalogSigning.signed(
                catalogBundle(1, listOf(catalogPipeline("old/en"), catalogPipeline("new/en")))
            )
            val selection = RecordingSelection()
            val store = store(packaged, selection = selection)
            store.load()

            database.articleDao().insert(testArticle("old-story", pipelineId = "old/en"))
            database.articleDao().insert(testArticle("new-story", pipelineId = "new/en"))
            database.coverageDao().insert(coverageRecords("old/en"))
            database.coverageDao().insert(coverageRecords("new/en").copy(listId = "new-list"))
            val oldHealth = checkNotNull(database.pipelineDao().byId("old/en"))
            database.pipelineDao().save(oldHealth.copy(lastOkAt = 100))
            val newHealth = checkNotNull(database.pipelineDao().byId("new/en"))
            database.pipelineDao().save(newHealth.copy(lastOkAt = 200))

            store.install(
                CatalogSigning.signed(
                    catalogBundle(
                        2,
                        listOf(catalogPipeline("new/en")),
                        retired = listOf(RetiredSource("old/en", "new/en"))
                    )
                )
            )

            assertEquals(2, database.articleDao().count())
            assertEquals(2, database.articleDao().countInPipeline("new/en"))
            assertEquals(0, database.articleDao().countInPipeline("old/en"))
            assertEquals(2, database.coverageDao().rowsForPipeline("new/en").size)
            assertEquals(200L, checkNotNull(database.pipelineDao().byId("new/en")).lastOkAt)
            assertNull(database.pipelineDao().byId("old/en"))
            assertEquals(listOf("old/en" to "new/en"), selection.renamed)
        }

    @Test
    fun `a renamed pipeline carries its publisher keys and rejections`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val store = store(packaged)
        store.load()

        val id = "1-702595"
        val oldKey = StoredKeys.of(ArticleKey(id, ArticleKeyKind.PUBLISHER), "ada/en")
        val newKey = StoredKeys.of(ArticleKey(id, ArticleKeyKind.PUBLISHER), "ada-en/en")
        val rowId = database.articleDao().insert(testArticle("story", pipelineId = "ada/en"))
        database.articleDao().insertKey(ArticleKeyEntity(oldKey, rowId))
        database.rejectedDao().save(
            RejectedEntity(key = oldKey, pipelineId = "ada/en", reason = "paywall")
        )

        store.install(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(catalogPipeline("ada-en/en", "Ada New")),
                    retired = listOf(RetiredSource("ada/en", "ada-en/en"))
                )
            )
        )

        assertEquals(rowId, database.articleDao().rowIdForKey(newKey))
        assertNull(database.articleDao().rowIdForKey(oldKey))
        val moved = checkNotNull(database.rejectedDao().byKey(newKey))
        assertEquals("ada-en/en", moved.pipelineId)
        assertEquals("paywall", moved.reason)
        assertNull(database.rejectedDao().byKey(oldKey))
    }

    @Test
    fun `a renamed pipeline moves its fill attempts and publisher keys`() = runTest {
        val packaged = CatalogSigning.signed(
            catalogBundle(1, listOf(catalogPipeline("ada/en"), catalogPipeline("live/en")))
        )
        val store = store(packaged)
        store.load()

        val publisher = ArticleKey("1-702595", ArticleKeyKind.PUBLISHER)
        val oldPublisherKey = StoredKeys.of(publisher, "ada/en")
        val newPublisherKey = StoredKeys.of(publisher, "ada-en/en")
        val address = "https://ada.example/news/7"
        val attempts = database.fillAttemptDao()
        attempts.save(FillAttemptEntity("ada/en", oldPublisherKey, 2, 1000))
        attempts.save(FillAttemptEntity("ada/en", address, 1, 2000))
        attempts.save(FillAttemptEntity("ada-en/en", newPublisherKey, 1, 1500))
        attempts.save(FillAttemptEntity("live/en", address, 3, 3000))

        store.install(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(
                        catalogPipeline("ada-en/en", "Ada New"),
                        catalogPipeline("live/en")
                    ),
                    retired = listOf(RetiredSource("ada/en", "ada-en/en"))
                )
            )
        )

        val movedPublisher = checkNotNull(attempts.byKey("ada-en/en", newPublisherKey))
        assertEquals(2, movedPublisher.attempts)
        assertEquals(1500L, movedPublisher.lastAttemptAt)
        val movedAddress = checkNotNull(attempts.byKey("ada-en/en", address))
        assertEquals(1, movedAddress.attempts)
        assertEquals(2000L, movedAddress.lastAttemptAt)
        assertNull(attempts.byKey("ada/en", oldPublisherKey))
        assertNull(attempts.byKey("ada/en", address))
        val live = checkNotNull(attempts.byKey("live/en", address))
        assertEquals(3, live.attempts)
        assertEquals(3000L, live.lastAttemptAt)
    }

    @Test
    fun `a rename into a source that holds the same publisher story keeps one row`() = runTest {
        val packaged = CatalogSigning.signed(
            catalogBundle(1, listOf(catalogPipeline("old/en"), catalogPipeline("new/en")))
        )
        val store = store(packaged)
        store.load()

        val oldRow = database.articleDao().insert(
            testArticle("old-story", pipelineId = "old/en", firstSeenAt = 100)
                .copy(url = "https://old.example/news/7")
        )
        val newRow = database.articleDao().insert(
            testArticle("new-story", pipelineId = "new/en", firstSeenAt = 200)
                .copy(url = "https://new.example/news/7")
        )
        val oldKey = StoredKeys.of(ArticleKey("7", ArticleKeyKind.PUBLISHER), "old/en")
        val newKey = StoredKeys.of(ArticleKey("7", ArticleKeyKind.PUBLISHER), "new/en")
        database.articleDao().insertKey(ArticleKeyEntity("old.example/news/7", oldRow))
        database.articleDao().insertKey(ArticleKeyEntity(oldKey, oldRow))
        database.articleDao().insertKey(ArticleKeyEntity("new.example/news/7", newRow))
        database.articleDao().insertKey(ArticleKeyEntity(newKey, newRow))

        store.install(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(catalogPipeline("new/en")),
                    retired = listOf(RetiredSource("old/en", "new/en"))
                )
            )
        )

        assertEquals(1, database.articleDao().count())
        assertNotNull(database.articleDao().byId("old-story"))
        assertNull(database.articleDao().byId("new-story"))
        assertEquals(oldRow, database.articleDao().rowIdForKey(newKey))
        assertNull(database.articleDao().rowIdForKey(oldKey))
        assertEquals(oldRow, database.articleDao().rowIdForKey("old.example/news/7"))
        assertEquals(oldRow, database.articleDao().rowIdForKey("new.example/news/7"))
    }

    @Test
    fun `a removed source keeps its saved and read stories but drops its selection`() = runTest {
        val packaged = CatalogSigning.signed(
            catalogBundle(1, listOf(catalogPipeline("ada/en"), catalogPipeline("live/en")))
        )
        val selection = RecordingSelection()
        val store = store(packaged, selection = selection)
        store.load()

        val rowId = database.articleDao().insert(testArticle("story", pipelineId = "ada/en"))
        database.readHistoryDao().markRead(rowId, 500, null)
        database.savedArticleDao().save(
            SavedArticleEntity(
                articleId = "story",
                savedAt = 10,
                title = "Saved",
                sourceName = "Ada",
                ingestedAt = 1
            )
        )
        database.coverageDao().insert(coverageRecords("ada/en"))
        database.rejectedDao().save(
            RejectedEntity(
                key = "rejected",
                pipelineId = "ada/en",
                reason = "dropped",
                expiresAt = 9
            )
        )

        store.install(
            CatalogSigning.signed(catalogBundle(2, listOf(catalogPipeline("live/en"))))
        )

        assertNotNull(database.articleDao().byId("story"))
        assertNotNull(database.readHistoryDao().byRow(rowId))
        assertNotNull(database.savedArticleDao().byArticleId("story"))
        assertNull(database.pipelineDao().byId("ada/en"))
        assertNull(database.recipeStateDao().byPipeline("ada/en"))
        assertTrue(database.coverageDao().rowsForPipeline("ada/en").isEmpty())
        assertNull(database.rejectedDao().byKey("rejected"))
        assertEquals(listOf("ada/en"), selection.removed)
        assertEquals(listOf("live/en"), store.load().pipelines.map { it.id })
    }

    @Test
    fun `a removed source drops its fill attempts`() = runTest {
        val packaged = CatalogSigning.signed(
            catalogBundle(1, listOf(catalogPipeline("ada/en"), catalogPipeline("live/en")))
        )
        val store = store(packaged)
        store.load()
        val attempts = database.fillAttemptDao()
        attempts.save(FillAttemptEntity("ada/en", "https://ada.example/1", 2, 1000))
        attempts.save(FillAttemptEntity("live/en", "https://live.example/1", 1, 2000))

        store.install(
            CatalogSigning.signed(catalogBundle(2, listOf(catalogPipeline("live/en"))))
        )

        assertTrue(attempts.rowsForPipeline("ada/en").isEmpty())
        assertNull(attempts.byKey("ada/en", "https://ada.example/1"))
        assertEquals(1, attempts.rowsForPipeline("live/en").size)
    }

    @Test
    fun `a paused pipeline is never revived from an old bundle`() = runTest {
        val packaged = CatalogSigning.signed(
            catalogBundle(1, listOf(catalogPipeline("ada/en"), catalogPipeline("live/en")))
        )
        val store = store(packaged)
        store.load()
        assertTrue(store.markRecipeWorked("ada/en"))

        store.install(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(
                        catalogPipeline(
                            "ada/en",
                            state = PipelineState.PAUSED,
                            reason = "Paused by the owner"
                        ),
                        catalogPipeline("live/en")
                    )
                )
            )
        )
        val paused = checkNotNull(store.load().pipeline("ada/en"))
        assertEquals(CatalogStatus.PAUSED, paused.status)
        assertEquals(2, paused.supplyVersion)
        assertEquals(1, paused.goodVersion)
        assertEquals("Paused by the owner", paused.detail)

        store.install(
            CatalogSigning.signed(
                catalogBundle(
                    3,
                    listOf(
                        catalogPipeline(
                            "ada/en",
                            state = PipelineState.PAUSED,
                            reason = "Still paused",
                            minEngine = 2
                        ),
                        catalogPipeline("live/en")
                    )
                )
            )
        )
        val stillPaused = checkNotNull(store.load().pipeline("ada/en"))
        assertEquals(CatalogStatus.PAUSED, stillPaused.status)
        assertNull(stillPaused.supplyVersion)
        assertNull(stillPaused.revision)
        assertEquals("Still paused", stillPaused.detail)
    }

    @Test
    fun `a corrupt stored bundle falls back to the packaged one`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val first = store(packaged)
        first.load()
        first.install(CatalogSigning.signed(catalogBundle(2, listOf(catalogPipeline("ada/en")))))
        File(catalogDirectory, "bundles/2/bundle.json").writeText("{not a bundle")

        val restarted = store(packaged).load()

        assertEquals(1, restarted.version)
        assertNull(restarted.downloadedVersion)
        assertEquals(1, restarted.pipelines.size)
        assertNull(database.catalogStateDao().read()?.downloaded)
        assertFalse(File(catalogDirectory, "bundles/2").exists())
    }

    @Test
    fun `a missing stored bundle falls back to the packaged one`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val first = store(packaged)
        first.load()
        first.install(CatalogSigning.signed(catalogBundle(2, listOf(catalogPipeline("ada/en")))))
        File(catalogDirectory, "bundles/2").deleteRecursively()

        val restarted = store(packaged).load()

        assertEquals(1, restarted.version)
        assertNull(restarted.downloadedVersion)
        assertNull(database.catalogStateDao().read()?.downloaded)
    }

    @Test
    fun `stale temporary and unreferenced bundles are removed`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val store = store(packaged)
        store.load()
        File(catalogDirectory, "bundles/7.tmp").apply { mkdirs() }
            .resolve("bundle.json").writeText("half written")
        store.install(CatalogSigning.signed(catalogBundle(2, listOf(catalogPipeline("ada/en")))))
        store.install(CatalogSigning.signed(catalogBundle(3, listOf(catalogPipeline("ada/en")))))

        val directories = File(catalogDirectory, "bundles").listFiles().orEmpty().map { it.name }
        assertEquals(listOf("3"), directories)
        assertEquals(3, database.catalogStateDao().read()?.downloaded)
    }

    @Test
    fun `a recipe change is applied only when its hashes change`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val changes = RecordingChanges()
        val store = store(packaged, changes = changes)
        store.load()
        store.install(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-2")))
                )
            )
        )

        assertEquals(1, changes.applied.size)
        val change = changes.applied.single()
        assertEquals("ada/en", change.pipelineId)
        assertTrue(change.cardChanged)
        assertFalse(change.latestChanged)
        assertEquals(1, change.previousBundle)
        assertEquals(2, change.bundleVersion)

        store.install(
            CatalogSigning.signed(
                catalogBundle(
                    3,
                    listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-2")))
                )
            )
        )
        assertEquals(1, changes.applied.size)

        store.install(
            CatalogSigning.signed(
                catalogBundle(
                    4,
                    listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-3")))
                )
            )
        )
        assertEquals(2, changes.applied.size)
        assertEquals(3, changes.applied.last().previousBundle)
        assertEquals(4, changes.applied.last().bundleVersion)
    }

    @Test
    fun `reset returns to the packaged bundle and allows the same version again`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val store = store(packaged)
        store.load()
        store.install(CatalogSigning.signed(catalogBundle(2, listOf(catalogPipeline("ada/en")))))
        assertTrue(store.markRecipeWorked("ada/en"))

        val reset = store.reset()

        assertEquals(1, reset.version)
        assertEquals(1, reset.highestSeen)
        assertNull(reset.downloadedVersion)
        assertFalse(File(catalogDirectory, "bundles").exists())
        assertEquals(
            CatalogInstall.Activated(2),
            store.install(
                CatalogSigning.signed(catalogBundle(2, listOf(catalogPipeline("ada/en"))))
            )
        )
        assertEquals(2, store.load().version)
    }

    @Test
    fun `concurrent loads share one packaged read and one activation`() = runTest {
        val packagedReader = CountingPackaged(
            CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        )
        val store = CatalogStore(
            database,
            catalogDirectory,
            packagedReader,
            CatalogSigning.reader(),
            SourceSelectionMover.None,
            RecipeChangeApplier.None,
            Clock { 1_000L },
            Dispatchers.IO,
            NoopLogger,
            NoCatalogStep
        )
        val states = coroutineScope {
            listOf(async { store.load() }, async { store.load() }).awaitAll()
        }

        assertEquals(1, packagedReader.reads)
        assertEquals(states[0], states[1])
        assertEquals(1, states[0].version)
    }

    @Test
    fun `a kill after the bundle file is written keeps the old catalog`() = runTest {
        val state = restartAfterKill(CatalogStep.BUNDLE_WRITTEN)

        assertEquals(1, state.version)
        assertNull(state.downloadedVersion)
        assertNull(state.pipeline("beta/en"))
        assertFalse(File(catalogDirectory, "bundles/2").exists())
    }

    @Test
    fun `a kill after the download is recorded activates the new catalog`() = runTest {
        val state = restartAfterKill(CatalogStep.DOWNLOAD_RECORDED)

        assertEquals(2, state.version)
        assertEquals(2, state.downloadedVersion)
        assertNotNull(state.pipeline("beta/en"))
    }

    @Test
    fun `a kill inside activation activates the downloaded bundle on restart`() = runTest {
        val state = restartAfterKill(CatalogStep.ACTIVATION_STARTED)

        assertEquals(2, state.version)
        assertEquals(2, state.downloadedVersion)
        assertNotNull(state.pipeline("beta/en"))
        assertEquals(2, state.highestSeen)
    }

    @Test
    fun `a kill after activation keeps the new catalog`() = runTest {
        val state = restartAfterKill(CatalogStep.ACTIVATION_COMMITTED)

        assertEquals(2, state.version)
        assertEquals(2, state.downloadedVersion)
        assertNotNull(state.pipeline("beta/en"))
    }

    @Test
    fun `an app update reports the stored hash change`() = runTest {
        store(CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))).load()

        val changes = RecordingChanges()
        val updated = store(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-2")))
                )
            ),
            changes = changes
        )
        val state = updated.load()

        assertEquals(2, state.version)
        val change = changes.applied.single()
        assertEquals("ada/en", change.pipelineId)
        assertEquals("card-1#1", change.previous.card)
        assertEquals("card-2", change.current.hashes.card)
        assertEquals(1, change.previousBundle)
        assertEquals(2, change.bundleVersion)
    }

    @Test
    fun `a paused pipeline keeps the hashes of the recipe it last applied`() = runTest {
        val store =
            store(CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en")))))
        store.load()
        store.install(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(
                        catalogPipeline(
                            "ada/en",
                            state = PipelineState.PAUSED,
                            hashes = catalogHashes(card = "card-2")
                        )
                    )
                )
            )
        )

        assertEquals("card-1#1", database.pipelineDao().byId("ada/en")?.cardHash)

        val changes = RecordingChanges()
        store(
            CatalogSigning.signed(
                catalogBundle(
                    3,
                    listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-3")))
                )
            ),
            changes = changes
        ).load()

        assertEquals("card-1#1", changes.applied.single().previous.card)
        assertEquals("card-3#1", checkNotNull(database.pipelineDao().byId("ada/en")).cardHash)
    }

    @Test
    fun `a pipeline waiting for an update keeps what it last applied`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        store(packaged).load()

        val waiting = CatalogSigning.signed(
            catalogBundle(2, listOf(catalogPipeline("ada/en", minEngine = 2)))
        )
        assertEquals(2, store(waiting).load().version)
        assertEquals("card-1#1", database.pipelineDao().byId("ada/en")?.cardHash)

        val changes = RecordingChanges()
        store(
            CatalogSigning.signed(
                catalogBundle(
                    3,
                    listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-3")))
                )
            ),
            changes = changes
        ).load()

        assertEquals("card-1#1", changes.applied.single().previous.card)
        assertEquals("card-3#1", database.pipelineDao().byId("ada/en")?.cardHash)
    }

    @Test
    fun `an undone recipe without a good bundle still runs the bundle recipe`() = runTest {
        store(CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))).load()
        val row = checkNotNull(database.recipeStateDao().byPipeline("ada/en"))
        database.recipeStateDao().save(row.copy(goodBundle = null, undoneIn = 1))

        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val state = store(packaged).load()

        val ada = checkNotNull(state.pipeline("ada/en"))
        assertEquals(CatalogStatus.ACTIVE, ada.status)
        assertEquals(1, ada.supplyVersion)
        assertNotNull(ada.revision)
    }

    @Test
    fun `an activation failure refuses the install and keeps the old catalog`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val store = store(packaged, changes = FailingChanges())
        store.load()

        val result = store.install(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-2")))
                )
            )
        )

        assertTrue(result is CatalogInstall.Refused)
        assertTrue(
            (result as CatalogInstall.Refused).reason is CatalogInstallFailure.Activation
        )
        assertNull(database.catalogStateDao().read()?.downloaded)
        assertEquals(1, checkNotNull(store.state.value).version)
        assertEquals("card-1#1", database.pipelineDao().byId("ada/en")?.cardHash)
        assertEquals(1, store(packaged, changes = FailingChanges()).load().version)
    }

    @Test
    fun `a stored bundle that fails to activate falls back to the previous one`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val first = store(packaged)
        first.load()
        first.install(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-2")))
                )
            )
        )

        val state = store(
            CatalogSigning.signed(
                catalogBundle(
                    3,
                    listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-3")))
                )
            ),
            changes = FailingChanges()
        ).load()

        assertEquals(2, state.version)
        assertEquals(2, state.downloadedVersion)
        assertEquals(2, database.catalogStateDao().read()?.downloaded)
    }

    @Test
    fun `a bundle that cannot be applied publishes its state without changes`() = runTest {
        store(CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))).load()

        val state = store(
            CatalogSigning.signed(
                catalogBundle(
                    3,
                    listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-3")))
                )
            ),
            changes = FailingChanges()
        ).load()

        assertEquals(3, state.version)
        assertEquals("card-3", checkNotNull(state.pipeline("ada/en")).revision?.hashes?.card)
        assertEquals("card-1#1", database.pipelineDao().byId("ada/en")?.cardHash)
    }

    private suspend fun restartAfterKill(step: CatalogStep): CatalogState {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val stopping = store(packaged, step = KillAt(step))
        stopping.load()
        val offered = CatalogSigning.signed(
            catalogBundle(
                2,
                listOf(
                    catalogPipeline("ada/en", hashes = catalogHashes(card = "card-2")),
                    catalogPipeline("beta/en")
                )
            )
        )
        try {
            stopping.install(offered)
        } catch (_: CatalogStop) {
            // The store stopped at the requested step; the restart below proves the state.
        }
        database.close()
        database = openTestDatabase(databaseFile)
        return store(packaged).load()
    }

    private fun store(
        packaged: SignedBundle?,
        selection: SourceSelectionMover = SourceSelectionMover.None,
        changes: RecipeChangeApplier = RecipeChangeApplier.None,
        step: CatalogStepListener = NoCatalogStep
    ): CatalogStore = CatalogStore(
        database,
        catalogDirectory,
        PackagedBundle { packaged },
        CatalogSigning.reader(),
        selection,
        changes,
        Clock { 1_000L },
        Dispatchers.IO,
        NoopLogger,
        step
    )

    private fun coverageRecords(pipelineId: String): CoverageEntity = CoverageEntity(
        pipelineId = pipelineId,
        listId = "main",
        newestAt = 10,
        oldestAt = 5,
        cursor = null,
        ended = null,
        updatedAt = 1
    )
}

package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.Dispatchers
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
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.data.store.testArticle
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.recipe.Card
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.TextOp

/** Recipe changes seen through the store: mixed hashes, generation and the undo round trip. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RecipeActivationStoreTest {
    private val databaseFile = File("build/tmp/recipe-activation-store/database.db")
    private val catalogDirectory = File("build/tmp/recipe-activation-store/files")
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
    fun `an app output version change moves only the mixed card and article hashes`() = runTest {
        val packaged = CatalogSigning.signed(
            catalogBundle(1, listOf(catalogPipeline("ada/en")))
        )
        store(packaged, outputVersion = 1).load()
        assertEquals("card-1#1", database.pipelineDao().byId("ada/en")?.cardHash)
        assertEquals("article-1#1", database.pipelineDao().byId("ada/en")?.articleHash)

        val updated = store(packaged, outputVersion = 2)
        val state = updated.load()

        val row = checkNotNull(database.pipelineDao().byId("ada/en"))
        assertEquals("card-1#2", row.cardHash)
        assertEquals("article-1#2", row.articleHash)
        assertEquals("latest-1", row.latestHash)
        assertEquals("history-1", row.historyHash)
        val ada = checkNotNull(state.pipeline("ada/en"))
        assertEquals(1, ada.generation)
        assertEquals(1, updated.generation("ada/en"))
        assertTrue(updated.isCurrent("ada/en", 1))
        assertFalse(updated.isCurrent("ada/en", 0))
        assertEquals(0, updated.pendingCards("ada/en"))
    }

    @Test
    fun `a restart without a change keeps the generation`() = runTest {
        val packaged = CatalogSigning.signed(
            catalogBundle(1, listOf(catalogPipeline("ada/en")))
        )
        store(packaged, outputVersion = 1).load()
        val changed = store(packaged, outputVersion = 2)
        assertEquals(1, checkNotNull(changed.load().pipeline("ada/en")).generation)

        restart()
        val second = store(packaged, outputVersion = 2)
        val state = second.load()

        assertEquals(1, checkNotNull(state.pipeline("ada/en")).generation)
        assertEquals(1L, database.recipeStateDao().generation("ada/en"))
        assertTrue(second.isCurrent("ada/en", 1))
        assertFalse(second.isCurrent("ada/en", 0))
    }

    @Test
    fun `three recipe failures undo once and stay across restarts`() = runTest {
        val v1 = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val first = store(v1)
        first.load()
        assertTrue(
            first.install(
                CatalogSigning.signed(catalogBundle(2, listOf(catalogPipeline("ada/en"))))
            ) is CatalogInstall.Activated
        )
        assertTrue(first.markRecipeWorked("ada/en"))

        val v3 = CatalogSigning.signed(
            catalogBundle(
                3,
                listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-2")))
            )
        )
        val second = store(v3)
        val before = second.load()
        assertEquals(3, checkNotNull(before.pipeline("ada/en")).supplyVersion)
        assertEquals(1, checkNotNull(before.pipeline("ada/en")).generation)
        assertEquals("card-2#1", database.pipelineDao().byId("ada/en")?.cardHash)

        assertFalse(second.recordRecipeFailure("ada/en", FailureKind.OFFLINE))
        assertFalse(second.recordRecipeFailure("ada/en", FailureKind.HTTP))
        assertFalse(second.recordRecipeFailure("ada/en", FailureKind.BOT_CHECK))
        assertTrue(second.recordRecipeFailure("ada/en", FailureKind.WRONG_TYPE))
        assertEquals(1, database.recipeStateDao().byPipeline("ada/en")?.recipeFailures)

        restart()
        val third = store(v3)
        third.load()
        assertEquals(1, database.recipeStateDao().byPipeline("ada/en")?.recipeFailures)
        assertEquals(1, third.generation("ada/en"))

        assertTrue(third.recordRecipeFailure("ada/en", FailureKind.NO_ITEMS))
        assertTrue(third.recordRecipeFailure("ada/en", FailureKind.CHECKS_FAILED))

        val undone = checkNotNull(third.state.value)
        val ada = checkNotNull(undone.pipeline("ada/en"))
        assertEquals(2, ada.supplyVersion)
        assertEquals("card-1", ada.revision?.hashes?.card)
        assertEquals(2, third.generation("ada/en"))
        assertTrue(third.isCurrent("ada/en", 2))
        assertFalse(third.isCurrent("ada/en", 1))
        val row = checkNotNull(database.recipeStateDao().byPipeline("ada/en"))
        assertEquals(2, row.activeBundle)
        assertEquals(3, row.undoneIn)
        assertEquals(0, row.recipeFailures)

        restart()
        val fourth = store(v3)
        val restarted = fourth.load()
        assertEquals(2, checkNotNull(restarted.pipeline("ada/en")).supplyVersion)
        assertEquals(2, fourth.generation("ada/en"))
        assertEquals(3, database.recipeStateDao().byPipeline("ada/en")?.undoneIn)

        val v4 = CatalogSigning.signed(
            catalogBundle(
                4,
                listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-3")))
            )
        )
        val fifth = store(v4)
        val next = fifth.load()
        assertEquals(4, checkNotNull(next.pipeline("ada/en")).supplyVersion)
        assertEquals(3, fifth.generation("ada/en"))
    }

    @Test
    fun `cards left dirty by an activation finish after a restart`() = runTest {
        val v1 = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val first = store(v1, budget = 0)
        first.load()
        database.withWriteTransaction {
            repeat(6) { index ->
                database.articleDao().insert(
                    testArticle("ada-$index", pipelineId = "ada/en").copy(
                        titleRaw = "Headline $index - Old",
                        title = "Headline $index - Old",
                        excerptRaw = "Excerpt $index - Old",
                        excerpt = "Excerpt $index - Old"
                    )
                )
            }
        }

        val v2 = CatalogSigning.signed(
            catalogBundle(
                2,
                listOf(
                    catalogPipeline(
                        "ada/en",
                        hashes = catalogHashes(card = "card-2"),
                        recipe = oldCardRecipe()
                    )
                )
            )
        )
        assertTrue(first.install(v2) is CatalogInstall.Activated)

        assertEquals(6, first.pendingCards("ada/en"))
        assertEquals("Headline 0 - Old", database.articleDao().byId("ada-0")?.title)

        restart()
        val second = store(v2)
        second.load()
        assertEquals(6, second.pendingCards("ada/en"))
        second.cleanPendingCards()

        assertEquals(0, second.pendingCards("ada/en"))
        assertEquals("Headline 0", database.articleDao().byId("ada-0")?.title)
        assertEquals("Excerpt 0", database.articleDao().byId("ada-0")?.excerpt)
    }

    @Test
    fun `a save checks the generation inside its own transaction`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        store(packaged, outputVersion = 1).load()
        val changed = store(packaged, outputVersion = 2)
        changed.load()

        val stale = changed.saveIfCurrent("ada/en", 0) {
            database.articleDao().insert(testArticle("stale", pipelineId = "ada/en"))
        }
        assertNull(stale)
        assertFalse(database.articleDao().existsById("stale"))

        val fresh = changed.saveIfCurrent("ada/en", 1) {
            database.articleDao().insert(testArticle("fresh", pipelineId = "ada/en"))
        }
        assertNotNull(fresh)
        assertTrue(database.articleDao().existsById("fresh"))
    }

    @Test
    fun `fifty-six changed pipelines mark cards dirty without cleaning at start`() = runTest {
        val ids = (0 until PIPELINES).map { "p%02d/en".format(it) }
        val packaged = CatalogSigning.signed(
            catalogBundle(1, ids.map { catalogPipeline(it, recipe = oldCardRecipe()) })
        )
        val first = store(packaged, outputVersion = 1)
        first.load()
        database.withWriteTransaction {
            ids.forEach { id ->
                repeat(STORIES_PER_PIPELINE) { index ->
                    database.articleDao().insert(
                        testArticle("$id-$index", pipelineId = id).copy(
                            url = "https://${id.substringBefore('/')}.example/news/$index",
                            titleRaw = "Headline $index - Old",
                            title = "Headline $index - Old",
                            excerptRaw = "Excerpt $index - Old",
                            excerpt = "Excerpt $index - Old"
                        )
                    )
                }
            }
        }

        val changed = store(packaged, outputVersion = 2)
        val start = System.nanoTime()
        changed.load()
        val activationMillis = (System.nanoTime() - start) / 1_000_000L

        val total = ids.sumOf { changed.pendingCards(it) }
        assertEquals(PIPELINES * STORIES_PER_PIPELINE, total)
        assertEquals("Headline 0 - Old", database.articleDao().byId("p00/en-0")?.title)

        // A plain load never cleans; only the cleaning call does.
        store(packaged, outputVersion = 2).load()
        assertEquals(PIPELINES * STORIES_PER_PIPELINE, ids.sumOf { changed.pendingCards(it) })

        val cleanupStart = System.nanoTime()
        var cleaned = 0
        repeat(MAX_CLEANING_CALLS) {
            if (cleaned < PIPELINES * STORIES_PER_PIPELINE) {
                cleaned += changed.cleanPendingCards()
            }
        }
        val cleanupMillis = (System.nanoTime() - cleanupStart) / 1_000_000L
        assertEquals(PIPELINES * STORIES_PER_PIPELINE, cleaned)
        assertEquals(0, ids.sumOf { changed.pendingCards(it) })
        assertEquals("Headline 0", database.articleDao().byId("p00/en-0")?.title)

        println(
            "all pipelines changed: activation=${activationMillis}ms " +
                "cleanup=${cleanupMillis}ms rows=${PIPELINES * STORIES_PER_PIPELINE}"
        )
        assertTrue("activation took $activationMillis ms", activationMillis < 3_000L)
    }

    @Test
    fun `a later bundle whose recipe never works is undone too`() = runTest {
        val v1 = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val first = store(v1)
        first.load()
        assertTrue(first.markRecipeWorked("ada/en"))

        val v2 = CatalogSigning.signed(
            catalogBundle(
                2,
                listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-2")))
            )
        )
        assertTrue(first.install(v2) is CatalogInstall.Activated)
        failThree(first)
        val afterFirst = checkNotNull(first.state.value?.pipeline("ada/en"))
        assertEquals(1, afterFirst.supplyVersion)
        assertEquals(2, database.recipeStateDao().byPipeline("ada/en")?.undoneIn)
        assertTrue(first.markRecipeWorked("ada/en"))

        val v3 = CatalogSigning.signed(
            catalogBundle(
                3,
                listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-3")))
            )
        )
        assertTrue(first.install(v3) is CatalogInstall.Activated)
        val third = store(v1)
        third.load()
        val before = checkNotNull(third.state.value?.pipeline("ada/en"))
        assertEquals(3, before.supplyVersion)
        assertEquals(3, third.generation("ada/en"))

        failThree(third)
        val undone = checkNotNull(third.state.value?.pipeline("ada/en"))
        assertEquals(1, undone.supplyVersion)
        assertEquals(3, database.recipeStateDao().byPipeline("ada/en")?.undoneIn)
        assertEquals(4, third.generation("ada/en"))
        assertEquals("card-1#1", database.pipelineDao().byId("ada/en")?.cardHash)
    }

    @Test
    fun `a recipe that worked before a site change is not undone`() = runTest {
        val v1 = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val first = store(v1)
        first.load()
        assertTrue(first.markRecipeWorked("ada/en"))

        val v2 = CatalogSigning.signed(catalogBundle(2, listOf(catalogPipeline("ada/en"))))
        assertTrue(first.install(v2) is CatalogInstall.Activated)
        assertTrue(first.markRecipeWorked("ada/en"))

        failThree(first)
        val row = checkNotNull(database.recipeStateDao().byPipeline("ada/en"))
        assertNull(row.undoneIn)
        assertEquals(3, row.recipeFailures)
        assertEquals(0, row.generation)
        assertEquals(2, checkNotNull(first.state.value?.pipeline("ada/en")).supplyVersion)
    }

    @Test
    fun `a newer packaged bundle after an undo tries the new recipe`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        store(packaged).load()
        val row = checkNotNull(database.recipeStateDao().byPipeline("ada/en"))
        database.recipeStateDao().save(row.copy(goodBundle = 1, undoneIn = 1))

        val next = store(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(catalogPipeline("ada/en", hashes = catalogHashes(card = "card-2")))
                )
            )
        ).load()

        assertEquals(2, checkNotNull(next.pipeline("ada/en")).supplyVersion)
        assertEquals("card-2", checkNotNull(next.pipeline("ada/en")).revision?.hashes?.card)
    }

    @Test
    fun `a third recipe failure asks for an update check and other failures never do`() = runTest {
        var checks = 0
        val store = store(
            CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en")))),
            onRecipeFailing = { checks++ }
        )
        store.load()

        repeat(5) { store.recordRecipeFailure("ada/en", FailureKind.HTTP) }
        store.recordRecipeFailure("ada/en", FailureKind.NO_ITEMS)
        store.recordRecipeFailure("ada/en", FailureKind.NO_ITEMS)
        assertEquals(0, checks)

        store.recordRecipeFailure("ada/en", FailureKind.NO_ITEMS)
        assertEquals(1, checks)

        store.markRecipeWorked("ada/en")
        store.recordRecipeFailure("ada/en", FailureKind.NO_ITEMS)
        assertEquals(1, checks)
    }

    private suspend fun failThree(store: CatalogStore) {
        assertTrue(store.recordRecipeFailure("ada/en", FailureKind.NO_ITEMS))
        assertTrue(store.recordRecipeFailure("ada/en", FailureKind.CHECKS_FAILED))
        assertTrue(store.recordRecipeFailure("ada/en", FailureKind.WRONG_TYPE))
    }

    private suspend fun restart() {
        database.close()
        database = openTestDatabase(databaseFile)
    }

    private fun oldCardRecipe(): Recipe = catalogRecipe().copy(
        card = Card(
            title = listOf(TextOp(cutEnd = RecipePattern("""\s*-\s*Old"""))),
            excerpt = listOf(TextOp(cutFrom = RecipePattern("""\s*-\s*Old""")))
        )
    )

    private fun store(
        bundle: SignedBundle?,
        outputVersion: Int = 1,
        budget: Long = 1_000L,
        onRecipeFailing: () -> Unit = {}
    ): CatalogStore = CatalogStore(
        database = database,
        directory = catalogDirectory,
        packaged = PackagedBundle { bundle },
        reader = CatalogSigning.reader(),
        clock = Clock { 1_000L },
        dispatcher = Dispatchers.IO,
        outputVersion = outputVersion,
        cardBudgetMillis = budget,
        onRecipeFailing = onRecipeFailing
    )

    private companion object {
        const val PIPELINES = 56
        const val STORIES_PER_PIPELINE = 100
        const val MAX_CLEANING_CALLS = 40
    }
}

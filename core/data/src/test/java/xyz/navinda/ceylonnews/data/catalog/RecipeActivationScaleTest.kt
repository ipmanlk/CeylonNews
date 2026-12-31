package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.ArticleKeyEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.data.store.testArticle
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.recipe.Card
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.TextOp

/**
 * A full shelf of stored stories. A card change and a host move each run inside one
 * activation, so this reports how long the two repairs take at the size the app expects.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RecipeActivationScaleTest {
    private val databaseFile = File("build/tmp/recipe-activation-scale/database.db")
    private val catalogDirectory = File("build/tmp/recipe-activation-scale/files")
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
    fun `a card change and a host move stay quick at 36000 stories`() = runTest {
        val packaged = CatalogSigning.signed(
            catalogBundle(1, listOf(catalogPipeline("ada/en")))
        )
        val store = store(packaged)
        store.load()
        val seeded = seedStories()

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
        val cardStart = System.nanoTime()
        assertTrue(store.install(v2) is CatalogInstall.Activated)
        val cardMillis = (System.nanoTime() - cardStart) / 1_000_000L
        val dirtyAfter = store.pendingCards("ada/en")
        assertEquals(STORIES, dirtyAfter)
        assertEquals("Headline 123 - Old", database.articleDao().byId("story-123")?.title)

        val cleanupStart = System.nanoTime()
        var cleaned = 0
        var calls = 0
        while (store.pendingCards("ada/en") > 0 && calls < MAX_CLEANING_CALLS) {
            cleaned += store.cleanPendingCards()
            calls++
        }
        val cleanupMillis = (System.nanoTime() - cleanupStart) / 1_000_000L
        assertEquals(STORIES, cleaned)
        assertEquals(0, store.pendingCards("ada/en"))
        assertEquals("Headline 123", database.articleDao().byId("story-123")?.title)

        val moveStart = System.nanoTime()
        assertTrue(
            store.install(
                CatalogSigning.signed(
                    catalogBundle(
                        3,
                        listOf(
                            catalogPipeline(
                                "ada/en",
                                hashes = catalogHashes(
                                    card = "card-2",
                                    history = "history-2"
                                ),
                                recipe = movedRecipe()
                            )
                        )
                    )
                )
            ) is CatalogInstall.Activated
        )
        val moveMillis = (System.nanoTime() - moveStart) / 1_000_000L
        assertEquals(STORIES, database.articleDao().countInPipeline("ada/en"))
        assertNotNull(database.articleDao().rowIdForKey("new.example/news/0"))
        assertNull(database.articleDao().rowIdForKey("old.example/news/0"))
        assertEquals(
            "https://new.example/news/0",
            database.articleDao().byId("story-0")?.url
        )
        assertEquals(
            STORIES,
            database.catalogDao().keysForPipeline("ada/en")
                .count { it.key.startsWith("new.example/") }
        )
        println(
            "recipe activation at $STORIES stories: seed=${seeded}ms card=${cardMillis}ms " +
                "dirty=$dirtyAfter cleanup=${cleanupMillis}ms calls=$calls " +
                "domain=${moveMillis}ms"
        )
        assertTrue("card activation took $cardMillis ms", cardMillis < 3_000L)
        assertTrue("card cleanup took $cleanupMillis ms", cleanupMillis < BOUND_MILLIS)
        assertTrue("domain move took $moveMillis ms", moveMillis < BOUND_MILLIS)
    }

    private suspend fun seedStories(): Long {
        val start = System.nanoTime()
        database.withWriteTransaction {
            repeat(STORIES) { index ->
                val row = database.articleDao().insert(
                    testArticle(
                        "story-$index",
                        pipelineId = "ada/en",
                        title = "Headline $index - Old",
                        excerpt = "Excerpt $index - Old",
                        sortAt = BASE_TIME + index
                    ).copy(
                        url = "https://old.example/news/$index",
                        titleRaw = "Headline $index - Old",
                        excerptRaw = "Excerpt $index - Old"
                    )
                )
                database.articleDao().insertKey(
                    ArticleKeyEntity("old.example/news/$index", row)
                )
            }
        }
        return (System.nanoTime() - start) / 1_000_000L
    }

    private fun oldCardRecipe(): Recipe = catalogRecipe().copy(
        card = Card(
            title = listOf(TextOp(cutEnd = RecipePattern("""\s*-\s*Old"""))),
            excerpt = listOf(TextOp(cutFrom = RecipePattern("""\s*-\s*Old""")))
        )
    )

    private fun movedRecipe(): Recipe = oldCardRecipe().copy(
        site = catalogRecipe().site.copy(
            hostAliases = mapOf("old.example" to "new.example")
        )
    )

    private fun store(bundle: SignedBundle?): CatalogStore = CatalogStore(
        database = database,
        directory = catalogDirectory,
        packaged = PackagedBundle { bundle },
        reader = CatalogSigning.reader(),
        clock = Clock { BASE_TIME },
        dispatcher = Dispatchers.IO
    )

    private companion object {
        const val STORIES = 36_000
        const val BASE_TIME = 1_700_000_000_000L
        const val BOUND_MILLIS = 120_000L
        const val MAX_CLEANING_CALLS = 60
    }
}

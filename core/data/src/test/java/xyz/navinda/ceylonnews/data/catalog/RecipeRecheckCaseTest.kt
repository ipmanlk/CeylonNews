package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.RejectedEntity
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.recipe.EngineLevel
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.HistoryList
import xyz.navinda.ceylonnews.ingest.recipe.HistoryParse
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.ParseAs
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeHashes
import xyz.navinda.ceylonnews.ingest.recipe.RecipeRevision
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/** The recheck window after a wrong filter is fixed, against a real store. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RecipeRecheckCaseTest {
    private val databaseFile = File("build/tmp/recipe-recheck/database.db")
    private val nowMillis = 1_700_000_000_000L
    private val clock = Clock { nowMillis }
    private lateinit var database: NewsDatabase
    private lateinit var activation: RecipeActivation

    @Before
    fun setUp() {
        deleteTestDatabase(databaseFile)
        database = openTestDatabase(databaseFile)
        activation = RecipeActivation(database, clock, CARD_BUDGET)
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(databaseFile)
    }

    /** A filter hid stories for weeks, so the recheck reaches back to the oldest hidden one. */
    @Test
    fun `case 49 a wrong filter rechecks back to the oldest hidden story inside thirty days`() =
        runTest {
            saveCoverage("ada/en", "main", nowMillis - HOUR, nowMillis - SIXTY_DAYS)
            database.rejectedDao().save(
                RejectedEntity("hidden", "ada/en", "checks", "rule", nowMillis - TWENTY_DAYS)
            )

            database.withWriteTransaction {
                activation.apply(
                    change(
                        "ada/en",
                        catalogRecipe(),
                        historyRecipe(recheckDays = 3, lists = listOf("main")),
                        history = "history-2"
                    )
                )
            }

            val range = checkNotNull(CoverageStore(database).loadList("ada/en", "main").top)
            assertEquals(Instant.ofEpochMilli(nowMillis - TWENTY_DAYS), range.newestAt)
            assertEquals(Instant.ofEpochMilli(nowMillis - SIXTY_DAYS), range.oldestAt)
            assertNull(range.cursor)
            assertEquals(0, database.rejectedDao().presentKeys(listOf("hidden")).size)
        }

    private fun change(
        pipelineId: String,
        previousRecipe: Recipe,
        currentRecipe: Recipe,
        history: String
    ): RecipeChange = RecipeChange(
        pipelineId = pipelineId,
        previous = AppliedHashes.of(catalogHashes()),
        previousRecipe = previousRecipe,
        current = RecipeRevision(
            EngineLevel.CURRENT,
            RecipeHashes("card-1", "latest-1", history, "article-1"),
            currentRecipe
        ),
        previousBundle = 1,
        bundleVersion = 2
    )

    private suspend fun saveCoverage(
        pipelineId: String,
        listId: String,
        newest: Long,
        oldest: Long
    ) {
        CoverageStore(database).saveList(
            pipelineId,
            listId,
            listOf(
                CoverageRange(
                    listId = listId,
                    newestAt = Instant.ofEpochMilli(newest),
                    oldestAt = Instant.ofEpochMilli(oldest),
                    cursor = Cursor.Page(page = 2)
                )
            ),
            nowMillis
        )
    }

    private fun historyRecipe(recheckDays: Int, lists: List<String>): Recipe =
        catalogRecipe().copy(
            history = History.Pages(
                fetch = Fetch(url = "https://ada.example/archive"),
                parse = HistoryParse.Given(Parse(kind = ParseAs.HTML, items = "article")),
                lists = lists.map { HistoryList(it) },
                pager = Pager.None(),
                recheckDays = recheckDays
            )
        )

    private companion object {
        const val CARD_BUDGET = 10_000L
        const val HOUR = 3_600_000L
        const val TWENTY_DAYS = 20 * 24 * 3_600_000L
        const val SIXTY_DAYS = 60 * 24 * 3_600_000L
    }
}

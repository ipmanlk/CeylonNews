package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.Instant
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
import xyz.navinda.ceylonnews.data.store.ArticleBodyEntity
import xyz.navinda.ceylonnews.data.store.ArticleKeyEntity
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.data.store.FillAttemptEntity
import xyz.navinda.ceylonnews.data.store.FolderEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.store.RecipeStateEntity
import xyz.navinda.ceylonnews.data.store.RejectedEntity
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.data.store.testArticle
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.recipe.Card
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
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.RecipeRevision
import xyz.navinda.ceylonnews.ingest.recipe.TextOp
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/**
 * Each row of section 4.5 repairs only its own kind of stored data. A domain move leaves
 * one story, and the recheck reaches back to a story the old rules hid.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RecipeActivationTest {
    private val databaseFile = File("build/tmp/recipe-activation/database.db")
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

    @Test
    fun `a card change marks the stored raw card dirty and cleans it later`() = runTest {
        val old = catalogRecipe()
        val new = old.copy(
            card = Card(
                title = listOf(TextOp(cutEnd = RecipePattern("""\s*-\s*Old"""))),
                excerpt = listOf(TextOp(cutFrom = RecipePattern("""\s*-\s*Old""")))
            )
        )
        database.articleDao().insert(
            testArticle("ada", pipelineId = "ada/en").copy(
                titleRaw = "Headline - Old",
                title = "Headline - Old",
                excerptRaw = "Excerpt - Old",
                excerpt = "Excerpt - Old"
            )
        )
        database.articleDao().insert(
            testArticle("beta", pipelineId = "beta/en").copy(
                titleRaw = "Other - Old",
                title = "Other - Old"
            )
        )
        database.pipelineDao().save(
            PipelineEntity(id = "ada/en", etag = "\"tag\"", lastModified = "yesterday")
        )
        database.recipeStateDao().save(RecipeStateEntity("ada/en", activeBundle = 1))

        apply(change("ada/en", old, new, card = "card-2"))

        assertEquals("Headline - Old", database.articleDao().byId("ada")?.title)
        assertEquals(1, activation.pendingCards("ada/en"))
        assertEquals(1, activation.cleanCards("ada/en", new.card, generation = 0))

        val cleaned = checkNotNull(database.articleDao().byId("ada"))
        assertEquals("Headline", cleaned.title)
        assertEquals("Excerpt", cleaned.excerpt)
        assertFalse(cleaned.cardDirty)
        val other = checkNotNull(database.articleDao().byId("beta"))
        assertEquals("Other - Old", other.title)
        assertFalse(other.cardDirty)
        assertEquals("\"tag\"", database.pipelineDao().byId("ada/en")?.etag)
    }

    @Test
    fun `card cleaning stops when the recipe generation moved`() = runTest {
        val old = catalogRecipe()
        val new = old.copy(
            card = Card(title = listOf(TextOp(cutEnd = RecipePattern("""\s*-\s*Old"""))))
        )
        database.articleDao().insert(
            testArticle("ada", pipelineId = "ada/en").copy(
                titleRaw = "Headline - Old",
                title = "Headline - Old"
            )
        )
        database.recipeStateDao().save(RecipeStateEntity("ada/en", activeBundle = 1))

        apply(change("ada/en", old, new, card = "card-2"))
        database.recipeStateDao().save(
            RecipeStateEntity("ada/en", activeBundle = 2, generation = 1)
        )

        assertEquals(0, activation.cleanCards("ada/en", new.card, generation = 0))
        assertEquals("Headline - Old", database.articleDao().byId("ada")?.title)
        assertEquals(1, activation.cleanCards("ada/en", new.card, generation = 1))
        assertEquals("Headline", database.articleDao().byId("ada")?.title)
    }

    @Test
    fun `a latest change drops validators and shortens the recent coverage`() = runTest {
        saveCoverage("ada/en", "main", nowMillis - HOUR, nowMillis - TEN_DAYS, Cursor.Page(2))
        database.pipelineDao().save(
            PipelineEntity(id = "ada/en", etag = "\"tag\"", lastModified = "yesterday")
        )
        database.rejectedDao().save(RejectedEntity("hidden", "ada/en", "checks", "rule", nowMillis))
        database.recipeStateDao().save(RecipeStateEntity("ada/en", activeBundle = 1))

        apply(change("ada/en", catalogRecipe(), catalogRecipe(), latest = "latest-2"))

        assertNull(database.pipelineDao().byId("ada/en")?.etag)
        val coverage = CoverageStore(database).loadList("ada/en", "main")
        val range = checkNotNull(coverage.top)
        assertEquals(Instant.ofEpochMilli(nowMillis - THREE_DAYS), range.newestAt)
        assertEquals(Instant.ofEpochMilli(nowMillis - TEN_DAYS), range.oldestAt)
        assertNull(range.cursor)
        assertEquals(3, database.recipeStateDao().recheckPages("ada/en"))
        assertEquals(0, database.rejectedDao().presentKeys(listOf("hidden")).size)
    }

    @Test
    fun `a history change drops places and the coverage of lists the recipe no longer reads`() =
        runTest {
            saveCoverage("ada/en", "main", nowMillis - HOUR, nowMillis - TEN_DAYS, Cursor.Page(2))
            saveCoverage("ada/en", "extra", nowMillis - HOUR, nowMillis - TEN_DAYS, Cursor.Page(3))

            apply(
                change(
                    "ada/en",
                    catalogRecipe(),
                    historyRecipe(recheckDays = 3, lists = listOf("main")),
                    history = "history-2"
                )
            )

            val main = CoverageStore(database).loadList("ada/en", "main")
            assertNull(checkNotNull(main.top).cursor)
            assertTrue(CoverageStore(database).loadList("ada/en", "extra").ranges.isEmpty())
        }

    @Test
    fun `an article change marks stored bodies and leaves another pipeline`() = runTest {
        val row = database.articleDao().insert(testArticle("ada", pipelineId = "ada/en"))
        val other = database.articleDao().insert(testArticle("beta", pipelineId = "beta/en"))
        database.articleContentDao().saveBody(
            ArticleBodyEntity(articleRow = row, text = "old text", articleHash = "article-1")
        )
        database.articleContentDao().saveBody(
            ArticleBodyEntity(articleRow = other, text = "other", articleHash = "article-1")
        )

        apply(change("ada/en", catalogRecipe(), catalogRecipe(), article = "article-2"))

        assertNull(checkNotNull(database.articleContentDao().bodyFor(row)).articleHash)
        assertEquals(listOf(row), database.articleContentDao().dueForReprocessing("ada/en"))
        assertEquals(
            "article-1",
            checkNotNull(database.articleContentDao().bodyFor(other)).articleHash
        )
    }

    @Test
    fun `a latest history or article change drops fill attempts only for its pipeline`() =
        runTest {
            val key = "https://ada.example/story"
            val changes = listOf(
                change("ada/en", catalogRecipe(), catalogRecipe(), latest = "latest-2"),
                change("ada/en", catalogRecipe(), catalogRecipe(), history = "history-2"),
                change("ada/en", catalogRecipe(), catalogRecipe(), article = "article-2")
            )
            changes.forEach { change ->
                database.fillAttemptDao().save(
                    FillAttemptEntity("ada/en", key, attempts = 2, lastAttemptAt = nowMillis)
                )
                database.fillAttemptDao().save(
                    FillAttemptEntity("beta/en", key, attempts = 1, lastAttemptAt = nowMillis)
                )

                apply(change)

                assertNull(database.fillAttemptDao().byKey("ada/en", key))
                assertNotNull(database.fillAttemptDao().byKey("beta/en", key))
            }
        }

    @Test
    fun `a wrong filter rechecks back to the oldest hidden story and stops at 30 days`() = runTest {
        saveCoverage("ada/en", "main", nowMillis - HOUR, nowMillis - SIXTY_DAYS, Cursor.Page(2))
        database.rejectedDao().save(
            RejectedEntity("hidden", "ada/en", "checks", "rule", nowMillis - FORTY_DAYS)
        )

        apply(
            change(
                "ada/en",
                catalogRecipe(),
                historyRecipe(recheckDays = 3, lists = listOf("main")),
                history = "history-2"
            )
        )

        val range = checkNotNull(CoverageStore(database).loadList("ada/en", "main").top)
        assertEquals(Instant.ofEpochMilli(nowMillis - THIRTY_DAYS), range.newestAt)
        assertEquals(Instant.ofEpochMilli(nowMillis - SIXTY_DAYS), range.oldestAt)
        assertEquals(0, database.rejectedDao().presentKeys(listOf("hidden")).size)
    }

    @Test
    fun `recheck days zero keeps the coverage and only drops its place`() = runTest {
        saveCoverage("ada/en", "main", nowMillis - HOUR, nowMillis - TEN_DAYS, Cursor.Page(2))

        apply(
            change(
                "ada/en",
                catalogRecipe(),
                historyRecipe(recheckDays = 0, lists = listOf("main")),
                history = "history-2"
            )
        )

        val range = checkNotNull(CoverageStore(database).loadList("ada/en", "main").top)
        assertEquals(Instant.ofEpochMilli(nowMillis - TEN_DAYS), range.oldestAt)
        assertNull(range.cursor)
    }

    @Test
    fun `alias chains move three stories that meet one key into the oldest row`() = runTest {
        val oldest = database.articleDao().insert(
            testArticle(
                "oldest",
                pipelineId = "ada/en",
                title = "Oldest headline",
                firstSeenAt = 100,
                sortAt = 100
            ).copy(url = "https://old1.example/news/story")
        )
        val middle = database.articleDao().insert(
            testArticle(
                "middle",
                pipelineId = "ada/en",
                title = "Middle headline",
                firstSeenAt = 200,
                sortAt = 200
            ).copy(url = "https://old2.example/news/story")
        )
        val newest = database.articleDao().insert(
            testArticle(
                "newest",
                pipelineId = "ada/en",
                title = "Newest headline",
                firstSeenAt = 300,
                sortAt = 300
            ).copy(url = "https://new.example/news/story")
        )
        database.articleDao().insertKey(ArticleKeyEntity("old1.example/news/story", oldest))
        database.articleDao().insertKey(ArticleKeyEntity("old2.example/news/story", middle))
        database.articleDao().insertKey(ArticleKeyEntity("new.example/news/story", newest))
        database.articleContentDao().saveBody(
            ArticleBodyEntity(articleRow = middle, text = "the middle text")
        )
        database.savedArticleDao().saveFolder(FolderEntity("f9", "Reading", 1))
        database.savedArticleDao().save(saved("oldest", "f9"))
        database.readHistoryDao().markRead(newest, 500, 0.5f)

        val old = catalogRecipe()
        val new = old.copy(
            site = old.site.copy(
                hostAliases = mapOf(
                    "old1.example" to "mid.example",
                    "old2.example" to "mid.example",
                    "mid.example" to "new.example"
                )
            )
        )
        apply(change("ada/en", old, new, article = "article-2"))

        assertEquals(1, database.articleDao().countInPipeline("ada/en"))
        assertNotNull(database.articleDao().byId("oldest"))
        assertNull(database.articleDao().byId("middle"))
        assertNull(database.articleDao().byId("newest"))
        assertEquals(oldest, database.articleDao().rowIdForKey("new.example/news/story"))
        assertNull(database.articleDao().rowIdForKey("old1.example/news/story"))
        assertNull(database.articleDao().rowIdForKey("old2.example/news/story"))
        assertEquals("the middle text", database.articleContentDao().bodyFor(oldest)?.text)
        assertNotNull(database.readHistoryDao().byRow(oldest))
        assertEquals("f9", database.savedArticleDao().byArticleId("oldest")?.folderId)
        assertEquals(
            "https://new.example/news/story",
            database.articleDao().byId("oldest")?.url
        )
    }

    @Test
    fun `a host alias change rewrites keys and merges duplicates into the older saved story`() =
        runTest {
            val older = database.articleDao().insert(
                testArticle(
                    "older",
                    pipelineId = "ada/en",
                    title = "Older headline",
                    firstSeenAt = 100,
                    sortAt = 100
                ).copy(url = "https://old.example/news/story")
            )
            val newer = database.articleDao().insert(
                testArticle(
                    "newer",
                    pipelineId = "ada/en",
                    title = "Newer headline",
                    firstSeenAt = 200,
                    sortAt = 200
                ).copy(url = "https://new.example/news/story")
            )
            database.articleDao().insertKey(ArticleKeyEntity("old.example/news/story", older))
            database.articleDao().insertKey(ArticleKeyEntity("p:ada/en:publisher-1", older))
            database.articleDao().insertKey(ArticleKeyEntity("new.example/news/story", newer))
            database.articleContentDao().saveBody(
                ArticleBodyEntity(articleRow = newer, text = "the long article text")
            )
            database.savedArticleDao().saveFolder(FolderEntity("f1", "Reading", 1))
            database.savedArticleDao().save(saved("older", "f1"))
            database.readHistoryDao().markRead(newer, 500, 0.5f)
            database.articleDao().insert(
                testArticle("other", pipelineId = "beta/en")
                    .copy(url = "https://old.example/news/other")
            )

            val old = catalogRecipe()
            val new = old.copy(
                site = old.site.copy(hostAliases = mapOf("old.example" to "new.example"))
            )
            apply(change("ada/en", old, new, article = "article-2"))

            assertEquals(1, database.articleDao().countInPipeline("ada/en"))
            assertNotNull(database.articleDao().byId("older"))
            assertNull(database.articleDao().byId("newer"))
            assertEquals(
                older,
                database.articleDao().rowIdForKey("new.example/news/story")
            )
            assertNull(database.articleDao().rowIdForKey("old.example/news/story"))
            assertEquals(older, database.articleDao().rowIdForKey("p:ada/en:publisher-1"))
            assertEquals("f1", database.savedArticleDao().byArticleId("older")?.folderId)
            assertNotNull(database.readHistoryDao().byRow(older))
            assertEquals(
                "the long article text",
                database.articleContentDao().bodyFor(older)?.text
            )
            // The saved story reads its address through this row, so it moved with it.
            assertEquals(
                "https://new.example/news/story",
                database.articleDao().byId("older")?.url
            )
            assertEquals(
                "https://old.example/news/other",
                database.articleDao().byId("other")?.url
            )
        }

    private suspend fun apply(change: RecipeChange) {
        database.withWriteTransaction { activation.apply(change) }
    }

    private fun change(
        pipelineId: String,
        previousRecipe: Recipe,
        currentRecipe: Recipe,
        card: String = "card-1",
        latest: String = "latest-1",
        history: String = "history-1",
        article: String = "article-1"
    ): RecipeChange = RecipeChange(
        pipelineId = pipelineId,
        previous = AppliedHashes.of(catalogHashes()),
        previousRecipe = previousRecipe,
        current = RecipeRevision(
            EngineLevel.CURRENT,
            RecipeHashes(card, latest, history, article),
            currentRecipe
        ),
        previousBundle = 1,
        bundleVersion = 2
    )

    private suspend fun saveCoverage(
        pipelineId: String,
        listId: String,
        newest: Long,
        oldest: Long,
        cursor: Cursor
    ) {
        CoverageStore(database).saveList(
            pipelineId,
            listId,
            listOf(
                CoverageRange(
                    listId = listId,
                    newestAt = Instant.ofEpochMilli(newest),
                    oldestAt = Instant.ofEpochMilli(oldest),
                    cursor = cursor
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

    private fun saved(articleId: String, folderId: String?): SavedArticleEntity =
        SavedArticleEntity(
            articleId = articleId,
            savedAt = 1,
            title = "Saved headline",
            sourceName = "Publisher",
            ingestedAt = 1,
            folderId = folderId
        )

    private companion object {
        const val CARD_BUDGET = 10_000L
        const val HOUR = 3_600_000L
        const val THREE_DAYS = 3 * 24 * 3_600_000L
        const val TEN_DAYS = 10 * 24 * 3_600_000L
        const val THIRTY_DAYS = 30 * 24 * 3_600_000L
        const val FORTY_DAYS = 40 * 24 * 3_600_000L
        const val SIXTY_DAYS = 60 * 24 * 3_600_000L
    }
}

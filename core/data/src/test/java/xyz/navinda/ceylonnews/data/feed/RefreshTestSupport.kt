package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.catalog.CatalogSigning
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.PackagedBundle
import xyz.navinda.ceylonnews.data.catalog.RecipeActivation
import xyz.navinda.ceylonnews.data.catalog.SignedBundle
import xyz.navinda.ceylonnews.data.catalog.SourceSelectionMover
import xyz.navinda.ceylonnews.data.catalog.catalogBundle
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.catalog.catalogPipeline
import xyz.navinda.ceylonnews.data.catalog.catalogRecipe
import xyz.navinda.ceylonnews.data.settings.ALL_SOURCE_CHOICES
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ImageRef
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListPageRequest
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleContentBlock
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleSpan
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.HistoryList
import xyz.navinda.ceylonnews.ingest.recipe.HistoryParse
import xyz.navinda.ceylonnews.ingest.recipe.ImageReferer
import xyz.navinda.ceylonnews.ingest.recipe.LatestList
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.ParseAs
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeHashes
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/** The pipeline every refresh test runs against. */
internal const val TEST_PIPELINE = "ada/en"

/** A fixed instant the tests call now, a little after the recipes were published. */
internal val TEST_NOW: Instant = Instant.parse("2026-12-26T06:30:00Z")

/** A mutable clock the tests move forward between passes. */
internal class TestClock(var millis: Long = TEST_NOW.toEpochMilli()) : Clock {
    override fun nowMillis(): Long = millis

    fun advance(minutes: Long): TestClock {
        millis += minutes * 60_000L
        return this
    }

    fun instant(): Instant = Instant.ofEpochMilli(millis)
}

/** The calls a stub list runner received, so tests can see the validators that were sent. */
internal class StubLists(
    private val latestAnswer: suspend (LatestCall) -> ListResult,
    private val historyAnswer: suspend (HistoryCall) -> ListResult = {
        ListResult.Failed(FailureKind.NO_ITEMS, detail = "no history")
    }
) : ListRunner {
    data class LatestCall(
        val sourceId: String,
        val listId: String,
        val validators: Validators?,
        val lane: Lane,
        /** How many times this list has been asked, starting at zero. */
        val attempt: Int
    )

    data class HistoryCall(
        val sourceId: String,
        val listId: String,
        val cursor: Cursor?,
        val lane: Lane,
        val attempt: Int
    )

    /** Safe to read while a pass runs its pipelines at the same time. */
    val latestCalls = CopyOnWriteArrayList<LatestCall>()
    val historyCalls = CopyOnWriteArrayList<HistoryCall>()

    override suspend fun latest(
        recipe: Recipe,
        sourceId: String,
        validators: Validators?,
        lane: Lane,
        listId: String?,
        budget: RunBudget,
        pipelineId: String?
    ): ListResult {
        val id = listId ?: ListPageRequest.DEFAULT_LIST_ID
        val call = LatestCall(
            sourceId = sourceId,
            listId = id,
            validators = validators,
            lane = lane,
            attempt = latestCalls.count { it.sourceId == sourceId && it.listId == id }
        )
        latestCalls += call
        return latestAnswer(call)
    }

    override suspend fun history(
        recipe: Recipe,
        sourceId: String,
        cursor: Cursor?,
        lane: Lane,
        listId: String?,
        budget: RunBudget,
        pipelineId: String?
    ): ListResult {
        val id = listId ?: ListPageRequest.DEFAULT_LIST_ID
        val call = HistoryCall(
            sourceId = sourceId,
            listId = id,
            cursor = cursor,
            lane = lane,
            attempt = historyCalls.count { it.sourceId == sourceId && it.listId == id }
        )
        historyCalls += call
        return historyAnswer(call)
    }

    override suspend fun page(request: ListPageRequest): ListResult =
        error("The refresh service does not build its own pages")
}

/** An article runner that turns inline text into blocks without touching the network. */
internal class StubArticles(
    /** Addresses whose text cannot be read, so a test can make one article fail. */
    private val failFor: (String) -> Boolean = { false }
) : ArticleRunner {
    var processed = 0
        private set

    override suspend fun fetch(
        recipe: Recipe,
        sourceId: String,
        ref: ArticleRef,
        lane: Lane,
        budget: RunBudget
    ): RawArticle = RawArticle(url = ref.url, inlineBody = ref.inlineBody)

    override fun process(recipe: Recipe, raw: RawArticle): ArticleResult {
        processed++
        if (failFor(raw.url)) throw IllegalStateException("the article could not be read")
        val text = raw.inlineBody?.trim().orEmpty()
        return ArticleResult.Success(
            title = raw.title.orEmpty(),
            text = text,
            source = ArticleAs.INLINE,
            blocks = listOf(
                ArticleContentBlock.Paragraph(listOf(ArticleSpan(text)))
            )
        )
    }

    override suspend fun processLimited(recipe: Recipe, raw: RawArticle): ArticleResult =
        process(recipe, raw)
}

/** One latest list answer, ready for the stub runner. */
internal fun pageAnswer(
    items: List<Item>,
    listId: String = "main",
    answerNow: Instant = TEST_NOW,
    validators: Validators? = null,
    end: xyz.navinda.ceylonnews.ingest.timeline.EndEvidence? = null,
    next: Cursor? = null,
    period: xyz.navinda.ceylonnews.ingest.timeline.DatePeriod? = null,
    answerItems: Int = items.size
): ListResult.Page = ListResult.Page(
    items = items,
    next = next,
    end = end,
    validators = validators,
    answerNow = answerNow,
    listId = listId,
    answerItems = answerItems,
    period = period
)

/** One story as a list carries it, with an exact time unless told otherwise. */
internal fun storyItem(
    url: String,
    at: Instant? = TEST_NOW.minusSeconds(600),
    title: String = "Headline ${url.substringAfterLast('/')}",
    inlineBody: String? = null,
    rejected: String? = null,
    keys: List<ArticleKey> = listOf(ArticleKey(url)),
    precision: TimePrecision = TimePrecision.EXACT,
    filled: Boolean = true,
    image: ImageRef? = null
): Item = Item(
    keys = keys,
    url = url,
    titleRaw = title,
    excerptRaw = "Excerpt for $title",
    title = title,
    excerpt = "Excerpt for $title",
    filled = filled,
    image = image,
    time = at?.let { ParsedTime(it, precision, TimeSource.LIST, confidence = 90) },
    inlineBody = inlineBody,
    rejected = rejected
)

/** The catalog's recipe, with a newest list of its own and the given coverage. */
internal fun ownRecipe(
    covers: List<String> = emptyList(),
    lists: List<LatestList>? = null,
    history: History = History.Missing("No older list is available"),
    everyMinutes: Int = 30,
    imageReferer: ImageReferer = ImageReferer.ARTICLE
): Recipe {
    val base = catalogRecipe()
    val latest = base.latest as Listing.Own
    val covered = lists?.flatMap { it.covers.orEmpty() } ?: covers
    val resolvedHistory = if (history is History.Missing && covered.isNotEmpty()) {
        pagesHistory(covered)
    } else {
        history
    }
    return base.copy(
        latest = latest.copy(
            covers = covers,
            lists = lists,
            everyMinutes = everyMinutes
        ),
        article = base.article.copy(
            image = base.article.image.copy(referer = imageReferer)
        ),
        history = resolvedHistory
    )
}

/** The same newest request as the catalog recipe, but serving as the first older list too. */
internal fun sameAsHistoryRecipe(
    listIds: List<String> = listOf("main"),
    pager: Pager = Pager.Page(),
    everyMinutes: Int = 30
): Recipe {
    val base = catalogRecipe()
    return base.copy(
        latest = Listing.SameAsHistory(everyMinutes = everyMinutes),
        history = pagesHistory(listIds, pager)
    )
}

/** Older-story lists that page through numbered addresses. */
internal fun pagesHistory(
    listIds: List<String> = listOf("main"),
    pager: Pager = Pager.Page()
): History.Pages {
    val latest = catalogRecipe().latest as Listing.Own
    val parse = latest.parse.copy(kind = ParseAs.RSS, items = null, embedded = null)
    val fetchUrl = if (pager is Pager.Date) {
        "https://ada.example/history/{yyyy}/{MM}/{dd}"
    } else {
        "https://ada.example/history?page={page}"
    }
    return History.Pages(
        fetch = latest.fetch.copy(url = fetchUrl),
        parse = HistoryParse.Given(parse),
        lists = listIds.map { HistoryList(it) },
        pager = pager,
        orderSlackMinutes = 0,
        maxAgeDays = 60
    )
}

/** Settings that preload nothing and refresh as often as allowed. */
internal fun testSettings(
    refreshMinutes: Int = 30,
    preloadArticles: Boolean = false
): UserSettings = UserSettings(
    sourceChoices = ALL_SOURCE_CHOICES,
    refreshIntervalMinutes = refreshMinutes,
    preloadArticles = preloadArticles
)

/**
 * A database, a signed catalog and the seams a refresh test needs. Each test class gets
 * its own database file and catalog directory, removed before and after the run.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal abstract class FeedTestBase {
    private val name = this::class.simpleName.orEmpty()
    private val databaseFile = File("build/tmp/feed/$name/database.db")
    private val catalogDirectory = File("build/tmp/feed/$name/catalog")
    protected val rawDirectory = File("build/tmp/feed/$name/raw")

    protected lateinit var database: NewsDatabase
    protected val clock = TestClock()

    @Before
    fun openDatabase() {
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
        rawDirectory.deleteRecursively()
        database = openTestDatabase(databaseFile)
    }

    @After
    fun closeDatabase() {
        database.close()
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
        rawDirectory.deleteRecursively()
    }

    /** Loads a signed catalog that carries exactly this recipe for the test pipeline. */
    protected suspend fun loadCatalog(
        recipe: Recipe,
        version: Int = 1,
        pipelineId: String = TEST_PIPELINE,
        tables: Map<String, kotlinx.serialization.json.JsonObject>? = null,
        historyPerDay: Int = 60
    ): CatalogStore {
        val store = catalogStore(version, recipe, pipelineId, tables, historyPerDay)
        store.load()
        return store
    }

    /** Loads a catalog whose pipelines each run their own recipe. */
    protected suspend fun loadCatalogPipelines(
        recipes: Map<String, Recipe>,
        version: Int = 1,
        historyPerDay: Int = 60,
        tables: Map<String, kotlinx.serialization.json.JsonObject>? = null
    ): CatalogStore {
        val bundle = catalogBundle(
            version,
            recipes.map { (id, recipe) -> catalogPipeline(id = id, recipe = recipe) },
            historyPerDay = historyPerDay
        )
        val tableBundle = bundle.copy(tables = bundle.tables + tables.orEmpty())
        val store = CatalogStore(
            database = database,
            directory = catalogDirectory,
            packaged = PackagedBundle { CatalogSigning.signed(tableBundle) },
            reader = CatalogSigning.reader(),
            selection = SourceSelectionMover.None,
            recipeChanges = RecipeActivation(database, clock),
            clock = clock,
            dispatcher = Dispatchers.IO
        )
        store.load()
        return store
    }

    /** The signed bundle for one version, so an install can follow the loaded one. */
    protected fun signedBundle(
        version: Int,
        recipe: Recipe,
        pipelineId: String = TEST_PIPELINE,
        hashes: RecipeHashes = catalogHashes(),
        tables: Map<String, kotlinx.serialization.json.JsonObject>? = null,
        historyPerDay: Int = 60
    ): SignedBundle {
        val bundle = catalogBundle(
            version,
            listOf(catalogPipeline(id = pipelineId, recipe = recipe, hashes = hashes)),
            historyPerDay = historyPerDay
        )
        return CatalogSigning.signed(
            if (tables == null) bundle else bundle.copy(tables = tables)
        )
    }

    /** A catalog store that reads one packaged bundle, without installing it yet. */
    protected fun catalogStore(
        version: Int,
        recipe: Recipe,
        pipelineId: String = TEST_PIPELINE,
        tables: Map<String, kotlinx.serialization.json.JsonObject>? = null,
        historyPerDay: Int = 60
    ): CatalogStore {
        val signed = signedBundle(
            version,
            recipe,
            pipelineId,
            tables = tables,
            historyPerDay = historyPerDay
        )
        return CatalogStore(
            database = database,
            directory = catalogDirectory,
            packaged = PackagedBundle { signed },
            reader = CatalogSigning.reader(),
            selection = SourceSelectionMover.None,
            recipeChanges = RecipeActivation(database, clock),
            clock = clock,
            dispatcher = Dispatchers.IO
        )
    }

    protected fun service(
        lists: ListRunner,
        articles: ArticleRunner = StubArticles(),
        catalog: CatalogStore,
        settings: UserSettings = testSettings(),
        network: suspend () -> xyz.navinda.ceylonnews.ingest.timeline.NetworkState = {
            xyz.navinda.ceylonnews.ingest.timeline.NetworkState.READY
        },
        limits: RefreshLimits = RefreshLimits(),
        rawCopies: RawCopyStore? = null
    ): RefreshService = RefreshService(
        lists = lists,
        articles = articles,
        database = database,
        catalog = catalog,
        clock = clock,
        settings = { settings },
        network = network,
        limits = limits,
        rawCopies = rawCopies
    )

    /** A raw-copy store over this test class's raw directory. */
    protected fun rawStore(): RawCopyStore = RawCopyStore(rawDirectory, database, clock)
}

/** Every stored story of a pipeline, keyed by its address. */
internal suspend fun NewsDatabase.storedStories(
    pipelineId: String = TEST_PIPELINE
): Map<String, xyz.navinda.ceylonnews.data.store.StoredArticleEntity> =
    feedDao().readStories(listOf(pipelineId))
        .mapNotNull { row -> articleDao().byRowId(row.rowId) }
        .associateBy { it.url }

package xyz.navinda.ceylonnews.data.article

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.cache.NoopSavedImageStore
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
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
import xyz.navinda.ceylonnews.data.feed.FeedOrderLookup
import xyz.navinda.ceylonnews.data.feed.TEST_PIPELINE
import xyz.navinda.ceylonnews.data.settings.ALL_SOURCE_CHOICES
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.data.store.ArticleBodyEntity
import xyz.navinda.ceylonnews.data.store.ArticleKeyEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.data.store.StoredKeys
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleContentBlock
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleSpan
import xyz.navinda.ceylonnews.ingest.engine.block.blocksJson
import xyz.navinda.ceylonnews.ingest.engine.list.StoredUrlKeys
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.PipelineState
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeHashes
import xyz.navinda.ceylonnews.ingest.recipe.Value
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/** A fixed instant the article tests call now. */
internal val ARTICLE_NOW: Instant = Instant.parse("2026-12-26T06:30:00Z")

/** A mutable clock the tests move forward between steps. */
internal class ArticleClock(var millis: Long = ARTICLE_NOW.toEpochMilli()) : Clock {
    override fun nowMillis(): Long = millis

    fun advanceMillis(delta: Long): ArticleClock {
        millis += delta
        return this
    }

    fun advanceMinutes(minutes: Long): ArticleClock = advanceMillis(minutes * 60_000L)

    fun instant(): Instant = Instant.ofEpochMilli(millis)
}

/** One pipeline entry for a bundle a test installs. */
internal data class PipelineSpec(
    val id: String = TEST_PIPELINE,
    val recipe: Recipe = catalogRecipe(),
    val hashes: RecipeHashes = catalogHashes(),
    val state: PipelineState = PipelineState.ACTIVE
)

/** A recorded call to the stub article runner. */
internal data class StubFetchCall(
    val recipe: Recipe,
    val sourceId: String,
    val ref: ArticleRef,
    val lane: Lane,
    val budget: RunBudget
)

/** A recorded processing call to the stub article runner. */
internal data class StubProcessCall(val recipe: Recipe, val raw: RawArticle)

/**
 * An article runner that tests drive directly. Its default processing reads the text the
 * raw answer carries and keeps a fallback failure as the winning answer's failure.
 */
internal class ArticleRunnerStub(
    var onFetch: suspend (Recipe, ArticleRef, Lane, RunBudget) -> RawArticle = { _, ref, _, _ ->
        RawArticle(url = ref.url, failure = FailureKind.NETWORK, detail = "no_route")
    },
    var onProcess: ((Recipe, RawArticle) -> ArticleResult)? = null
) : ArticleRunner {
    val fetchCalls = CopyOnWriteArrayList<StubFetchCall>()
    val processCalls = CopyOnWriteArrayList<StubProcessCall>()

    override suspend fun fetch(
        recipe: Recipe,
        sourceId: String,
        ref: ArticleRef,
        lane: Lane,
        budget: RunBudget
    ): RawArticle {
        fetchCalls += StubFetchCall(recipe, sourceId, ref, lane, budget)
        return onFetch(recipe, ref, lane, budget)
    }

    override fun process(recipe: Recipe, raw: RawArticle): ArticleResult {
        processCalls += StubProcessCall(recipe, raw)
        return onProcess?.invoke(recipe, raw) ?: defaultResult(raw)
    }

    override suspend fun processLimited(recipe: Recipe, raw: RawArticle): ArticleResult =
        process(recipe, raw)

    private fun defaultResult(raw: RawArticle): ArticleResult {
        val failure = raw.failure
        if (raw.kind == null && failure != null) {
            return ArticleResult.Failed(failure, raw.retryAt, raw.detail, raw.tried)
        }
        val source = raw.kind ?: when {
            !raw.inlineBody.isNullOrBlank() -> ArticleAs.INLINE
            !raw.excerpt.isNullOrBlank() -> ArticleAs.EXCERPT
            else -> ArticleAs.PAGE
        }
        val text = when (source) {
            ArticleAs.INLINE -> raw.inlineBody
            ArticleAs.EXCERPT -> raw.excerpt
            ArticleAs.PAGE, ArticleAs.JSON -> raw.content ?: raw.inlineBody ?: raw.excerpt
        }.orEmpty()
        if (text.isBlank()) {
            return ArticleResult.Failed(FailureKind.NO_BODY, detail = "no_body", tried = raw.tried)
        }
        return ArticleResult.Success(
            title = raw.title ?: "Headline",
            text = text,
            source = source,
            blocks = paragraphBlocks(text),
            failure = raw.failure,
            retryAt = raw.retryAt,
            tried = raw.tried
        )
    }
}

/** Text blocks shaped the way the content decoder reads them. */
internal fun paragraphBlocks(text: String): List<ArticleContentBlock> =
    text.split('\n').filter { it.isNotBlank() }.map { line ->
        ArticleContentBlock.Paragraph(listOf(ArticleSpan(line.trim())))
    }.ifEmpty { listOf(ArticleContentBlock.Paragraph(listOf(ArticleSpan(text)))) }

/** A raw answer with the fields tests usually vary. */
internal fun rawArticle(
    url: String,
    content: String? = null,
    inlineBody: String? = null,
    excerpt: String? = null,
    kind: ArticleAs? = when {
        content != null -> ArticleAs.PAGE
        inlineBody != null -> ArticleAs.INLINE
        else -> null
    },
    failure: FailureKind? = null,
    retryAt: Instant? = null,
    detail: String? = null,
    answerNow: Instant? = ARTICLE_NOW,
    fetchedAt: Instant? = ARTICLE_NOW,
    title: String? = "Page title",
    entryIndex: Int? = null,
    tried: List<String> = emptyList()
): RawArticle = RawArticle(
    url = url,
    finalUrl = url,
    content = content,
    inlineBody = inlineBody,
    excerpt = excerpt,
    kind = kind,
    failure = failure,
    retryAt = retryAt,
    detail = detail,
    answerNow = answerNow,
    fetchedAt = fetchedAt,
    title = title,
    entryIndex = entryIndex,
    tried = tried
)

/**
 * A real database, signed catalog, raw directory and service wiring shared by the
 * article tests. Each test class gets its own files, cleaned before and after each test.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal abstract class ArticleTestBase {
    private val name = this::class.simpleName.orEmpty()
    protected val databaseFile = File("build/tmp/article/$name/database.db")
    protected val catalogDirectory = File("build/tmp/article/$name/catalog")
    protected val rawDirectory = File("build/tmp/article/$name/raw")

    protected lateinit var database: NewsDatabase
    protected val clock = ArticleClock()
    private val services = mutableListOf<ArticleService>()
    private val sessions = mutableListOf<ArticleSession>()

    @Before
    fun openDatabase() {
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
        rawDirectory.deleteRecursively()
        database = openTestDatabase(databaseFile)
    }

    @After
    fun closeDatabase() {
        sessions.forEach { runCatching { it.close() } }
        sessions.clear()
        runBlocking {
            services.forEach { runCatching { it.close() } }
        }
        services.clear()
        database.close()
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
        rawDirectory.deleteRecursively()
    }

    /** The signed bundle for one version and one pipeline. */
    protected fun signedBundle(
        version: Int,
        recipe: Recipe = catalogRecipe(),
        pipelineId: String = TEST_PIPELINE,
        hashes: RecipeHashes = catalogHashes(),
        prefetch: Boolean = true,
        tables: Map<String, JsonObject>? = null,
        historyPerDay: Int = 60
    ): SignedBundle = signedPipelines(
        version = version,
        specs = listOf(PipelineSpec(pipelineId, recipe, hashes)),
        prefetch = prefetch,
        tables = tables,
        historyPerDay = historyPerDay
    )

    /** The signed bundle for one version with several pipelines. */
    protected fun signedPipelines(
        version: Int,
        specs: List<PipelineSpec>,
        prefetch: Boolean = true,
        tables: Map<String, JsonObject>? = null,
        historyPerDay: Int = 60
    ): SignedBundle {
        val base = catalogBundle(
            version,
            specs.map { spec ->
                catalogPipeline(
                    id = spec.id,
                    recipe = spec.recipe,
                    hashes = spec.hashes,
                    state = spec.state
                )
            },
            historyPerDay = historyPerDay
        )
        val bundle = base.copy(
            policy = base.policy.copy(prefetch = prefetch),
            tables = base.tables + tables.orEmpty()
        )
        return CatalogSigning.signed(bundle)
    }

    /** Builds a catalog store that reads exactly this signed bundle. */
    protected fun catalogStore(bundle: SignedBundle): CatalogStore = CatalogStore(
        database = database,
        directory = catalogDirectory,
        packaged = PackagedBundle { bundle },
        reader = CatalogSigning.reader(),
        selection = SourceSelectionMover.None,
        recipeChanges = RecipeActivation(database, clock),
        clock = clock,
        dispatcher = Dispatchers.IO
    )

    /** Loads a signed catalog whose packaged bundle carries this recipe. */
    protected suspend fun loadCatalog(
        recipe: Recipe = catalogRecipe(),
        version: Int = 1,
        pipelineId: String = TEST_PIPELINE,
        hashes: RecipeHashes = catalogHashes(),
        prefetch: Boolean = true,
        tables: Map<String, JsonObject>? = null,
        historyPerDay: Int = 60
    ): CatalogStore {
        val store = catalogStore(
            signedBundle(version, recipe, pipelineId, hashes, prefetch, tables, historyPerDay)
        )
        store.load()
        return store
    }

    /** Loads a catalog whose pipelines each carry their own recipe. */
    protected suspend fun loadPipelines(
        specs: List<PipelineSpec>,
        version: Int = 1,
        prefetch: Boolean = true,
        tables: Map<String, JsonObject>? = null,
        historyPerDay: Int = 60
    ): CatalogStore {
        val store = catalogStore(
            signedPipelines(version, specs, prefetch, tables, historyPerDay)
        )
        store.load()
        return store
    }

    /** Creates a service wired to the test database, catalog and temporary folders. */
    protected fun articleService(
        catalog: CatalogStore,
        runner: ArticleRunner,
        settings: UserSettings = UserSettings(sourceChoices = ALL_SOURCE_CHOICES),
        rawLimits: RawCopyLimits = RawCopyLimits(),
        prefetchLimits: PrefetchLimits = PrefetchLimits(),
        storage: StorageSpace = StorageSpace { Long.MAX_VALUE },
        network: suspend () -> NetworkState = { NetworkState.READY },
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
        environment: (suspend () -> PrefetchEnvironment)? = null,
        wait: suspend (Long) -> Unit = { delay(it) },
        savedImages: SavedImageStore = NoopSavedImageStore,
        feedOrders: FeedOrderLookup? = null
    ): ArticleService {
        val resolvedEnvironment: suspend () -> PrefetchEnvironment = environment ?: {
            PrefetchEnvironment(
                network = network(),
                availableStorageBytes = storage.availableBytes()
            )
        }
        val service = ArticleService(
            database = database,
            catalog = catalog,
            articleRunner = runner,
            clock = clock,
            rawDirectory = rawDirectory,
            settings = { settings },
            rawLimits = rawLimits,
            prefetchLimits = prefetchLimits,
            storage = storage,
            network = network,
            dispatcher = dispatcher,
            environment = resolvedEnvironment,
            wait = wait,
            savedImages = savedImages,
            feedOrders = feedOrders
        )
        services += service
        return service
    }

    /** Opens a session and closes it during test cleanup. */
    protected suspend fun openArticle(service: ArticleService, articleId: String): ArticleSession {
        val session = service.open(articleId)
        sessions += session
        return session
    }

    /** Stores one story row with its URL key and optional saved marker. */
    protected suspend fun storeStory(
        articleId: String,
        url: String = "https://ada.example/$articleId",
        pipelineId: String = TEST_PIPELINE,
        saved: Boolean = false,
        origin: String = "latest",
        sortAt: Long = clock.nowMillis() - 1_000L,
        sourceId: String = pipelineId.substringBefore('/'),
        language: String = pipelineId.substringAfter('/'),
        title: String = "Headline $articleId",
        excerpt: String = "Excerpt $articleId",
        publishedAt: Long? = sortAt,
        updatedAt: Long? = null
    ): StoredArticleEntity {
        var rowId = 0L
        database.withWriteTransaction {
            rowId = database.articleDao().insert(
                StoredArticleEntity(
                    articleId = articleId,
                    pipelineId = pipelineId,
                    sourceId = sourceId,
                    sourceName = "Publisher",
                    language = language,
                    url = url,
                    title = title,
                    excerpt = excerpt,
                    sortAt = sortAt,
                    firstSeenAt = sortAt,
                    origin = origin,
                    publishedAt = publishedAt,
                    updatedAt = updatedAt,
                    timePrecision = "exact",
                    timeConfidence = 90,
                    timeSource = "list",
                    timeStatus = "exact"
                )
            )
            val keys = listOfNotNull(
                StoredKeys.of(ArticleKey(url), pipelineId),
                StoredUrlKeys.key(url)
            ).distinct()
            keys.forEach { key ->
                database.articleDao().insertKey(ArticleKeyEntity(key, rowId))
            }
            if (saved) {
                database.savedArticleDao().save(
                    SavedArticleEntity(
                        articleId = articleId,
                        savedAt = clock.nowMillis(),
                        title = title,
                        sourceName = "Publisher",
                        ingestedAt = sortAt
                    )
                )
            }
        }
        return database.articleDao().byRowId(rowId) ?: error("story $articleId was not stored")
    }

    /** Stores one body with decodable blocks for the given story. */
    protected suspend fun saveBody(
        row: StoredArticleEntity,
        text: String,
        articleHash: String? = catalogHashes().article,
        extractor: String = "page",
        checkedAt: Long = clock.nowMillis(),
        fetchedAt: Long = checkedAt,
        blocks: List<ArticleContentBlock> = paragraphBlocks(text)
    ): ArticleBodyEntity {
        val json = blocks.blocksJson().toString()
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        val body = ArticleBodyEntity(
            articleRow = row.rowId,
            blocks = bytes,
            text = text,
            articleHash = articleHash,
            extractor = extractor,
            contentHash = null,
            fetchedAt = fetchedAt,
            checkedAt = checkedAt,
            bytes = bytes.size.toLong() + text.toByteArray(StandardCharsets.UTF_8).size
        )
        database.articleContentDao().saveBody(body)
        return body
    }

    /** A recipe whose list carries inline bodies and whose article fetches the page before them. */
    protected fun inlineSourceRecipe(): Recipe {
        val base = catalogRecipe()
        val latest = base.latest as Listing.Own
        return base.copy(
            latest = latest.copy(
                parse = latest.parse.copy(body = Value.One(Extractor(css = ".summary")))
            ),
            article = base.article.copy(
                from = listOf(
                    ArticleSource(kind = ArticleAs.PAGE, fetch = Fetch(url = "{url}")),
                    ArticleSource(kind = ArticleAs.INLINE)
                )
            )
        )
    }

    /** Writes a raw copy through the store and records its row. */
    protected suspend fun saveRawCopy(
        row: StoredArticleEntity,
        raw: RawArticle,
        now: Instant = clock.instant()
    ): PreparedRaw {
        val store = RawCopyStore(rawDirectory, database, clock)
        val prepared = store.prepare(row.rowId, raw, now)
            ?: error("raw copy for ${row.articleId} was not eligible")
        database.articleContentDao().saveRaw(prepared.entity)
        return prepared
    }

    /** Waits for a state update that matches the predicate. */
    protected suspend fun awaitState(
        session: ArticleSession,
        timeoutMillis: Long = 5_000,
        predicate: (ArticleState) -> Boolean
    ): ArticleState = withTimeoutOrNull(timeoutMillis) {
        session.state.first(predicate)
    } ?: error(
        "Timed out waiting for article ${session.articleId}; last state ${session.state.value}"
    )

    /** Waits for a condition outside the state flow. */
    protected suspend fun eventually(
        timeoutMillis: Long = 5_000,
        condition: suspend () -> Boolean
    ) {
        val reached = withTimeoutOrNull(timeoutMillis) {
            while (!condition()) delay(10)
            true
        } ?: false
        if (!reached) error("Timed out waiting for condition")
    }

    /** Runs suspending work on the test dispatcher without blocking the caller. */
    protected suspend fun <T> io(
        block: suspend () -> T
    ): T = withContext(Dispatchers.IO) { block() }
}

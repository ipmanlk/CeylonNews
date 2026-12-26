package xyz.navinda.ceylonnews.data.article

import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogState
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/**
 * Opens, prefetches and repairs stored articles. The stored text is published at once,
 * slow work runs outside the database, and every write checks the recipe generation.
 */
class ArticleService(
    private val database: NewsDatabase,
    private val catalog: CatalogStore,
    private val articleRunner: ArticleRunner,
    private val clock: Clock,
    rawDirectory: File,
    private val settings: suspend () -> UserSettings = { UserSettings() },
    rawLimits: RawCopyLimits = RawCopyLimits(),
    val prefetchLimits: PrefetchLimits = PrefetchLimits(),
    storage: StorageSpace = StorageSpace { Long.MAX_VALUE },
    private val network: suspend () -> NetworkState = { NetworkState.READY },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val environment: suspend () -> PrefetchEnvironment = {
        PrefetchEnvironment(
            network = network(),
            availableStorageBytes = storage.availableBytes()
        )
    },
    private val wait: suspend (Long) -> Unit = { delay(it) }
) : ArticleMaintenance {
    internal val rawCopies = RawCopyStore(rawDirectory, database, clock, rawLimits, storage)
    internal val persister = ArticlePersister(database, catalog, rawCopies)
    internal val operations = ArticleOperations(
        database = database,
        catalog = catalog,
        runner = articleRunner,
        rawCopies = rawCopies,
        persister = persister,
        clock = clock,
        wait = wait
    )
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val lock = Any()
    private val activeSlots = mutableMapOf<String, ArticleSlot>()
    private val epoch = AtomicLong(0)
    private val prefetchMutex = Mutex()
    private val reprocessMutex = Mutex()
    private val sessionRunner = ArticleSessionRunner(this)
    private val prefetcher = ArticlePrefetcher(this)
    private val reprocessor = ArticleReprocessor(this)

    internal val articleDatabase: NewsDatabase get() = database
    internal val catalogStore: CatalogStore get() = catalog
    internal val currentTime: Clock get() = clock
    internal val articleSettings: suspend () -> UserSettings get() = settings

    /** Opens the story, marks it read and starts shared work when nobody else has it open. */
    suspend fun open(articleId: String): ArticleSession {
        epoch.incrementAndGet()
        val row = database.articleDao().byId(articleId)
        val nowMillis = clock.nowMillis()
        val initialState = if (row == null) {
            ArticleState(articleId = articleId, notFound = true)
        } else {
            database.readHistoryDao().markRead(row.rowId, nowMillis, null)
            initialState(row, nowMillis)
        }
        var created = false
        val slot = synchronized(lock) {
            val existing = activeSlots[articleId]
            if (existing != null && existing.active) {
                existing.references++
                existing
            } else {
                created = true
                ArticleSlot(articleId, initialState).also { activeSlots[articleId] = it }
            }
        }
        if (created && row != null) startJob(slot, row.rowId, force = false)
        return ArticleSession(slot, ::closeSlot, ::retrySlot)
    }

    /** Prefetches missing bodies when the current environment and settings allow it. */
    suspend fun prefetch(foreground: Boolean = true): ArticlePrefetchReport =
        prefetchMutex.withLock {
            prefetcher.run(environment().copy(foreground = foreground))
        }

    /** Repairs stale stored bodies from raw copies, or downloads when that is required. */
    override suspend fun reprocess(limit: Int): ReprocessReport =
        reprocessMutex.withLock { reprocessor.run(limit) }

    /** Repairs the usual batch of stale bodies. */
    suspend fun reprocess(): ReprocessReport = reprocess(20)

    /** Applies raw-copy age, count and byte limits and removes missing files and rows. */
    override suspend fun cleanRaw(): RawCleanupReport = rawCopies.clean()

    /** Removes unsaved raw copies, keeping the ones pinned to saved stories. */
    override suspend fun clearUnsavedRaw(): RawCleanupReport = rawCopies.dropUnsaved()

    /** Deletes raw files whose rows a cleanup or reset already removed. */
    override suspend fun deleteRawFiles(names: List<String>) {
        names.forEach(rawCopies::deleteFile)
    }

    /** Empties the raw directory and its rows, including files no row names. */
    override suspend fun clearRawDirectory(): RawCleanupReport = rawCopies.clearAll()

    /** Stops background work owned by this service. */
    fun close() {
        val jobs = synchronized(lock) {
            activeSlots.values.forEach { it.active = false }
            activeSlots.values.mapNotNull { it.job }
        }
        jobs.forEach { it.cancel() }
        scope.cancel()
    }

    internal suspend fun catalogState(): CatalogState =
        catalog.state.value ?: catalog.load()

    internal suspend fun networkState(): NetworkState = network()

    internal fun currentEpoch(): Long = epoch.get()

    internal fun isOpen(articleId: String): Boolean = synchronized(lock) {
        activeSlots[articleId]?.active == true
    }

    internal fun openArticleIds(): List<String> = synchronized(lock) {
        activeSlots.values.filter { it.active }.map { it.articleId }
    }

    private suspend fun initialState(row: StoredArticleEntity, nowMillis: Long): ArticleState {
        val state = catalogState()
        val pipeline = state.pipeline(row.pipelineId)
        val recipe = pipeline?.recipe
        val failure = if (recipe == null) {
            missingRecipeFailure(row.url)
        } else {
            operations.trackedFailure(row, pipeline, nowMillis)
        }
        val initial = operations.present(row, recipe, extraFailure = failure)
        val hasBody = database.articleContentDao().bodyFor(row.rowId) != null
        return initial.copy(loading = !hasBody && recipe != null)
    }

    private fun startJob(slot: ArticleSlot, rowId: Long, force: Boolean) {
        val job = scope.launch {
            sessionRunner.run(slot, rowId, force)
        }
        synchronized(lock) {
            if (slot.active) {
                slot.job = job
            } else {
                job.cancel()
            }
        }
    }

    private fun closeSlot(slot: ArticleSlot) {
        var job: Job? = null
        synchronized(lock) {
            if (!slot.active) return
            slot.references--
            if (slot.references > 0) return
            slot.active = false
            job = slot.job
            slot.job = null
            if (activeSlots[slot.articleId] === slot) activeSlots.remove(slot.articleId)
        }
        job?.cancel()
    }

    private suspend fun retrySlot(slot: ArticleSlot) {
        val oldJob = synchronized(lock) {
            if (!slot.active) return
            val job = slot.job
            slot.job = null
            job
        }
        oldJob?.cancelAndJoin()
        if (!slot.active) return
        val row = database.articleDao().byId(slot.articleId) ?: return
        operations.clearFailure(row.rowId)
        val state = catalogState()
        val pipeline = state.pipeline(row.pipelineId)
        val recipe = pipeline?.recipe
        val failure = if (recipe == null) missingRecipeFailure(row.url) else null
        val hasBody = database.articleContentDao().bodyFor(row.rowId) != null
        val presented = operations.present(
            row = row,
            recipe = recipe,
            extraFailure = failure,
            checking = hasBody
        )
        synchronized(lock) {
            if (!slot.active) return
            slot.state.value = presented.copy(loading = !hasBody)
        }
        startJob(slot, row.rowId, force = true)
    }
}

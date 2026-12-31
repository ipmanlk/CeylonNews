package xyz.navinda.ceylonnews.data.article

import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.cache.NoopSavedImageStore
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.catalog.CatalogState
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.feed.FeedOrderLookup
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.data.store.FeedSql
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.store.ScreenPresence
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
    private val wait: suspend (Long) -> Unit = { delay(it) },
    private val savedImages: SavedImageStore = NoopSavedImageStore,
    private val feedOrders: FeedOrderLookup? = null
) : ArticleReader,
    ArticleMaintenance {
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
    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + dispatcher)
    private val lock = Any()
    private val activeSlots = mutableMapOf<String, ArticleSlot>()
    private val epoch = AtomicLong(0)
    private val prefetchMutex = Mutex()
    private val reprocessMutex = Mutex()
    private val savedMutex = Mutex()
    private val savedVersions = mutableMapOf<String, Long>()
    private val savedVersion = AtomicLong(0)
    private val savedPins = mutableMapOf<String, Job>()
    private val sessionRunner = ArticleSessionRunner(this)
    private val prefetcher = ArticlePrefetcher(this)
    private val reprocessor = ArticleReprocessor(this)

    internal val articleDatabase: NewsDatabase get() = database
    internal val catalogStore: CatalogStore get() = catalog
    internal val currentTime: Clock get() = clock
    internal val articleSettings: suspend () -> UserSettings get() = settings

    /** Opens the story, marks it read and starts shared work when nobody else has it open. */
    override suspend fun open(articleId: String): ArticleSession {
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
        ScreenPresence.articleOpened()
        return ArticleSession(slot, ::closeReader, ::retrySlot)
    }

    override suspend fun resolveId(articleId: String, articleUrl: String?): String? =
        resolveStoredArticleId(database, catalog, articleId, articleUrl)

    override fun saved(articleId: String): Flow<Boolean> =
        database.savedArticleDao().observeIsSaved(articleId)

    override suspend fun toggleSaved(articleId: String) {
        val pin = withContext(NonCancellable) {
            savedMutex.withLock {
                val savedDao = database.savedArticleDao()
                if (savedDao.byArticleId(articleId) != null) {
                    savedDao.delete(articleId)
                    savedVersions.remove(articleId)
                    savedPins.remove(articleId)?.cancel()
                    savedImages.unpin(articleId)
                    return@withLock null
                }
                val row = database.articleDao().byId(articleId) ?: return@withLock null
                val state = catalogState()
                val recipe = state.pipeline(row.pipelineId)?.recipe
                val referer = row.imageReferer ?: imageRefererFor(recipe, row.url)
                val saved = savedArticleFor(row, referer, clock.nowMillis())
                savedDao.save(saved)
                val token = savedVersion.incrementAndGet()
                savedVersions[articleId] = token
                savedPins.remove(articleId)?.cancel()
                scope.launch(start = CoroutineStart.LAZY) {
                    pinSavedImage(saved, token)
                }.also { savedPins[articleId] = it }
            }
        }
        pin?.start()
    }

    private suspend fun pinSavedImage(saved: SavedArticleEntity, token: Long) {
        if (!isCurrentSave(saved.articleId, token)) return
        val imageUrl = saved.imageUrl?.takeIf { it.isNotBlank() } ?: return
        if (imageUrl.startsWith("file:")) return
        val stored = try {
            savedImages.pin(saved.articleId, imageUrl, saved.imageReferer)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return
        withContext(NonCancellable) {
            savedMutex.withLock {
                val savedDao = database.savedArticleDao()
                val savedRow = savedDao.byArticleId(saved.articleId)
                val current = savedVersions[saved.articleId]
                if (current == token && savedRow != null) {
                    savedDao.updateSavedImage(saved.articleId, stored)
                } else if (current == null && savedRow == null) {
                    savedImages.unpin(saved.articleId)
                }
            }
        }
    }

    private suspend fun isCurrentSave(articleId: String, token: Long): Boolean =
        savedMutex.withLock {
            savedVersions[articleId] == token &&
                database.savedArticleDao().byArticleId(articleId) != null
        }

    override suspend fun related(
        articleId: String,
        limit: Int,
        feedId: String?
    ): List<ArticleSummary> {
        if (limit <= 0) return emptyList()
        val row = database.articleDao().byId(articleId) ?: return emptyList()
        val state = catalogState()
        val window = feedWindow(feedId, row, state)
        val rows = database.feedDao().related(
            articleId = articleId,
            language = window.language,
            pipelines = window.pipelines,
            allPipelines = window.allPipelines,
            snapshotRow = window.snapshotRow,
            held = FeedSql.heldText(window.held),
            horizon = window.horizon,
            hideRead = window.hideRead,
            readBefore = window.readBefore,
            limit = limit
        )
        return summariesForRows(rows, state)
    }

    override suspend fun nextStory(articleId: String, feedId: String?): ArticleSummary? {
        val row = database.articleDao().byId(articleId) ?: return null
        val state = catalogState()
        val window = feedWindow(feedId, row, state)
        val next = database.feedDao().nextStory(
            articleId = articleId,
            language = window.language,
            pipelines = window.pipelines,
            allPipelines = window.allPipelines,
            snapshotRow = window.snapshotRow,
            held = FeedSql.heldText(window.held),
            horizon = window.horizon,
            hideRead = window.hideRead,
            readBefore = window.readBefore
        ) ?: return null
        return summariesForRows(listOf(next), state).firstOrNull()
    }

    private suspend fun feedWindow(
        feedId: String?,
        row: StoredArticleEntity,
        state: CatalogState
    ): FeedWindow {
        val order = feedId?.takeIf { it.isNotBlank() }?.let { id -> feedOrders?.orderFor(id) }
        return order?.toWindow()
            ?: defaultFeedWindow(database, state, settings(), clock.nowMillis(), row)
    }

    override fun scroll(articleId: String): Flow<Float?> =
        database.readHistoryDao().observeScroll(articleId)

    override suspend fun saveScroll(articleId: String, fraction: Float?) {
        database.readHistoryDao().saveProgress(articleId, fraction?.coerceIn(0f, 1f))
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

    /** Stops background work owned by this service and waits for it to finish. */
    suspend fun close() {
        val jobs = synchronized(lock) {
            activeSlots.values.forEach { it.active = false }
            activeSlots.values.mapNotNull { it.job }
        }
        jobs.forEach { it.cancel() }
        scopeJob.cancelAndJoin()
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

    private fun closeReader(slot: ArticleSlot) {
        ScreenPresence.articleClosed()
        closeSlot(slot)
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

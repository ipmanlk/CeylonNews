package xyz.navinda.ceylonnews.data.repository

import androidx.paging.PagingSource
import androidx.room3.withWriteTransaction
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.cache.NoopSavedImageStore
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.HistoryTitle
import xyz.navinda.ceylonnews.data.db.entity.HistoryEntity
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FolderEntity
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.model.SavedEntity
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.time.Clock

/** The language and source selection the resume card must stay inside. */
internal data class ResumeFilter(val language: String?, val sourceIds: List<String>?)

/** Supplies the reader's current resume scope. */
internal fun interface ResumeFilterSource {
    fun observe(): Flow<ResumeFilter>
}

/** Reads the resume scope from stored settings. */
@Singleton
internal class SettingsResumeFilterSource @Inject constructor(
    private val settings: SettingsRepository
) : ResumeFilterSource {
    override fun observe(): Flow<ResumeFilter> = settings.settings.map { stored ->
        val language = stored.language
        ResumeFilter(
            language = language,
            sourceIds = language?.let(stored::sourcesFor)
        )
    }
}

/** Binds the stored resume scope to the library. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class ResumeFilterModule {
    @Binds
    @Singleton
    abstract fun bindResumeFilterSource(source: SettingsResumeFilterSource): ResumeFilterSource
}

private object EveryResumeScope : ResumeFilterSource {
    override fun observe(): Flow<ResumeFilter> = flowOf(ResumeFilter(null, null))
}

/**
 * Saved articles and read history. Both are local only, and neither is ever
 * deleted by clearing the cache.
 */
@Singleton
class LibraryRepository @Inject internal constructor(
    private val database: CnDatabase,
    private val clock: Clock,
    private val savedImages: SavedImageStore,
    private val resumeFilters: ResumeFilterSource
) {
    constructor(database: CnDatabase, clock: Clock) :
        this(database, clock, NoopSavedImageStore, EveryResumeScope)

    constructor(database: CnDatabase, clock: Clock, savedImages: SavedImageStore) :
        this(database, clock, savedImages, EveryResumeScope)

    private val mutations = Mutex()
    private val imageScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val imageJobs = mutableMapOf<String, Job>()

    fun isSaved(articleId: String): Flow<Boolean> = database.libraryDao().observeIsSaved(articleId)

    /** Saved rows in the reader's chosen order, optionally inside one folder. */
    fun savedPaging(sort: SavedSort, folderId: String? = null): PagingSource<Int, SavedEntity> =
        when (sort) {
            SavedSort.NewestSaved -> database.libraryDao().savedPaging(folderId)
            SavedSort.OldestSaved -> database.libraryDao().savedPagingOldest(folderId)
            SavedSort.NewestPublished -> database.libraryDao().savedPagingPublished(folderId)
        }

    /** Every saved row, optionally narrowed to one folder, for bulk actions. */
    suspend fun savedInFolder(folderId: String?): List<SavedEntity> =
        database.libraryDao().savedForFolder(folderId)

    /** Files new folders; ids come from the caller. */
    suspend fun createFolder(folder: FolderEntity) = database.libraryDao().insertFolder(folder)

    /** All folders oldest first. */
    fun observeFolders(): Flow<List<FolderEntity>> = database.libraryDao().observeFolders()

    /** Files rows into a folder, or unfiles them with null. Empty id lists do nothing. */
    suspend fun moveToFolder(ids: List<String>, folderId: String?) {
        if (ids.isEmpty()) return
        database.libraryDao().moveToFolder(ids, folderId)
    }

    /** Deletes a folder and unfiles its rows; the articles stay saved. */
    suspend fun deleteFolder(folderId: String) {
        database.withWriteTransaction {
            database.libraryDao().unfileFolder(folderId)
            database.libraryDao().deleteFolder(folderId)
        }
    }

    fun historyPaging(): PagingSource<Int, ArticleEntity> = database.libraryDao().historyPaging()

    internal fun observeHistory(): Flow<List<HistoryEntity>> =
        database.libraryDao().observeHistory()

    /** Saved titles for local suggestions, newest first. */
    fun observeSavedTitles(): Flow<List<String>> = database.libraryDao().observeSavedTitles()

    /** Read titles for local suggestions, newest read first. */
    fun observeHistoryTitles(): Flow<List<HistoryTitle>> =
        database.libraryDao().observeHistoryTitles()

    /**
     * Stores the bookmark immediately, keeping an existing row's folder and
     * saved time. The publisher image is pinned afterwards without holding the
     * save, and only its stored URL is replaced when the copy is ready.
     */
    suspend fun save(article: ArticleEntity) {
        withContext(NonCancellable) {
            mutations.withLock {
                if (database.libraryDao().saved(article.id) == null) {
                    database.libraryDao().save(
                        SavedEntity(
                            articleId = article.id,
                            savedAt = clock.nowMillis(),
                            title = article.title,
                            sourceName = article.sourceName,
                            imageUrl = article.imageUrl,
                            ingestedAt = article.ingestedAt,
                            imageReferer = article.imageReferer,
                            publishedAt = article.publishedAt,
                            timePrecision = article.timePrecision,
                            timeConfidence = article.timeConfidence,
                            timeSource = article.timeSource,
                            timeKind = article.timeKind,
                            timeStatus = article.timeStatus,
                            publishedRaw = article.publishedRaw,
                            publishedZone = article.publishedZone,
                            updatedAt = article.updatedAt
                        )
                    )
                }
                pinImage(article)
            }
        }
    }

    suspend fun unsave(articleId: String) = unsave(listOf(articleId))

    /**
     * Removes saved rows in bounded chunks inside one write transaction, then
     * drops their image copies.
     */
    suspend fun unsave(articleIds: Collection<String>) {
        if (articleIds.isEmpty()) return
        val ids = articleIds.distinct()
        withContext(NonCancellable) {
            mutations.withLock {
                ids.forEach { id -> imageJobs.remove(id)?.cancel() }
                database.withWriteTransaction {
                    ids.chunked(UNSAVE_CHUNK_SIZE).forEach { chunk ->
                        database.libraryDao().unsaveAll(chunk)
                    }
                }
                ids.forEach { id -> savedImages.unpin(id) }
            }
        }
    }

    /** Whether the article has a read-history entry. */
    suspend fun isRead(articleId: String): Boolean = database.libraryDao().isRead(articleId)

    /** Deletes the read-history entry, so the article reads as unread again. */
    suspend fun forgetRead(articleId: String) = database.libraryDao().forgetRead(articleId)

    /** Records a read without removing older history entries. */
    suspend fun recordRead(articleId: String) =
        database.libraryDao().recordRead(HistoryEntity(articleId, clock.nowMillis()))

    /** Removes one history entry; the article row and any saved copy stay. */
    suspend fun removeFromHistory(articleId: String) =
        database.libraryDao().forgetRead(articleId)

    suspend fun clearHistory() = database.libraryDao().clearHistory()

    /** Stores the scroll fraction; null marks the article finished. */
    suspend fun saveProgress(articleId: String, scroll: Float?) =
        database.libraryDao().saveProgress(articleId, scroll)

    /** The saved fraction for one article, while it is unfinished. */
    fun observeScroll(articleId: String): Flow<Float?> =
        database.libraryDao().observeScroll(articleId)

    /**
     * The newest unfinished article for the resume card. Progress, language and
     * source selection are filtered before the single-row pick, so a story the
     * reader just opened cannot hide a real unfinished one.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeResume(): Flow<ResumeEntry?> = resumeFilters.observe().flatMapLatest { filter ->
        database.libraryDao().observeResume(
            minimumProgress = MINIMUM_RESUME_PROGRESS,
            language = filter.language,
            sourceIds = filter.sourceIds.orEmpty(),
            allSources = if (filter.sourceIds == null) 1 else 0
        )
    }

    private suspend fun pinImage(article: ArticleEntity) {
        val url = article.imageUrl?.takeIf { it.isNotBlank() } ?: return
        if (url.startsWith("file:")) return
        imageJobs.remove(article.id)?.cancel()
        imageJobs[article.id] = imageScope.launch {
            try {
                val stored = savedImages.pin(article.id, url, article.imageReferer) ?: return@launch
                mutations.withLock {
                    if (database.libraryDao().saved(article.id) != null) {
                        database.libraryDao().updateSavedImage(article.id, stored)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the saved row's remote URL when the copy cannot be made.
            }
        }
    }

    private companion object {
        const val MINIMUM_RESUME_PROGRESS = 0.01f
        const val UNSAVE_CHUNK_SIZE = 500
    }
}

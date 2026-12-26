package xyz.navinda.ceylonnews.data.library

import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.room3.withWriteTransaction
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import xyz.navinda.ceylonnews.data.article.ArticleReader
import xyz.navinda.ceylonnews.data.cache.NoopSavedImageStore
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FolderEntity
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.model.SavedEntity
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.FolderEntity as StoredFolderEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.ReadHistoryEntity
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock

/** What a stored read-state change looked like before it ran, so an undo can restore it. */
data class ReadUndo(
    val articleId: String,
    val rowId: Long,
    val historyBefore: ReadHistoryEntity?
) {
    /** Whether the story was read before the change. */
    val wasRead: Boolean get() = historyBefore != null
}

/** The language and source selection the resume card must stay inside. */
data class ResumeFilter(val language: String?, val sourceIds: List<String>?)

/** Supplies the reader's current resume scope. */
fun interface StoredResumeFilterSource {
    fun observe(): Flow<ResumeFilter>
}

/** Reads the resume scope from stored settings. */
@Singleton
internal class SettingsStoredResumeFilterSource @Inject constructor(
    private val settings: SettingsRepository
) : StoredResumeFilterSource {
    override fun observe(): Flow<ResumeFilter> = settings.settings.map { stored ->
        val language = stored.language
        ResumeFilter(language = language, sourceIds = language?.let(stored::sourcesFor))
    }
}

/** Binds the stored resume scope to the library. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class StoredResumeFilterModule {
    @Binds
    @Singleton
    abstract fun bindResumeFilterSource(
        source: SettingsStoredResumeFilterSource
    ): StoredResumeFilterSource
}

private object EveryStoredResumeScope : StoredResumeFilterSource {
    override fun observe(): Flow<ResumeFilter> = flowOf(ResumeFilter(null, null))
}

/**
 * Saved stories, folders, read history and resume over the new store. Saving and
 * unsaving go through the stored article service so there is one bookmark path;
 * the rows keep their own copy of the card and image.
 */
@Singleton
class StoredLibraryRepository @Inject internal constructor(
    private val database: NewsDatabase,
    private val clock: Clock,
    private val savedImages: SavedImageStore,
    private val reader: ArticleReader,
    private val resumeFilters: StoredResumeFilterSource
) {
    constructor(
        database: NewsDatabase,
        clock: Clock,
        reader: ArticleReader
    ) : this(database, clock, NoopSavedImageStore, reader, EveryStoredResumeScope)

    constructor(
        database: NewsDatabase,
        clock: Clock,
        reader: ArticleReader,
        savedImages: SavedImageStore
    ) : this(database, clock, savedImages, reader, EveryStoredResumeScope)

    constructor(
        database: NewsDatabase,
        clock: Clock,
        reader: ArticleReader,
        settings: SettingsRepository
    ) : this(
        database,
        clock,
        NoopSavedImageStore,
        reader,
        SettingsStoredResumeFilterSource(settings)
    )

    fun isSaved(articleId: String): Flow<Boolean> =
        database.savedArticleDao().observeIsSaved(articleId)

    /** Saved rows in the reader's chosen order, optionally inside one folder. */
    fun savedPaging(sort: SavedSort, folderId: String? = null): PagingSource<Int, SavedEntity> {
        val dao = database.savedArticleDao()
        val source = when (sort) {
            SavedSort.NewestSaved -> dao.savedPaging(folderId)
            SavedSort.OldestSaved -> dao.savedPagingOldest(folderId)
            SavedSort.NewestPublished -> dao.savedPagingPublished(folderId)
        }
        return MappedPagingSource(source) { it.toSavedEntity() }
    }

    /** Every saved row, optionally narrowed to one folder, for bulk actions. */
    suspend fun savedInFolder(folderId: String?): List<SavedEntity> =
        database.savedArticleDao().savedForFolder(folderId).map { it.toSavedEntity() }

    suspend fun saved(articleId: String): SavedEntity? =
        database.savedArticleDao().byArticleId(articleId)?.toSavedEntity()

    /** Saves or unsaves one story through the article reader. */
    suspend fun toggleSaved(articleId: String) {
        reader.toggleSaved(articleId)
    }

    /** Copies the saved card state before a removal so undo can restore it exactly. */
    suspend fun savedSnapshots(articleIds: Collection<String>): List<SavedEntity> =
        articleIds.distinct().mapNotNull { id ->
            database.savedArticleDao().byArticleId(id)?.toSavedEntity()
        }

    /**
     * Restores saved cards captured before a removal, keeping their save time,
     * folder and card copy. A stored picture is kept when its file survives;
     * otherwise its download starts again from the stored story or card URL.
     */
    suspend fun restoreSaved(snapshots: Collection<SavedEntity>) {
        if (snapshots.isEmpty()) return
        val rows = snapshots.map { it.toStoredEntity() }
        database.withWriteTransaction {
            rows.forEach { row -> database.savedArticleDao().save(row) }
        }
        rows.forEach { row -> ensureSavedImage(row) }
    }

    private suspend fun ensureSavedImage(row: SavedArticleEntity) {
        val article = database.articleDao().byId(row.articleId)
        val cardImage = row.imageUrl?.takeIf { it.startsWith(HTTP_SCHEME) || it.startsWith(HTTPS_SCHEME) }
        val storyImage = article?.imageUrl?.takeIf {
            it.startsWith(HTTP_SCHEME) || it.startsWith(HTTPS_SCHEME)
        }
        val imageUrl = cardImage ?: storyImage ?: return
        val referer = row.imageReferer ?: article?.imageReferer
        val stored = try {
            savedImages.pin(row.articleId, imageUrl, referer)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return
        val current = database.savedArticleDao().byArticleId(row.articleId) ?: return
        if (current.savedAt == row.savedAt) {
            database.savedArticleDao().updateSavedImage(row.articleId, stored)
        }
    }

    /** Removes one saved row and its pinned image. */
    suspend fun unsave(articleId: String) = unsave(listOf(articleId))

    /** Removes saved rows and their image copies through the article reader. */
    suspend fun unsave(articleIds: Collection<String>) {
        if (articleIds.isEmpty()) return
        articleIds.distinct().forEach { id ->
            if (database.savedArticleDao().byArticleId(id) != null) {
                reader.toggleSaved(id)
            }
        }
    }

    /** Files new folders; ids come from the caller. */
    suspend fun createFolder(folder: FolderEntity) {
        database.savedArticleDao().saveFolder(
            StoredFolderEntity(folder.folderId, folder.name, folder.createdAt)
        )
    }

    /** Renames a folder without touching its saved stories. */
    suspend fun renameFolder(folderId: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        database.savedArticleDao().renameFolder(folderId, trimmed)
    }

    /** All folders oldest first. */
    fun observeFolders(): Flow<List<FolderEntity>> =
        database.savedArticleDao().observeFolders().map { rows ->
            rows.map { it.toFolderEntity() }
        }

    /** Files rows into a folder, or unfiles them with null. Empty id lists do nothing. */
    suspend fun moveToFolder(ids: List<String>, folderId: String?) {
        if (ids.isEmpty()) return
        database.withWriteTransaction {
            ids.distinct().chunked(MOVE_CHUNK_SIZE).forEach { chunk ->
                database.savedArticleDao().moveManyToFolder(chunk, folderId)
            }
        }
    }

    /** Deletes a folder and unfiles its rows; the stories stay saved. */
    suspend fun deleteFolder(folderId: String) {
        database.withWriteTransaction {
            database.savedArticleDao().unfileFolder(folderId)
            database.savedArticleDao().deleteFolder(folderId)
        }
    }

    fun historyPaging(): PagingSource<Int, ArticleEntity> =
        MappedPagingSource(database.readHistoryDao().historyPaging()) {
            it.toArticleEntity()
        }

    fun observeHistory(): Flow<List<HistoryEntry>> = database.readHistoryDao().observeHistory()

    /** Saved titles for local suggestions, newest first. */
    fun observeSavedTitles(): Flow<List<String>> =
        database.savedArticleDao().observeSavedTitles()

    /** Read titles for local suggestions, newest read first. */
    fun observeHistoryTitles(): Flow<List<HistoryTitle>> =
        database.readHistoryDao().observeHistoryTitles()

    /** The publisher address of a stored story, when it is still stored. */
    suspend fun articleUrl(articleId: String): String? =
        database.articleDao().byId(articleId)?.url

    /** Whether the stored story has a read-history entry. */
    suspend fun isRead(articleId: String): Boolean =
        database.readHistoryDao().isRead(articleId)

    /** Records an open without discarding progress the story already has. */
    suspend fun recordRead(articleId: String) {
        val row = database.articleDao().rowIdById(articleId) ?: return
        database.readHistoryDao().markRead(row, clock.nowMillis(), null)
    }

    /**
     * Marks the story read and returns the history state it had before. Reading
     * the story again keeps its saved scroll share. A story without a stored row
     * has no history to change, so the result is null.
     */
    suspend fun markRead(articleId: String): ReadUndo? {
        val rowId = database.articleDao().rowIdById(articleId) ?: return null
        val before = database.readHistoryDao().byRow(rowId)
        database.readHistoryDao().markRead(rowId, clock.nowMillis(), null)
        return ReadUndo(articleId, rowId, before)
    }

    /**
     * Marks the story unread by dropping its history entry and returns that entry
     * before the change, including its reading position, for undo.
     */
    suspend fun markUnread(articleId: String): ReadUndo? {
        val rowId = database.articleDao().rowIdById(articleId) ?: return null
        val before = database.readHistoryDao().byRow(rowId)
        if (before != null) database.readHistoryDao().delete(rowId)
        return ReadUndo(articleId, rowId, before)
    }

    /** Restores the history row exactly as it was before the change. */
    suspend fun restoreRead(undo: ReadUndo) {
        val before = undo.historyBefore
        if (before == null) {
            database.readHistoryDao().delete(undo.rowId)
            return
        }
        val currentRow = database.articleDao().rowIdById(undo.articleId)
        if (currentRow == undo.rowId) {
            database.readHistoryDao().restore(before)
        }
    }

    /**
     * Marks one story unread and returns the entry it removed so the action can
     * be undone while the story still exists.
     */
    suspend fun forgetRead(articleId: String): HistoryEntry? {
        val entry = database.readHistoryDao().historyEntry(articleId)
        database.readHistoryDao().deleteByArticleId(articleId)
        return entry
    }

    /** Removes one history entry; the story row and any saved copy stay. */
    suspend fun removeFromHistory(articleId: String): HistoryEntry? = forgetRead(articleId)

    /** Restores entries captured before a remove or mark-unread action. */
    suspend fun restoreHistory(entries: Collection<HistoryEntry>) {
        if (entries.isEmpty()) return
        database.withWriteTransaction {
            entries.forEach { entry ->
                val row = database.articleDao().rowIdById(entry.articleId) ?: return@forEach
                database.readHistoryDao().restore(entry.toReadHistoryEntity(row))
            }
        }
    }

    /** Clears all history, returning the removed entries for undo. */
    suspend fun clearHistory(): List<HistoryEntry> {
        val entries = database.readHistoryDao().allHistory()
        database.readHistoryDao().clear()
        return entries
    }

    /** Restores a cleared history, skipping stories that have since been deleted. */
    suspend fun restoreClearedHistory(entries: Collection<HistoryEntry>) =
        restoreHistory(entries)

    /** Stores the scroll fraction through the stored article reader. */
    suspend fun saveProgress(articleId: String, scroll: Float?) =
        reader.saveScroll(articleId, scroll)

    /** The saved fraction for one article, while it is unfinished. */
    fun observeScroll(articleId: String): Flow<Float?> = reader.scroll(articleId)

    /**
     * The newest unfinished article for the resume card. Progress, language and
     * source selection are filtered before the single-row pick.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeResume(): Flow<ResumeEntry?> = resumeFilters.observe().flatMapLatest { filter ->
        val allSources = if (filter.sourceIds.isNullOrEmpty()) 1 else 0
        val sources = filter.sourceIds.orEmpty().ifEmpty { listOf("") }
        database.readHistoryDao().observeResume(
            minimumProgress = MINIMUM_RESUME_PROGRESS,
            language = filter.language,
            sourceIds = sources,
            allSources = allSources
        ).map { row -> row?.toResumeEntry() }
    }

    private companion object {
        const val MINIMUM_RESUME_PROGRESS = 0.01f
        const val HTTP_SCHEME = "http://"
        const val HTTPS_SCHEME = "https://"
        const val MOVE_CHUNK_SIZE = 500
    }
}

/**
 * Applies a pure transform to each page of another offset-keyed paging source.
 * Invalidation travels both ways, and the refresh key clips the anchor position
 * the same way the room limit-offset source does so a refresh keeps the reader's
 * place instead of jumping to the top.
 */
private class MappedPagingSource<V : Any, T : Any>(
    private val source: PagingSource<Int, V>,
    private val transform: (V) -> T
) : PagingSource<Int, T>() {
    init {
        registerInvalidatedCallback { source.invalidate() }
        source.registerInvalidatedCallback { invalidate() }
    }

    override val jumpingSupported: Boolean get() = source.jumpingSupported

    override val keyReuseSupported: Boolean get() = source.keyReuseSupported

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, T> =
        when (val result = source.load(params)) {
            is LoadResult.Page -> LoadResult.Page(
                data = result.data.map(transform),
                prevKey = result.prevKey,
                nextKey = result.nextKey,
                itemsBefore = result.itemsBefore,
                itemsAfter = result.itemsAfter
            )
            is LoadResult.Error -> LoadResult.Error(result.throwable)
            is LoadResult.Invalid -> LoadResult.Invalid()
        }

    override fun getRefreshKey(state: PagingState<Int, T>): Int? =
        state.anchorPosition?.let { anchor ->
            (anchor - state.config.initialLoadSize / 2).coerceAtLeast(0)
        }
}

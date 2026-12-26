package xyz.navinda.ceylonnews.testing

import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.article.ArticleHandle
import xyz.navinda.ceylonnews.data.article.ArticleReader
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.store.ArticleWriter
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock

/** In-memory image store for tests that checks pin and unpin calls. */
class TestImageStore : SavedImageStore {
    val pinned = mutableMapOf<String, String>()
    val unpinned = mutableSetOf<String>()

    override suspend fun pin(articleId: String, imageUrl: String, referer: String?): String? {
        val stored = "file:///saved/$articleId/image"
        pinned[articleId] = stored
        return stored
    }

    override suspend fun unpin(articleId: String) {
        unpinned += articleId
        pinned.remove(articleId)
    }

    override suspend fun pruneOrphans(savedArticleIds: Set<String>) = Unit

    override suspend fun sizeBytes(): Long = 0L

    override suspend fun clearAll() = Unit
}

/** Article reader backed by the new database, for stored-screen tests. */
class StoredTestReader(
    private val database: NewsDatabase,
    val images: SavedImageStore,
    private val clock: Clock
) : ArticleReader {
    override suspend fun resolveId(articleId: String, articleUrl: String?): String? {
        database.articleDao().byId(articleId)?.let { return it.articleId }
        val url = articleUrl ?: articleId
        return database.articleDao().byKey(url)?.articleId
    }

    override suspend fun open(articleId: String): ArticleHandle =
        throw UnsupportedOperationException("open is not used in this test")

    override fun saved(articleId: String): Flow<Boolean> =
        database.savedArticleDao().observeIsSaved(articleId)

    override suspend fun toggleSaved(articleId: String) {
        val dao = database.savedArticleDao()
        if (dao.byArticleId(articleId) != null) {
            dao.delete(articleId)
            images.unpin(articleId)
            return
        }
        val row = database.articleDao().byId(articleId) ?: return
        val saved = SavedArticleEntity(
            articleId = row.articleId,
            savedAt = clock.nowMillis(),
            title = row.title,
            sourceName = row.sourceName,
            imageUrl = row.imageUrl,
            ingestedAt = row.firstSeenAt,
            imageReferer = row.imageReferer,
            publishedAt = row.publishedAt,
            timePrecision = row.timePrecision ?: "day",
            timeConfidence = row.timeConfidence ?: 0,
            timeSource = row.timeSource,
            timeStatus = row.timeStatus ?: "missing",
            publishedRaw = row.timeRaw,
            publishedZone = row.timeZone,
            updatedAt = row.updatedAt
        )
        dao.save(saved)
        val image = row.imageUrl?.takeIf { it.isNotBlank() }
        if (image != null && !image.startsWith("file:")) {
            val stored = images.pin(articleId, image, row.imageReferer) ?: return
            if (dao.byArticleId(articleId) != null) {
                dao.updateSavedImage(articleId, stored)
            }
        }
    }

    override suspend fun related(
        articleId: String,
        limit: Int,
        feedId: String?
    ): List<ArticleSummary> = emptyList()

    override suspend fun nextStory(articleId: String, feedId: String?): ArticleSummary? = null

    override fun scroll(articleId: String): Flow<Float?> =
        database.readHistoryDao().observeScroll(articleId)

    override suspend fun saveScroll(articleId: String, fraction: Float?) =
        database.readHistoryDao().saveProgress(articleId, fraction)
}

/** Stores one story and its search row, returning the story row. */
suspend fun storeTestStory(
    database: NewsDatabase,
    id: String,
    title: String = "Title $id",
    language: String = "en",
    sourceId: String = "source",
    pipelineId: String = "$sourceId/$language",
    url: String = "https://example.test/$id",
    summary: String = "Summary for $id",
    imageUrl: String? = null
): StoredArticleEntity {
    val article = StoredArticleEntity(
        articleId = id,
        pipelineId = pipelineId,
        sourceId = sourceId,
        sourceName = sourceId,
        language = language,
        url = url,
        title = title,
        excerpt = summary,
        imageUrl = imageUrl,
        sortAt = 1,
        firstSeenAt = 1
    )
    val rowId = ArticleWriter(database).saveStory(article, listOf(url), summary).rowId
    return article.copy(rowId = rowId)
}

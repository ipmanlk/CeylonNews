package xyz.navinda.ceylonnews.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.content.StoredContentCodec
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.mapper.toSummary
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.Content
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.ingest.discovery.UrlRules
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleBlockConverter

/**
 * The article detail reads local rows and fetches a publisher body only when
 * the summary has no current local content.
 */
@Singleton
class ArticleRepository @Inject constructor(
    private val database: CnDatabase,
    private val contentRefresher: ArticleContentRefresher
) {
    fun summary(id: String): Flow<ArticleEntity?> = database.articleDao().observeById(id)

    fun content(id: String): Flow<Content?> =
        database.articleContentDao().observeByArticleId(id)
            .map { entity -> entity?.let(StoredContentCodec::decodeBlocks) }
            .flowOn(Dispatchers.Default)

    suspend fun refresh(id: String): Result<Unit> = contentRefresher.refresh(id)

    /** True when the stored body is absent, corrupt or predates the current pipeline. */
    suspend fun needsContentRefresh(id: String): Boolean = withContext(Dispatchers.Default) {
        val entity = database.articleContentDao().byArticleId(id) ?: return@withContext true
        val decoded = runCatching { StoredContentCodec.decodeBlocks(entity) }.getOrNull()
        entity.blocksVersion < ArticleBlockConverter.VERSION ||
            entity.bodyHtml.isNullOrBlank() ||
            decoded == null ||
            decoded.blocks.isEmpty()
    }

    suspend fun idForUrl(url: String): String? {
        val canonical = UrlRules.canonicalize(url) ?: return null
        return database.articleUrlDao().articleId(canonical)
    }

    suspend fun related(id: String, language: Language?): Result<List<ArticleSummary>> =
        runCatching {
            val article = database.articleDao().byId(id) ?: return@runCatching emptyList()
            database.articleDao().related(
                articleId = id,
                sourceId = article.sourceId,
                language = language?.code,
                limit = 6
            ).map { it.toSummary() }
        }
}

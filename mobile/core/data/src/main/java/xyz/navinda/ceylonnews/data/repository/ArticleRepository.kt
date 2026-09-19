package xyz.navinda.ceylonnews.data.repository

import androidx.room3.withWriteTransaction
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import xyz.navinda.ceylonnews.data.content.ContentCodec
import xyz.navinda.ceylonnews.data.content.ContentValidator
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.db.upsertSummaries
import xyz.navinda.ceylonnews.data.mapper.toEntity
import xyz.navinda.ceylonnews.data.mapper.toSummary
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.Content
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.network.ApiCall
import xyz.navinda.ceylonnews.data.network.CeylonNewsApi
import xyz.navinda.ceylonnews.data.network.dto.ArticleDetailDto
import xyz.navinda.ceylonnews.data.reading.countWords
import xyz.navinda.ceylonnews.data.reading.wordCount
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * The article detail. The screen observes the cached row and the stored body;
 * opening an article refreshes it and writes the result back in place.
 */
@Singleton
class ArticleRepository @Inject constructor(
    private val api: CeylonNewsApi,
    private val database: CnDatabase,
    private val clock: Clock
) {
    fun summary(id: String): Flow<ArticleEntity?> = database.articleDao().observeById(id)

    fun content(id: String): Flow<Content?> =
        database.articleContentDao().observeByArticleId(id).map { entity ->
            entity?.let {
                ContentValidator.parse(it.blocksVersion, ContentCodec.decode(it.blocksJson))
            }
        }

    suspend fun refresh(id: String): Result<Unit> =
        ApiCall.safe { api.article(id) }.map { detail -> store(detail) }

    suspend fun related(id: String, language: Language?): Result<List<ArticleSummary>> =
        ApiCall.safe {
            api.related(id = id, limit = 6, language = language?.code)
        }.map { envelope ->
            val now = clock.nowMillis()
            val entities = envelope.items.mapNotNull { it.toEntity(now) }
            database.withWriteTransaction {
                database.articleDao().upsertSummaries(entities)
            }
            entities.map { it.toSummary() }
        }

    private suspend fun store(detail: ArticleDetailDto) {
        val now = clock.nowMillis()
        val entity = detail.toEntity(now) ?: return
        val rawContent = detail.content?.takeIf { it.blocks.isNotEmpty() }
        val parsedContent = rawContent?.let {
            ContentValidator.parse(it.version, it.blocks)
        }
        val estimate = detail.contentText?.let(::countWords) ?: parsedContent?.wordCount()
        database.withWriteTransaction {
            val previous = database.articleDao().byId(detail.id)
            database.articleDao().upsertAll(
                listOf(entity.copy(wordCount = estimate ?: previous?.wordCount))
            )
            val content = detail.content
            if (content != null && content.blocks.isNotEmpty()) {
                database.articleContentDao().upsert(
                    ArticleContentEntity(
                        articleId = detail.id,
                        blocksVersion = content.version,
                        blocksJson = ContentCodec.encode(content.blocks),
                        contentText = detail.contentText,
                        fetchedAt = now
                    )
                )
            }
            // The stamp is written even for an empty body, so a text-less article
            // is not re-fetched on every open.
            database.articleDao().markContentFetched(detail.id, now)
        }
    }
}

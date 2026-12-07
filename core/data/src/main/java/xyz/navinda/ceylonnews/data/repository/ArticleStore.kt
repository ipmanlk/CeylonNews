package xyz.navinda.ceylonnews.data.repository

import androidx.room3.withWriteTransaction
import javax.inject.Inject
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.db.entity.ArticleSearchMapEntity
import xyz.navinda.ceylonnews.data.db.entity.ArticleUrlEntity
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.ingest.clean.ArticleCleanup
import xyz.navinda.ceylonnews.ingest.time.ResolvedTime
import xyz.navinda.ceylonnews.ingest.time.TimeStatus

/** Writes article rows and keeps their aliases and search row in the same commit. */
@Singleton
internal class ArticleStore @Inject constructor(private val database: CnDatabase) {
    suspend fun storeSummary(article: ArticleEntity, aliases: List<String>) {
        store(listOf(article), emptyList(), aliases.associateWith { article.id })
    }

    suspend fun storeContent(
        article: ArticleEntity,
        content: ArticleContentEntity,
        aliases: List<String>
    ) {
        store(listOf(article), listOf(content), aliases.associateWith { article.id })
    }

    suspend fun storeSummariesInTransaction(
        articles: List<ArticleEntity>,
        aliasesByArticle: Map<String, List<String>>
    ) {
        write(
            articles,
            emptyList(),
            aliasesByArticle.entries.flatMap { (articleId, aliases) ->
                aliases.map { it to articleId }
            }.toMap()
        )
    }

    suspend fun existingArticleId(url: String): String? =
        database.articleUrlDao().articleId(url)

    suspend fun fillMissingTitle(articleId: String, title: String, now: Long) {
        val cleaned = ArticleCleanup.cleanTitle(title)
        if (cleaned.isBlank()) return
        val article = database.articleDao().byId(articleId) ?: return
        if (article.title.isNotBlank()) return
        store(
            listOf(article.copy(title = cleaned, rowUpdatedAt = now)),
            emptyList(),
            emptyMap()
        )
    }

    suspend fun fillMissingImage(articleId: String, imageUrl: String, now: Long) {
        if (imageUrl.isBlank()) return
        database.articleDao().fillMissingImage(articleId, imageUrl, now)
    }

    suspend fun fillMissingTime(articleId: String, time: ResolvedTime, now: Long) {
        val publishedAt = time.publishedAt ?: return
        if (time.status == TimeStatus.Future) return
        database.articleDao().fillMissingTime(
            articleId = articleId,
            publishedAt = publishedAt.toEpochMilli(),
            precision = time.precision.name.lowercase(),
            confidence = time.confidence.value,
            source = time.source?.name?.lowercase(),
            kind = time.kind.name.lowercase(),
            status = time.status.name.lowercase(),
            raw = time.raw,
            zone = time.zone?.id,
            updatedAt = time.updatedAt?.toEpochMilli(),
            sortAt = time.sortAt.toEpochMilli(),
            now = now
        )
    }

    suspend fun deleteRejected(articleId: String): Int {
        val search = database.articleSearchDao()
        val rowId = search.rowId(articleId)
        val deleted = database.articleDao().deleteRejected(articleId)
        if (deleted > 0 && rowId != null) search.deleteIndexRow(rowId)
        return deleted
    }

    private suspend fun store(
        articles: List<ArticleEntity>,
        contentRows: List<ArticleContentEntity>,
        aliases: Map<String, String>
    ) {
        if (articles.isEmpty()) return
        database.withWriteTransaction { write(articles, contentRows, aliases) }
    }

    private suspend fun write(
        articles: List<ArticleEntity>,
        contentRows: List<ArticleContentEntity>,
        aliases: Map<String, String>
    ) {
        if (articles.isEmpty()) return
        val contentByArticle = contentRows.associateBy { it.articleId }
        database.articleDao().upsertAll(articles)
        for (content in contentRows) {
            database.articleContentDao().upsert(content)
        }
        database.articleUrlDao().insertAllIfNew(
            aliases.map { (url, id) ->
                ArticleUrlEntity(
                    normalizedUrl = url,
                    articleId = id,
                    isCanonical = url == articles.firstOrNull { it.id == id }?.url
                )
            }
        )
        articles.forEach { article ->
            val existingContent = contentByArticle[article.id]
                ?: database.articleContentDao().byArticleId(article.id)
            val bodyText = contentByArticle[article.id]?.contentText
                ?: existingContent?.contentText
                ?: article.excerpt.orEmpty()
            val search = database.articleSearchDao()
            search.ensureMapRow(ArticleSearchMapEntity(articleId = article.id))
            val rowId = checkNotNull(search.rowId(article.id))
            search.deleteIndexRow(rowId)
            search.insertIndexRow(
                rowId = rowId,
                title = article.title,
                excerpt = article.excerpt.orEmpty(),
                searchText = bodyText.takeCodePoints(500)
            )
        }
    }

    private fun String.takeCodePoints(limit: Int): String {
        val end = offsetByCodePoints(0, codePointCount(0, length).coerceAtMost(limit))
        return substring(0, end)
    }
}

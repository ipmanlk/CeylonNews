package xyz.navinda.ceylonnews.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.model.WidgetArticle

/** Reads the few article fields the home-screen widget can render. */
@Singleton
class WidgetRepository @Inject constructor(private val database: CnDatabase) {
    suspend fun latest(limit: Int): List<WidgetArticle> =
        database.articleDao().latest(limit).map { article ->
            WidgetArticle(
                id = article.id,
                title = article.title,
                sourceName = article.sourceName,
                url = article.url,
                sortAt = article.sortAt,
                ingestedAt = article.ingestedAt,
                publishedAt = article.publishedAt,
                updatedAt = article.updatedAt,
                timeKind = article.timeKind,
                timeStatus = article.timeStatus,
                timeConfidence = article.timeConfidence,
                timePrecision = article.timePrecision
            )
        }
}

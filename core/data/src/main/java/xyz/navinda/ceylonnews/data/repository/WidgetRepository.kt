package xyz.navinda.ceylonnews.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.model.WidgetArticle
import xyz.navinda.ceylonnews.data.settings.SettingsRepository

/** Reads the few article fields the home-screen widget can render. */
@Singleton
class WidgetRepository @Inject constructor(
    private val database: CnDatabase,
    private val settings: SettingsRepository
) {
    /** The language and theme the widget paints, so a change can repaint it. */
    val appearance: Flow<WidgetAppearance> = settings.settings
        .map { stored ->
            WidgetAppearance(
                language = stored.language ?: DEFAULT_LANGUAGE,
                theme = stored.theme
            )
        }
        .distinctUntilChanged()

    suspend fun latest(limit: Int): List<WidgetArticle> {
        val language = settings.current().language ?: DEFAULT_LANGUAGE
        return database.articleDao().latest(language, limit).map { article ->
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
                timePrecision = article.timePrecision,
                publishedZone = article.publishedZone
            )
        }
    }

    private companion object {
        const val DEFAULT_LANGUAGE = "en"
    }
}

/** The settings that decide which stories the widget shows and how it looks. */
data class WidgetAppearance(val language: String, val theme: ThemeChoice)

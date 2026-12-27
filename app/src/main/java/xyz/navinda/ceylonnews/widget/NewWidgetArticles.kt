package xyz.navinda.ceylonnews.widget

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.model.WidgetArticle
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.ESTIMATED_PLACEMENT
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity

/** The settings that decide which stories the widget shows and how it looks. */
data class WidgetAppearance(val language: String, val theme: ThemeChoice)

/** The stored stories the widget shows, read from the new store and with estimates left out. */
@Singleton
class NewWidgetArticles @Inject constructor(
    private val database: NewsDatabase,
    private val settings: SettingsRepository
) {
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
        return database.widgetDao()
            .newest(language, ESTIMATED_PLACEMENT, limit)
            .map(StoredArticleEntity::toWidgetArticle)
    }

    private companion object {
        const val DEFAULT_LANGUAGE = "en"
    }
}

private fun StoredArticleEntity.toWidgetArticle(): WidgetArticle {
    val status = widgetTimeStatus(timeStatus)
    return WidgetArticle(
        id = articleId,
        title = title,
        sourceName = sourceName,
        url = url,
        sortAt = sortAt,
        ingestedAt = firstSeenAt,
        publishedAt = publishedAt,
        updatedAt = updatedAt,
        timeKind = if (status == "updated") "updated" else "added",
        timeStatus = status,
        timeConfidence = timeConfidence ?: 0,
        timePrecision = timePrecision ?: "minute",
        publishedZone = timeZone
    )
}

/**
 * The stored status as the widget's time label expects it. The label treats a missing
 * date and a low-confidence one by showing when the story was first seen, and reads the
 * updated kind separately; the rest keep their published date.
 */
internal fun widgetTimeStatus(stored: String?): String = when (stored?.lowercase()) {
    null, "missing", "skipped" -> "missing"
    "low_confidence" -> "lowconfidence"
    "date_only" -> "dateonly"
    "exact" -> "exact"
    "updated" -> "updated"
    "scheduled" -> "scheduled"
    else -> "missing"
}

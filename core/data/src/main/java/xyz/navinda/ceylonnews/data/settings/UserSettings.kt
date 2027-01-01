package xyz.navinda.ceylonnews.data.settings

import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.model.VideoLoading
import xyz.navinda.ceylonnews.data.settings.RecommendedSources

/** The refresh interval a fresh install uses, in minutes. */
const val DEFAULT_REFRESH_INTERVAL_MINUTES = 30

/** Everything the user can change, as one immutable value. */
data class UserSettings(
    val theme: ThemeChoice = ThemeChoice.System,
    val language: String? = null,
    val customFont: Boolean = false,
    /** The source choice per language; a missing language means [SourceChoice.Recommended]. */
    val sourceChoices: Map<String, SourceChoice> = emptyMap(),
    val recentSearches: List<String> = emptyList(),
    val articleFontSize: ArticleFontSize = ArticleFontSize.Medium,
    val firstRunCompleted: Boolean = false,
    val hideRead: Boolean = false,
    val savedSort: SavedSort = SavedSort.NewestSaved,
    val feedDensity: FeedDensity = FeedDensity.Comfortable,
    val refreshIntervalMinutes: Int = DEFAULT_REFRESH_INTERVAL_MINUTES,
    val allowMobileData: Boolean = true,
    val imageLoading: ImageLoading = ImageLoading.Always,
    val videoLoading: VideoLoading = VideoLoading.WithArticle,
    val preloadArticles: Boolean = true,
    val newStoryAlerts: Boolean = false,
    val alertIntervalMinutes: Int = 60,
    /** Wall-clock time of the last posted new-story notification. */
    val lastAlertAt: Long = 0
) {
    /** The reader's choice for one language. */
    fun choiceFor(language: String): SourceChoice =
        sourceChoices[language] ?: SourceChoice.Recommended

    /**
     * The source ids a language shows. null means every source; otherwise only these ids.
     * Recommended resolves to the active catalog list, or all sources if it is unavailable.
     */
    fun sourcesFor(language: String, recommended: RecommendedSources): Set<String>? =
        when (val choice = choiceFor(language)) {
            SourceChoice.Recommended -> recommended.idsFor(language).takeIf { it.isNotEmpty() }
            SourceChoice.All -> null
            is SourceChoice.Only -> choice.ids
        }
}

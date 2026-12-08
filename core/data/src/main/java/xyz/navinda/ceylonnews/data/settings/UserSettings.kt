package xyz.navinda.ceylonnews.data.settings

import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.model.VideoLoading

/** The refresh interval a fresh install uses, in minutes. */
const val DEFAULT_REFRESH_INTERVAL_MINUTES = 30

/** Everything the user can change, as one immutable value. */
data class UserSettings(
    val theme: ThemeChoice = ThemeChoice.System,
    val language: String? = null,
    val customFont: Boolean = false,
    /** null means every source for the language; an empty list means none. */
    val selectedSourceIds: Map<String, List<String>?> = emptyMap(),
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
    /** Newest first-seen timestamp already covered by a notification. */
    val notificationCursorAt: Long = 0,
    /** Wall-clock time of the last posted new-story notification. */
    val lastAlertAt: Long = 0
) {
    fun sourcesFor(language: String): List<String>? = selectedSourceIds[language]
}

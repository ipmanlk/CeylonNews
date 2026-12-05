package xyz.navinda.ceylonnews.data.settings

import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.model.ThemeChoice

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
    val refreshIntervalMinutes: Int = 60,
    val allowMobileData: Boolean = true,
    val archiveAutoFill: Boolean = false
) {
    fun sourcesFor(language: String): List<String>? = selectedSourceIds[language]
}

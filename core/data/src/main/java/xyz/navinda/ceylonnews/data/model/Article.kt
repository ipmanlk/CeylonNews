package xyz.navinda.ceylonnews.data.model

/** The three content languages the app serves. */
enum class Language(val code: String) {
    En("en"),
    Si("si"),
    Ta("ta"),
    Unknown("");

    companion object {
        fun fromCode(code: String?): Language =
            entries.firstOrNull { it.code == code } ?: Unknown
    }
}

/** The article size setting the reader chooses. */
enum class ArticleFontSize(val value: String, val sizeSp: Int) {
    Small("small", 15),
    Medium("medium", 17),
    Large("large", 19),
    ExtraLarge("xlarge", 21)
    ;

    companion object {
        fun fromValue(value: String?): ArticleFontSize =
            entries.firstOrNull { it.value == value } ?: Medium
    }
}

/** The theme the app draws in. System follows the OS, including live changes. */
enum class ThemeChoice(val value: String) {
    System("system"),
    Light("light"),
    Dark("dark"),
    Black("black")
    ;

    /** Follows the OS flag for System, otherwise keeps the explicit choice. */
    fun resolve(systemDark: Boolean): ThemeChoice = when (this) {
        System -> if (systemDark) Dark else Light
        Light -> Light
        Dark -> Dark
        Black -> Black
    }

    companion object {
        fun fromValue(value: String?): ThemeChoice =
            entries.firstOrNull { it.value == value } ?: System
    }
}

/** The saved-list order the reader chooses. */
enum class SavedSort(val value: String) {
    NewestSaved("newest_saved"),
    OldestSaved("oldest_saved"),
    NewestPublished("newest_published")
    ;

    companion object {
        fun fromValue(value: String?): SavedSort =
            entries.firstOrNull { it.value == value } ?: NewestSaved
    }
}

/** The feed card recipe the reader chooses. */
enum class FeedDensity(val value: String) {
    Comfortable("comfortable"),
    Compact("compact")
    ;

    companion object {
        fun fromValue(value: String?): FeedDensity =
            entries.firstOrNull { it.value == value } ?: Comfortable
    }
}

/** Which card a feed position renders. */
enum class CardRecipe {
    Hero,
    Standard,
    Compact
}

/** A news source as the filter row and the pruning rule need it. */
data class Source(
    val id: String,
    val name: String,
    val languages: List<Language>,
    val homepage: String?
)

/** A cached article summary, independent of how it is stored. */
data class ArticleSummary(
    val id: String,
    val sourceId: String,
    val sourceName: String,
    val title: String,
    val url: String,
    val language: Language,
    val ingestedAtMillis: Long,
    val excerpt: String?,
    val imageUrl: String?,
    val imageWidth: Int?,
    val imageHeight: Int?,
    val imageReferer: String? = null,
    val publishedAtMillis: Long? = null,
    val updatedAtMillis: Long? = null,
    val timePrecision: String = "day",
    val timeConfidence: Int = 0,
    val timeKind: String = "added",
    val timeStatus: String = "missing",
    val publishedZone: String? = null
)

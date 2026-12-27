package xyz.navinda.ceylonnews.data.model

/**
 * A saved article with the small snapshot the Saved list shows even when the
 * cached article row has been pruned.
 */
data class SavedEntity(
    val articleId: String,
    val savedAt: Long,
    val title: String,
    val sourceName: String,
    val imageUrl: String?,
    val ingestedAt: Long,
    val folderId: String? = null,
    val imageReferer: String? = null,
    val publishedAt: Long? = null,
    val timePrecision: String = "day",
    val timeConfidence: Int = 0,
    val timeSource: String? = null,
    val timeKind: String = "added",
    val timeStatus: String = "missing",
    val publishedRaw: String? = null,
    val publishedZone: String? = null,
    val updatedAt: Long? = null
)

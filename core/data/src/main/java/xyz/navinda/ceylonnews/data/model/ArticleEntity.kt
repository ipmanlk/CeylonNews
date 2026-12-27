package xyz.navinda.ceylonnews.data.model

/**
 * One cached article summary. Content blocks live in a separate table, while a
 * small reading estimate stays on the summary so feed queries never read a body.
 */
data class ArticleEntity(
    val id: String,
    val sourceId: String,
    val sourceName: String,
    val title: String,
    val url: String,
    val language: String,
    val ingestedAt: Long,
    val excerpt: String?,
    val imageUrl: String?,
    val imageReferer: String? = null,
    val imageWidth: Int?,
    val imageHeight: Int?,
    val fetchedAt: Long,
    val contentFetchedAt: Long? = null,
    val wordCount: Int? = null,
    val publishedAt: Long? = null,
    val timePrecision: String = "day",
    val timeConfidence: Int = 0,
    val timeSource: String? = null,
    val timeKind: String = "added",
    val timeStatus: String = "missing",
    val publishedRaw: String? = null,
    val publishedZone: String? = null,
    val updatedAt: Long? = null,
    val feedPosition: Int = 0,
    val sortAt: Long = ingestedAt,
    val rowUpdatedAt: Long = fetchedAt,
    val state: String = "summary",
    val discoveredVia: String = "feed",
    val bodyRequested: Boolean = false,
    val sourceRevision: Int = 1,
    val claimOwner: String? = null,
    val claimUntil: Long? = null
)

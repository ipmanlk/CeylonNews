package xyz.navinda.ceylonnews.data.model

/** One widget headline with the time fields its label needs. */
data class WidgetArticle(
    val id: String,
    val title: String,
    val sourceName: String,
    val url: String,
    val sortAt: Long,
    val ingestedAt: Long,
    val publishedAt: Long?,
    val updatedAt: Long?,
    val timeKind: String,
    val timeStatus: String,
    val timeConfidence: Int,
    val timePrecision: String,
    val publishedZone: String? = null
)

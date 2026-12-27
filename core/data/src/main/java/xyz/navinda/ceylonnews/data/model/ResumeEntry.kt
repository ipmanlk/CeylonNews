package xyz.navinda.ceylonnews.data.model

/** The newest unfinished article with its row attached, for the resume card. */
data class ResumeEntry(
    val article: ArticleEntity,
    val scroll: Float
)

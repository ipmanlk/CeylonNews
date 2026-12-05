package xyz.navinda.ceylonnews.data.repository

/** Loads a publisher body into local storage when a reader requests it. */
fun interface ArticleContentRefresher {
    suspend fun refresh(articleId: String): Result<Unit>

    suspend fun prefetch(articleId: String): Result<Unit> = refresh(articleId)
}

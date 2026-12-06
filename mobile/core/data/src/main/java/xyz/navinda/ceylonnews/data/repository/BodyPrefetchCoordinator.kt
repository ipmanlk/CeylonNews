package xyz.navinda.ceylonnews.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.data.db.CnDatabase

/** Fetches a bounded page of cached summaries whose article body is missing. */
@Singleton
class BodyPrefetchCoordinator @Inject constructor(
    private val database: CnDatabase,
    private val contentRefresher: ArticleContentRefresher
) {
    private val mutex = Mutex()

    suspend fun prefetch(language: String): Result<BodyPrefetchReport> =
        mutex.withLock { prefetchLocked(language) }

    private suspend fun prefetchLocked(language: String): Result<BodyPrefetchReport> = try {
        val articles = database.articleDao().needingContent(language, MAX_BODIES)
        var stored = 0
        var failed = 0
        var bytes = 0L
        for (article in articles) {
            if (bytes >= MAX_BYTES) break
            val result = contentRefresher.prefetch(article.id)
            if (result.isFailure) {
                failed++
                continue
            }
            val content = database.articleContentDao().byArticleId(article.id)
            if (content != null) {
                stored++
                bytes += content.bodyBytes
            }
        }
        Result.success(BodyPrefetchReport(stored, failed, bytes))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private companion object {
        const val MAX_BODIES = 20
        const val MAX_BYTES = 50L * 1024 * 1024
    }
}

data class BodyPrefetchReport(val stored: Int, val failed: Int, val bytes: Long)

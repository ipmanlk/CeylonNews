package xyz.navinda.ceylonnews.ingest.engine.fetch

import java.time.Instant
import okhttp3.Headers
import xyz.navinda.ceylonnews.ingest.engine.FailureKind

/** One answer a list or a story page gave, with the time that answer's own header supports. */
internal data class FetchAnswer(
    val text: String,
    val finalUrl: String,
    val status: Int,
    val headers: Headers?,
    val fetchedAt: Instant,
    val answerNow: Instant
)

internal sealed interface FetchOutcome {
    data class Success(val answer: FetchAnswer) : FetchOutcome

    data object NotModified : FetchOutcome

    data class Failed(
        val kind: FailureKind,
        val retryAt: Instant? = null,
        val detail: String? = null,
        val status: Int? = null,
        val bodyText: String? = null
    ) : FetchOutcome
}

package xyz.navinda.ceylonnews.ingest.net

import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Headers
import xyz.navinda.ceylonnews.ingest.engine.FailureKind

/** What the caller expects the answer to contain, checked before parsing. */
enum class ExpectedContent {
    ANY,
    HTML,
    JSON,
    XML
}

/** Size limit class for one answer. */
enum class FetchResource {
    PAGE,
    LIST
}

/** The built-in response size limits. A recipe cannot raise them. */
data class ResponseLimits(
    val pageBytes: Long = 2L * 1024 * 1024,
    val listBytes: Long = 5L * 1024 * 1024
) {
    fun bytesFor(resource: FetchResource): Long = when (resource) {
        FetchResource.PAGE -> pageBytes
        FetchResource.LIST -> listBytes
    }
}

/** Sizes and counts used by one refresh, background run or load-older action. */
class RunBudget(private val maxRequests: Int, private val maxBytes: Long) {
    private val requests = AtomicLong()
    private val bytes = AtomicLong()

    init {
        require(maxRequests >= 0) { "maxRequests must not be negative" }
        require(maxBytes >= 0) { "maxBytes must not be negative" }
    }

    fun takeRequest(): Boolean {
        while (true) {
            val current = requests.get()
            if (current >= maxRequests) return false
            if (requests.compareAndSet(current, current + 1)) return true
        }
    }

    fun consumeBytes(count: Long): Boolean {
        if (count < 0) return false
        while (true) {
            val current = bytes.get()
            if (current + count > maxBytes) return false
            if (bytes.compareAndSet(current, current + count)) return true
        }
    }

    val requestsUsed: Int get() = requests.get().toInt()
    val bytesUsed: Long get() = bytes.get()
    val remainingBytes: Long get() = (maxBytes - bytes.get()).coerceAtLeast(0)
    val remainingRequests: Int
        get() = (maxRequests.toLong() - requests.get()).coerceAtLeast(0).toInt()

    companion object {
        fun unlimited(): RunBudget = RunBudget(Int.MAX_VALUE, Long.MAX_VALUE)
    }
}

/** Typed outcome of one fetch. */
sealed interface FetchResult {
    data class Success(
        val url: String,
        val status: Int,
        val headers: Headers,
        val body: ByteArray,
        val fetchedAt: Instant
    ) : FetchResult {
        val contentType: String? get() = headers["Content-Type"]

        fun bodyText(charsetOverride: String? = null): String =
            decodeBody(body, contentType, charsetOverride)
    }

    /** The server answered that the stored validators still stand. */
    data object NotModified : FetchResult

    data class Failed(
        val kind: FailureKind,
        val retryAt: Instant? = null,
        val detail: String? = null,
        val status: Int? = null,
        val bodyText: String? = null
    ) : FetchResult
}

/** Identifies host limits for one publisher source. Shared hosts stay separate per source. */
data class HostScope(val host: String, val sourceId: String) {
    companion object {
        fun of(host: String, sourceId: String): HostScope =
            HostScope(host.lowercase().trimEnd('.'), sourceId)
    }
}

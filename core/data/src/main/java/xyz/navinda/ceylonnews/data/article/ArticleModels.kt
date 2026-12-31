package xyz.navinda.ceylonnews.data.article

import java.time.Instant
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.Content
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/** Why an article could not be shown in full, in words the article screen understands. */
enum class FailureReason {
    OFFLINE,
    TIMEOUT,
    NETWORK,
    RATE_LIMITED,
    ROBOTS,
    BOT_CHECK,
    NEEDS_FOREGROUND,
    TOO_LARGE,
    OTHER_DOMAIN,
    WRONG_TYPE,
    NO_ITEMS,
    NO_BODY,
    CHECKS_FAILED,
    REFETCH,
    REMOVED_BY_PUBLISHER,
    PUBLISHER_ERROR,
    RECIPE_MISSING,
    UNKNOWN
}

/** One failure as the article screen shows it, including the publisher link. */
data class ArticleFailure(
    val kind: FailureKind?,
    val reason: FailureReason,
    val detail: String?,
    val publisherUrl: String,
    val retryAt: Instant? = null,
    val usingFallback: Boolean = false
)

/** Everything the article screen draws for one open story. */
data class ArticleState(
    val articleId: String,
    val article: ArticleSummary? = null,
    val content: Content? = null,
    val text: String? = null,
    val textLanguage: String? = null,
    val source: ArticleAs? = null,
    val failure: ArticleFailure? = null,
    val loading: Boolean = false,
    val checking: Boolean = false,
    val notFound: Boolean = false,
    val fetchedAt: Instant? = null,
    val checkedAt: Instant? = null,
    val imageReferer: String? = null,
    val rawCopyAvailable: Boolean = false
) {
    val hasContent: Boolean get() = content != null && !text.isNullOrBlank()
}

/** One reader's view of an article. Closing it releases that reader's hold on the work. */
interface ArticleHandle {
    val articleId: String
    val state: StateFlow<ArticleState>

    /** Forces another download even when backoff or a no-retry failure says to wait. */
    suspend fun retry()

    /** Releases this reader's hold; the shared download stops when nobody else needs it. */
    fun close()
}

/** One reader's view of an article. Closing it releases that reader's hold on the work. */
class ArticleSession internal constructor(
    private val slot: ArticleSlot,
    private val closeSlot: (ArticleSlot) -> Unit,
    private val retrySlot: suspend (ArticleSlot) -> Unit
) : ArticleHandle {
    override val articleId: String get() = slot.articleId
    override val state: StateFlow<ArticleState> = slot.state
    private var closed = false

    /** Forces another download even when backoff or a no-retry failure says to wait. */
    override suspend fun retry() {
        if (!closed) retrySlot(slot)
    }

    /** Releases this reader's hold; the shared download stops when nobody else needs it. */
    override fun close() {
        if (closed) return
        closed = true
        closeSlot(slot)
    }
}

/** One shared open story: its state, readers and running work. */
internal class ArticleSlot(val articleId: String, initialState: ArticleState) {
    val state = MutableStateFlow(initialState)
    var references: Int = 1
    var job: Job? = null
    var active: Boolean = true
}

/** What prefetch may use right now. */
data class PrefetchEnvironment(
    val network: NetworkState = NetworkState.READY,
    val metered: Boolean = false,
    val foreground: Boolean = true,
    val backgroundRestricted: Boolean = false,
    val batteryPercent: Int = 100,
    val charging: Boolean = true,
    val availableStorageBytes: Long = Long.MAX_VALUE,
    val dataSaver: Boolean = false
)

/** Prefetch limits for one run. */
data class PrefetchLimits(
    val foregroundBytes: Long = 25L * 1024 * 1024,
    val backgroundBytes: Long = 50L * 1024 * 1024,
    val maxPerRun: Int = 20,
    val perPipeline: Int = 2,
    val jsonPerPipeline: Int = 5,
    val minFreeBytes: Long = 500L * 1024 * 1024
) {
    fun bytes(foreground: Boolean): Long =
        if (foreground) foregroundBytes else backgroundBytes
}

/** Raw-copy storage limits. Saved stories keep theirs inside the further saved allowance. */
data class RawCopyLimits(
    val maxAgeDays: Long = 14,
    val maxUnsaved: Int = 300,
    val maxUnsavedBytes: Long = 12L * 1024 * 1024,
    val maxSavedBytes: Long = 10L * 1024 * 1024,
    val maxFileBytes: Long = 400L * 1024
)

/** What cleaning raw copies removed. */
data class RawCleanupReport(
    val rowsDeleted: Int = 0,
    val filesDeleted: Int = 0,
    val bytesFreed: Long = 0
)

/** What one prefetch pass considered, fetched and saved. */
data class ArticlePrefetchReport(
    val considered: Int = 0,
    val fetched: Int = 0,
    val stored: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val bytes: Long = 0,
    val stopped: Boolean = false,
    val reasons: List<String> = emptyList()
)

/** What one pending-reprocessing batch did. */
data class ReprocessReport(
    val processed: Int = 0,
    val repaired: Int = 0,
    val rejected: Int = 0,
    val failed: Int = 0,
    val stale: Int = 0,
    val skipped: Int = 0
)

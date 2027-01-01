package xyz.navinda.ceylonnews.data.feed

import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/** What one refresh is asked to do. */
data class RefreshRequest(
    /** Only pipelines in this language take part; null means every language. */
    val language: String? = null,
    /** Only these publisher ids take part; null means every selected publisher. */
    val sourceIds: Set<String>? = null,
    /** A foreground refresh keeps the tighter byte budget. */
    val foreground: Boolean = false,
    /** Pull to refresh: due times are ignored, a host pause still is not. */
    val force: Boolean = false,
    /** How the phone can reach the network now, when the caller already knows. */
    val network: NetworkState = NetworkState.READY
)

/** What a refresh pass did, in the units the screen and diagnostics show. */
data class RefreshReport(
    val pipelines: Int = 0,
    val visited: Int = 0,
    val skipped: Int = 0,
    /** Pipelines whose recipe changed while they were fetching. */
    val stale: Int = 0,
    val stories: Int = 0,
    val rejected: Int = 0,
    val announced: Int = 0,
    val bodies: Int = 0,
    val notModified: Int = 0,
    val gapRequests: Int = 0,
    val recheckedPages: Int = 0,
    val failures: List<String> = emptyList()
) {
    /** Pipelines that were attempted rather than left by their due time. */
    val attempted: Int get() = (visited - skipped).coerceAtLeast(0)

    /** True when every attempted pipeline failed, so nothing new arrived. */
    val completeFailure: Boolean get() = attempted > 0 && failures.size >= attempted
}

/** Which part of a refresh the screen is watching. */
enum class RefreshPhase {
    STARTING,
    FETCHING,
    SAVING,
    GAP,
    RECHECK,
    DONE
}

/** What one pipeline's refresh did, for the pass report. */
internal sealed interface PipelineResult {
    data class Saved(
        val stats: StorySaveStats,
        val notModified: Int,
        val gapRequests: Int,
        val recheckedPages: Int
    ) : PipelineResult

    data object Stale : PipelineResult

    /** The pipeline was left alone or cannot fetch now; nothing was written. */
    data class Skipped(val reason: String) : PipelineResult

    data class Failed(
        val kind: FailureKind,
        val detail: String?,
        val retryAt: Instant?,
        /** A byte budget ran out, so the pass cannot make another request. */
        val exhausted: Boolean = false
    ) : PipelineResult
}

/** Progress of one refresh pass, so the screen can show a count and a source name. */
data class RefreshProgress(
    val phase: RefreshPhase = RefreshPhase.STARTING,
    val done: Int = 0,
    val total: Int = 0,
    val pipelineId: String? = null,
    val sourceName: String? = null,
    /** Pipelines in this pass that have finished, including skipped and failed pipelines. */
    val answered: Int = 0
) {
    val finished: Boolean get() = phase == RefreshPhase.DONE

    /** True while a pass is running, not while the flow still holds its idle default. */
    val active: Boolean get() = !finished && !(phase == RefreshPhase.STARTING && total == 0)
}

/** The writing surface a refresh uses to publish its progress. */
internal class RefreshProgressPublisher {
    private val state = MutableStateFlow(RefreshProgress())
    private val lock = Any()
    private var answered = 0

    val flow: StateFlow<RefreshProgress> = state.asStateFlow()

    fun begin(value: RefreshProgress) = synchronized(lock) {
        answered = 0
        state.value = value.copy(answered = 0)
    }

    fun publish(value: RefreshProgress) = synchronized(lock) {
        state.value = value.copy(answered = answered)
    }

    fun pipelineAnswered() = synchronized(lock) {
        answered++
        state.value = state.value.copy(answered = answered)
    }
}

/** Limits one refresh pass obeys. */
data class RefreshLimits(
    val foregroundBytes: Long = 25L * 1024 * 1024,
    val backgroundBytes: Long = 50L * 1024 * 1024,
    val backgroundMinutes: Long = 8
) {
    fun bytes(foreground: Boolean): Long =
        if (foreground) foregroundBytes else backgroundBytes
}

/**
 * The stored validators of a pipeline, or null when it has neither. A publisher may
 * give only a modification time, and that still lets the next request ask for a `304`.
 */
internal fun storedValidators(row: PipelineEntity): Validators? =
    if (row.etag != null || row.lastModified != null) {
        Validators(etag = row.etag, lastModified = row.lastModified)
    } else {
        null
    }

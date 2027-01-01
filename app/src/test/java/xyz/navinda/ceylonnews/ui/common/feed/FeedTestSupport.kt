package xyz.navinda.ceylonnews.ui.common.feed

import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedScroll
import xyz.navinda.ceylonnews.data.feed.FeedState
import xyz.navinda.ceylonnews.data.feed.RefreshProgress
import xyz.navinda.ceylonnews.data.feed.RefreshReport
import xyz.navinda.ceylonnews.data.feed.RefreshRequest
import xyz.navinda.ceylonnews.data.feed.footerActionFor
import xyz.navinda.ceylonnews.data.library.LibrarySource
import xyz.navinda.ceylonnews.data.library.SourceCatalog
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.engine.time.StoryOrigin
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.SessionView

internal fun testStoredStory(
    articleId: String,
    rowId: Long = articleId.hashCode().toLong(),
    sourceId: String = "derana",
    sourceName: String = "Derana",
    title: String = "Story $articleId"
): StoredArticleEntity = StoredArticleEntity(
    rowId = rowId,
    articleId = articleId,
    pipelineId = "$sourceId/en",
    sourceId = sourceId,
    sourceName = sourceName,
    language = "en",
    url = "https://example.test/$articleId",
    title = title,
    sortAt = 1_000L,
    origin = StoryOrigin.LATEST.name.lowercase(),
    firstSeenAt = 1_000L
)

internal class FakeFeedNetwork(initial: NetworkState = NetworkState.READY) : FeedNetwork {
    override val state = MutableStateFlow(initial)

    override suspend fun current(): NetworkState = state.value

    fun set(value: NetworkState) {
        state.value = value
    }
}

internal class FakeFeedRefresh : FeedRefreshGateway {
    override val progress = MutableStateFlow(RefreshProgress())

    private val arrivalFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override val arrivals: Flow<Unit> = arrivalFlow

    val requests = mutableListOf<RefreshRequest>()
    var result: Result<RefreshReport> = Result.success(RefreshReport())
    var hold: CompletableDeferred<Unit>? = null

    override suspend fun refresh(request: RefreshRequest): RefreshReport {
        requests += request
        val gate = hold
        if (gate != null) {
            hold = null
            gate.await()
        }
        return result.getOrThrow()
    }

    /** Tells the controller a source has just stored a story. */
    fun emitArrival() {
        arrivalFlow.tryEmit(Unit)
    }
}

internal class FakeFeedReadLookup : FeedReadLookup {
    val rows = MutableStateFlow<List<Long>>(emptyList())
    val bulkCalls = mutableListOf<List<Long>>()

    override suspend fun readRows(rows: List<Long>): List<Long> {
        bulkCalls += rows
        val read = this.rows.value.toSet()
        return rows.filter { it in read }
    }

    override fun observeRows(): Flow<List<Long>> = rows

    fun setRead(vararg ids: Long) {
        rows.value = ids.toList()
    }
}

/** A page whose loading is over, the way a real source reports it. */
private fun loadedPage(rows: List<StoredArticleEntity>): PagingData<StoredArticleEntity> {
    val done = LoadState.NotLoading(endOfPaginationReached = true)
    return PagingData.from(rows, LoadStates(refresh = done, prepend = done, append = done))
}

internal class FakeFeedHandle(
    request: FeedRequest,
    initialNetwork: NetworkState = NetworkState.READY,
    rows: List<StoredArticleEntity> = emptyList(),
    loadedCount: Int = rows.size,
    initialFooter: FooterState = if (initialNetwork == NetworkState.READY) {
        FooterState.None
    } else {
        FooterState.Blocked(initialNetwork)
    }
) : FeedScreenHandle {
    override val state = MutableStateFlow(
        FeedState(
            slot = request.slot,
            screen = request.screen,
            language = request.language.orEmpty(),
            session = SessionView(
                snapshotRow = 0L,
                held = emptySet(),
                horizon = Instant.MIN,
                readBefore = Instant.MIN,
                aside = emptyMap()
            ),
            request = request,
            hideRead = request.hideRead ?: false,
            footer = initialFooter,
            footerAction = footerActionFor(initialFooter),
            totalVisible = rows.size,
            loadedCount = loadedCount,
            network = initialNetwork,
            blocked = initialNetwork != NetworkState.READY,
            canShowSaved = initialNetwork != NetworkState.READY
        )
    )

    private val pagingData =
        MutableStateFlow<PagingData<StoredArticleEntity>>(loadedPage(rows))

    override val paging: Flow<PagingData<StoredArticleEntity>> = pagingData

    val actions = mutableListOf<String>()
    val reconfigurations = mutableListOf<FeedRequest>()
    val scrolls = mutableListOf<FeedScroll>()
    val networkChanges = mutableListOf<NetworkState>()
    val positionCalls = mutableListOf<String>()
    var closed = false
    var pullRefreshCount = 0
    var syncArrivalsCount = 0
    var releaseHeldCount = 0
    var onSyncArrivals: (() -> Unit)? = null
    var positionResult: Int? = null
    var reconfigureGate: CompletableDeferred<Unit>? = null
    var publishOnReconfigure: Boolean = true

    fun setRows(newRows: List<StoredArticleEntity>) {
        pagingData.value = loadedPage(newRows)
        state.update { it.copy(totalVisible = newRows.size, loadedCount = newRows.size) }
    }

    fun publishState(transform: (FeedState) -> FeedState) {
        state.update(transform)
    }

    override suspend fun reconfigure(request: FeedRequest) {
        actions += "reconfigure"
        reconfigurations += request
        val gate = reconfigureGate
        if (gate != null) {
            reconfigureGate = null
            gate.await()
        }
        if (publishOnReconfigure) applyRequest(request)
    }

    private fun applyRequest(request: FeedRequest) {
        state.update {
            it.copy(
                slot = request.slot,
                screen = request.screen,
                language = request.language ?: it.language,
                request = request,
                hideRead = request.hideRead ?: false
            )
        }
    }

    override suspend fun loadOlder() {
        actions += "loadOlder"
    }

    override suspend fun retry() {
        actions += "retry"
    }

    override suspend fun keepLooking() {
        actions += "keepLooking"
    }

    override suspend fun releaseHeld() {
        actions += "releaseHeld"
        releaseHeldCount += 1
    }

    override suspend fun syncArrivals() {
        actions += "syncArrivals"
        syncArrivalsCount += 1
        onSyncArrivals?.invoke()
    }

    override suspend fun pullRefresh() {
        actions += "pullRefresh"
        pullRefreshCount += 1
    }

    override suspend fun showSaved() {
        actions += "showSaved"
    }

    override suspend fun onScroll(scroll: FeedScroll) {
        actions += "onScroll"
        scrolls += scroll
    }

    override suspend fun onNetworkChanged(network: NetworkState) {
        actions += "network:$network"
        networkChanges += network
        state.update {
            val footer = when {
                network != NetworkState.READY -> FooterState.Blocked(network)
                it.footer is FooterState.Blocked -> FooterState.None
                else -> it.footer
            }
            it.copy(
                network = network,
                blocked = network != NetworkState.READY,
                footer = footer,
                footerAction = footerActionFor(footer),
                canShowSaved = network != NetworkState.READY || it.savedMode
            )
        }
    }

    override suspend fun onPause() {
        actions += "onPause"
    }

    override suspend fun onResume() {
        actions += "onResume"
    }

    override suspend fun close() {
        closed = true
        actions += "close"
    }

    override suspend fun positionOf(articleId: String): Int? {
        positionCalls += articleId
        return positionResult
    }
}

internal class FakeFeedGateway(private val network: FakeFeedNetwork? = null) : FeedGateway {
    val opens = mutableListOf<FeedRequest>()
    val handles = mutableListOf<FakeFeedHandle>()
    var openGate: CompletableDeferred<Unit>? = null
    var handleFactory: ((FeedRequest) -> FakeFeedHandle)? = null

    override suspend fun open(request: FeedRequest): FeedScreenHandle {
        opens += request
        val gate = openGate
        if (gate != null) {
            openGate = null
            gate.await()
        }
        val created = handleFactory?.invoke(request) ?: FakeFeedHandle(
            request = request,
            initialNetwork = network?.state?.value ?: NetworkState.READY
        )
        handles += created
        return created
    }
}

internal fun homeFeedRequest(
    language: String? = "en",
    selectedSources: Set<String>? = null,
    hideRead: Boolean? = false,
    restoreArticleId: String? = null
): FeedRequest = FeedRequest(
    slot = FeedRequest.DEFAULT_SLOT,
    screen = FeedScreen.HOME,
    language = language,
    selectedSources = selectedSources,
    hideRead = hideRead,
    restoreArticleId = restoreArticleId
)

internal fun sourceFeedRequest(
    sourceId: String,
    slot: String = "source:$sourceId:test-token",
    language: String? = "en",
    hideRead: Boolean? = false,
    restoreArticleId: String? = null
): FeedRequest = FeedRequest(
    slot = slot,
    screen = FeedScreen.SOURCE,
    language = language,
    sourceId = sourceId,
    hideRead = hideRead,
    restoreArticleId = restoreArticleId
)

/** The publishers the feed tests choose from. */
internal class FakeSourceCatalog(
    sources: List<LibrarySource> = listOf(
        LibrarySource("ada", "Ada", setOf("si")),
        LibrarySource("aljazeera", "Al Jazeera", setOf("en")),
        LibrarySource("bbc", "BBC", setOf("en", "si", "ta")),
        LibrarySource("derana", "Derana", setOf("en", "si", "ta"))
    )
) : SourceCatalog {
    private val sources = MutableStateFlow(sources)

    override fun observeSources(): Flow<List<LibrarySource>> = sources

    override suspend fun refresh() = Unit
}

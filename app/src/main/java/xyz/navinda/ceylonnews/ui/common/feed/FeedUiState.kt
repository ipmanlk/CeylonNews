package xyz.navinda.ceylonnews.ui.common.feed

import xyz.navinda.ceylonnews.data.feed.FeedFooterAction
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedState
import xyz.navinda.ceylonnews.data.feed.RefreshProgress
import xyz.navinda.ceylonnews.data.feed.footerActionFor
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.SessionView

/** The first page's load state before the screen can decide what to draw. */
enum class FeedFirstLoad {
    WAITING,
    READY,
    EMPTY
}

/** The small state a feed screen renders around its paging list. */
data class FeedUiState(
    val slot: String = "",
    val screen: FeedScreen = FeedScreen.HOME,
    val language: String = "",
    val footer: FooterState = FooterState.None,
    val footerAction: FeedFooterAction = FeedFooterAction.NONE,
    val newStoriesCount: Int = 0,
    val heldCount: Int = 0,
    val heldLimitReached: Boolean = false,
    val savedMode: Boolean = false,
    val refreshing: Boolean = false,
    val refreshFailed: Boolean = false,
    /** The last refresh brought nothing, so an empty screen can say why and offer a retry. */
    val loadFailed: Boolean = false,
    val syncing: Boolean = false,
    val progress: RefreshProgress? = null,
    val progressFraction: Float = 0f,
    val dividerPosition: Int? = null,
    val restorePosition: Int = 0,
    val restoreStoryId: String? = null,
    val firstLoad: FeedFirstLoad = FeedFirstLoad.WAITING,
    val totalVisible: Int = 0,
    val loadedCount: Int = 0,
    /** Bumped each time the reader asks for held stories to be released. */
    val releaseTick: Int = 0,
    val atTop: Boolean = true,
    val blocked: Boolean = false,
    val network: NetworkState = NetworkState.READY,
    val canShowSaved: Boolean = true,
    val displayIds: Set<String> = emptySet(),
    val hideRead: Boolean = false,
    val session: SessionView? = null,
    val closed: Boolean = false
)

/** What the controller itself is doing, beside the handle's state. */
internal data class LocalFeedState(
    val refreshing: Boolean = false,
    val refreshFailed: Boolean = false,
    val loadFailed: Boolean = false,
    val syncing: Boolean = false,
    val progress: RefreshProgress? = null,
    val network: NetworkState = NetworkState.READY,
    val pagingSeen: Boolean = false,
    val closed: Boolean = false
)

/** Folds the handle's state, this screen's own work and the connection into one state. */
internal fun feedUiState(
    handle: FeedState?,
    localState: LocalFeedState,
    networkNow: NetworkState,
    request: FeedRequest?,
    releasedTick: Int = 0
): FeedUiState {
    val footer = when {
        handle != null -> handle.footer
        networkNow != NetworkState.READY -> FooterState.Blocked(networkNow)
        else -> FooterState.None
    }
    val firstLoad = when {
        handle == null -> FeedFirstLoad.WAITING

        handle.loadedCount > 0 -> FeedFirstLoad.READY

        localState.pagingSeen && handle.totalVisible == 0 &&
            !localState.syncing && !localState.refreshing ->
            FeedFirstLoad.EMPTY

        else -> FeedFirstLoad.WAITING
    }
    val progress = localState.progress
    val fraction = when {
        progress == null -> 0f
        progress.total > 0 -> (progress.done.toFloat() / progress.total).coerceIn(0f, 1f)
        progress.finished -> 1f
        else -> 0f
    }
    return FeedUiState(
        slot = handle?.slot ?: request?.slot ?: "",
        screen = handle?.screen ?: request?.screen ?: FeedScreen.HOME,
        language = handle?.language ?: request?.language ?: "",
        footer = footer,
        footerAction = footerActionFor(footer),
        newStoriesCount = handle?.newStoriesCount ?: 0,
        heldCount = handle?.heldCount ?: 0,
        heldLimitReached = handle?.heldLimitReached ?: false,
        savedMode = handle?.savedMode ?: false,
        refreshing = localState.refreshing,
        refreshFailed = localState.refreshFailed,
        loadFailed = localState.loadFailed,
        syncing = localState.syncing,
        progress = progress,
        progressFraction = fraction,
        dividerPosition = handle?.dividerPosition,
        restorePosition = handle?.restorePosition ?: 0,
        restoreStoryId = handle?.restoreStoryId,
        firstLoad = firstLoad,
        totalVisible = handle?.totalVisible ?: 0,
        loadedCount = handle?.loadedCount ?: 0,
        releaseTick = releasedTick,
        atTop = handle?.atTop ?: true,
        blocked = (handle?.blocked ?: false) || networkNow != NetworkState.READY,
        network = networkNow,
        canShowSaved = networkNow != NetworkState.READY ||
            (handle?.canShowSaved ?: false) ||
            (handle?.savedMode ?: false),
        displayIds = handle?.displayIds ?: emptySet(),
        hideRead = handle?.hideRead ?: false,
        session = handle?.session,
        closed = localState.closed || (handle?.closed ?: false)
    )
}

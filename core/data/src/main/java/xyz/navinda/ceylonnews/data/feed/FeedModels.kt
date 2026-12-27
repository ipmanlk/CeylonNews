package xyz.navinda.ceylonnews.data.feed

import java.time.Instant
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.SessionView

/** One request to open or replace a feed screen session. */
data class FeedRequest(
    val slot: String,
    val screen: FeedScreen,
    val language: String? = null,
    val sourceId: String? = null,
    val selectedSources: Set<String>? = null,
    val hideRead: Boolean? = null,
    val restoreArticleId: String? = null,
    val restoreAnchor: FeedAnchor? = null
) {
    companion object {
        const val DEFAULT_SLOT = "home"
    }
}

/** A story the reader saw, kept so a restored screen can find its place again. */
data class FeedAnchor(val articleId: String?, val sortAt: Instant, val rowId: Long? = null)

/** The part of the scrolling list that drives position restore and loading older stories. */
data class FeedScroll(
    val firstVisibleId: String? = null,
    val lastVisibleId: String? = null,
    val firstVisibleIndex: Int = 0,
    val lastVisibleIndex: Int = 0,
    val totalCount: Int = 0,
    val atTop: Boolean = true,
    val visibleArticleIds: List<String> = emptyList(),
    val firstVisibleSortAt: Instant? = null,
    val firstVisibleRowId: Long? = null,
    val lastVisibleSortAt: Instant? = null
)

/** The one action a footer state asks the screen to offer. */
enum class FeedFooterAction {
    NONE,
    RETRY,
    REFRESH,
    KEEP_LOOKING
}

/** The footer action that belongs to a footer state. */
fun footerActionFor(footer: FooterState): FeedFooterAction = when (footer) {
    is FooterState.SomeSetAside, is FooterState.Failed -> FeedFooterAction.RETRY
    FooterState.BackOnline -> FeedFooterAction.REFRESH
    FooterState.NothingUnread -> FeedFooterAction.KEEP_LOOKING
    else -> FeedFooterAction.NONE
}

/** Plain state a feed screen renders and acts on. */
data class FeedState(
    val slot: String,
    val sessionId: String = "",
    val screen: FeedScreen,
    val language: String,
    val session: SessionView,
    val request: FeedRequest,
    val displayIds: Set<String> = emptySet(),
    val hideRead: Boolean = false,
    val footer: FooterState = FooterState.None,
    val footerAction: FeedFooterAction = FeedFooterAction.NONE,
    val newStoriesCount: Int = 0,
    val heldCount: Int = 0,
    val heldLimitReached: Boolean = false,
    val savedMode: Boolean = false,
    val dividerPosition: Int? = null,
    val restorePosition: Int = 0,
    val restoreStoryId: String? = null,
    val deepestSeenAt: Instant? = null,
    val anchor: FeedAnchor? = null,
    val totalVisible: Int = 0,
    val loadedCount: Int = 0,
    val atTop: Boolean = true,
    val closed: Boolean = false,
    val canShowSaved: Boolean = true,
    val blocked: Boolean = false,
    val network: NetworkState = NetworkState.READY
)

package xyz.navinda.ceylonnews.ui.common.feed

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.data.feed.FeedHandle
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedSessions
import xyz.navinda.ceylonnews.data.feed.RefreshRequest
import xyz.navinda.ceylonnews.data.feed.RefreshService

/**
 * Screen-facing owner for feed sessions and refreshes. A slot has one handle;
 * Home and source screens use distinct slots while sharing the session service.
 */
class FeedController(
    private val sessions: FeedSessions,
    private val refreshService: RefreshService
) {
    private val mutex = Mutex()
    private val handles = mutableMapOf<String, FeedHandle>()

    suspend fun open(request: FeedRequest): FeedHandle = mutex.withLock {
        val handle = sessions.open(request)
        handles[request.slot] = handle
        handle
    }

    /**
     * Pull refresh first updates the selected pipelines, then starts a new
     * session. Background refreshes are instead captured as held arrivals.
     */
    suspend fun pullRefresh(handle: FeedHandle, request: RefreshRequest) {
        refreshService.refresh(request)
        handle.pullRefresh()
    }

    suspend fun refreshInBackground(handle: FeedHandle, request: RefreshRequest) {
        refreshService.refresh(request)
        handle.syncArrivals()
    }

    suspend fun close(handle: FeedHandle) {
        mutex.withLock {
            if (handles[handle.slot] === handle) handles.remove(handle.slot)
        }
        handle.close()
    }
}

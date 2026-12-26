package xyz.navinda.ceylonnews.platform.browser

import kotlinx.coroutines.CancellableContinuation
import xyz.navinda.ceylonnews.ingest.discovery.BrowserRenderRequest
import xyz.navinda.ceylonnews.ingest.net.policy.ResourcePolicy

internal data class PendingRender(
    val request: BrowserRenderRequest,
    val policy: ResourcePolicy,
    val continuation: CancellableContinuation<String>,
    val startedAt: Long,
    var pageFinishedAt: Long? = null,
    var settling: Boolean = false,
    var recorded: Boolean = false,
    var timeout: Runnable? = null,
    val reloadTracker: MainFrameReloadTracker = MainFrameReloadTracker()
)

package xyz.navinda.ceylonnews.platform.browser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.engine.RenderRequest
import xyz.navinda.ceylonnews.ingest.engine.RenderResult

/**
 * Passes a page on only while an Activity shows the browser. Otherwise the request is
 * refused at once and never queues behind a screen that is not there.
 */
internal class ForegroundPageRenderer(
    private val next: PageRenderer,
    private val foreground: () -> Boolean,
    private val prepare: suspend () -> Unit = {}
) : PageRenderer {
    override suspend fun render(request: RenderRequest): RenderResult {
        val shown = withContext(Dispatchers.Main.immediate) { foreground() }
        if (!shown) {
            return RenderResult.Failed(FailureKind.NEEDS_FOREGROUND, detail = "needs_foreground")
        }
        prepare()
        return next.render(request)
    }
}

/** Runs [onChange] only when the offered value is a different object from the last one. */
internal class ChangeTracker<T : Any>(private val onChange: (T) -> Unit) {
    private val lock = Any()
    private var last: T? = null

    fun offer(value: T) = synchronized(lock) {
        if (value === last) return@synchronized
        last = value
        onChange(value)
    }
}

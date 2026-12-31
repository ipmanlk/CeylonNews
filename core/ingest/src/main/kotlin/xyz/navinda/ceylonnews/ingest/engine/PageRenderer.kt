package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant
import xyz.navinda.ceylonnews.ingest.recipe.Browser

/**
 * Renders a page that only works in a real browser. The app implementation keeps the
 * browser offscreen, applies the resource policy and stops when the app backgrounds.
 */
interface PageRenderer {
    suspend fun render(request: RenderRequest): RenderResult
}

data class RenderRequest(
    val url: String,
    val browser: Browser,
    val lane: Lane = Lane.TAP,
    val sourceId: String = ""
)

sealed interface RenderResult {
    data class Data(val text: String, val finalUrl: String? = null) : RenderResult

    data class Failed(
        val kind: FailureKind,
        val retryAt: Instant? = null,
        val detail: String? = null
    ) : RenderResult
}

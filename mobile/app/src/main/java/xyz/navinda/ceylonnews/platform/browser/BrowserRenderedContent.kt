package xyz.navinda.ceylonnews.platform.browser

import java.nio.charset.StandardCharsets
import org.json.JSONObject
import org.json.JSONTokener
import xyz.navinda.ceylonnews.ingest.discovery.BrowserRenderRequest
import xyz.navinda.ceylonnews.ingest.discovery.IngestFailure
import xyz.navinda.ceylonnews.ingest.discovery.IngestFailureKind
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestException

internal sealed interface BrowserRenderedContent {
    data class Content(val html: String) : BrowserRenderedContent

    data class Failure(val error: Exception) : BrowserRenderedContent
}

internal fun renderedBrowserContent(
    encoded: String?,
    request: BrowserRenderRequest
): BrowserRenderedContent {
    val payload = runCatching { JSONObject(decodeJavascriptString(encoded)) }.getOrNull()
    val title = payload?.optString("title").orEmpty()
    val text = payload?.optString("text").orEmpty()
    val html = payload?.optString("html").orEmpty()
    val content = BrowserJavascript.renderedContent(request.mode, text, html)
    return when {
        BrowserJavascript.isChallenge(title, text, html) ->
            BrowserRenderedContent.Failure(blockedFailure(request.url, "challenge"))

        content.isBlank() ->
            BrowserRenderedContent.Failure(browserFailure(request.url, "empty_document"))

        content.toByteArray(StandardCharsets.UTF_8).size > MAX_RENDER_BYTES ->
            BrowserRenderedContent.Failure(
                SourceIngestException(
                    IngestFailure(IngestFailureKind.TooLarge, request.url)
                )
            )

        else -> BrowserRenderedContent.Content(content)
    }
}

private fun decodeJavascriptString(encoded: String?): String {
    if (encoded.isNullOrBlank() || encoded == "null") return ""
    return runCatching { JSONTokener(encoded).nextValue() as? String ?: "" }
        .getOrDefault("")
}

internal fun browserFailure(url: String, detail: String) = SourceIngestException(
    IngestFailure(IngestFailureKind.BrowserUnavailable, url, detail = detail)
)

internal fun blockedFailure(url: String, detail: String) = SourceIngestException(
    IngestFailure(IngestFailureKind.Blocked, url, detail = detail)
)

private const val MAX_RENDER_BYTES = 1536 * 1024

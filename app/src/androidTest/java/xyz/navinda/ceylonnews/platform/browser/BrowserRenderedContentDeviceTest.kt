package xyz.navinda.ceylonnews.platform.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import xyz.navinda.ceylonnews.ingest.discovery.BrowserRenderMode
import xyz.navinda.ceylonnews.ingest.discovery.BrowserRenderRequest
import xyz.navinda.ceylonnews.ingest.discovery.IngestFailureKind
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestException

@RunWith(AndroidJUnit4::class)
class BrowserRenderedContentDeviceTest {
    @Test
    fun domModeReturnsHtmlFromEvaluatorPayload() {
        val result = renderedBrowserContent(
            encodePayload(title = "News story", text = "Article text", html = "<p>Article</p>"),
            request()
        )

        assertEquals(BrowserRenderedContent.Content("<p>Article</p>"), result)
    }

    @Test
    fun rawBodyModeReturnsDocumentText() {
        val result = renderedBrowserContent(
            encodePayload(title = "Protected feed", text = "<item>Story</item>", html = ""),
            request(mode = BrowserRenderMode.RawBody)
        )

        assertEquals(BrowserRenderedContent.Content("<item>Story</item>"), result)
    }

    @Test
    fun sucuriChallengeBecomesBlockedFailure() {
        val result = renderedBrowserContent(
            encodePayload(
                title = "You are being redirected...",
                text = "Javascript is required.",
                html = "<script>sucuri_cloudproxy_js = '';</script>"
            ),
            request()
        )

        assertTrue(result is BrowserRenderedContent.Failure)
        val failure = (result as BrowserRenderedContent.Failure).error
        assertTrue(failure is SourceIngestException)
        assertEquals(IngestFailureKind.Blocked, (failure as SourceIngestException).failure.kind)
    }

    private fun encodePayload(title: String, text: String, html: String): String =
        JSONObject.quote(
            JSONObject()
                .put("title", title)
                .put("text", text)
                .put("html", html)
                .toString()
        )

    private fun request(mode: BrowserRenderMode = BrowserRenderMode.Dom) =
        BrowserRenderRequest(
            url = "https://news.lk/news/123",
            mode = mode,
            allowImages = false,
            allowScripts = emptyList(),
            allowXhr = emptyList(),
            siteHost = "news.lk",
            sourceId = "news-lk",
            language = "en"
        )
}

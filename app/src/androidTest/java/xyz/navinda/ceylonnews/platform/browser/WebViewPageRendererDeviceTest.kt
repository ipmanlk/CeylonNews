package xyz.navinda.ceylonnews.platform.browser

import android.graphics.Bitmap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.RenderRequest
import xyz.navinda.ceylonnews.ingest.engine.RenderResult
import xyz.navinda.ceylonnews.ingest.net.BotChecks
import xyz.navinda.ceylonnews.ingest.recipe.Browser
import xyz.navinda.ceylonnews.ingest.recipe.BrowserCapture
import xyz.navinda.ceylonnews.ingest.recipe.BundleTables

@RunWith(AndroidJUnit4::class)
class WebViewPageRendererDeviceTest {
    @Test
    fun waitsForSelectorAndScrollsAndDismissesBeforeCapturing() {
        val html = """
            <!doctype html>
            <html><head><title>Waiting page</title></head>
            <body>
              <div class="cookie-notice">Cookie notice</div>
              <div id="root">Loading</div>
              <script>
                setTimeout(() => {
                  const node = document.createElement('div');
                  node.id = 'ready';
                  node.textContent = 'Loaded story';
                  document.getElementById('root').appendChild(node);
                }, 200);
              </script>
            </body></html>
        """.trimIndent()
        withRenderer({ html }) { renderer ->
            val result = render(
                renderer,
                RenderRequest(
                    "https://news.lk/wait",
                    Browser(
                        waitFor = "#ready",
                        quietMs = 1500,
                        maxMs = 5000,
                        dismiss = listOf(".cookie-notice")
                    )
                )
            )
            assertTrue(result is RenderResult.Data)
            val text = (result as RenderResult.Data).text
            assertTrue(text.contains("id=\"ready\""))
            assertTrue(text.contains("Loaded story"))
            assertFalse(text.contains("Cookie notice"))
        }
    }

    @Test
    fun scrollAndPlainTextCaptureFollowTheRecipe() {
        val html = """
            <!doctype html>
            <html><head><title>Scrolling page</title></head>
            <body style="height: 3000px">
              <div id="content" style="margin-top: 2500px">Story text</div>
              <script>
                window.addEventListener('scroll', () => {
                  document.getElementById('content').setAttribute('data-scrolled', 'yes');
                });
              </script>
            </body></html>
        """.trimIndent()
        withRenderer({ html }) { renderer ->
            val dom = render(
                renderer,
                RenderRequest(
                    "https://news.lk/scroll",
                    Browser(waitFor = "#content", scroll = true, maxMs = 5000)
                )
            )
            assertTrue(dom is RenderResult.Data)
            assertTrue((dom as RenderResult.Data).text.contains("data-scrolled=\"yes\""))

            val text = render(
                renderer,
                RenderRequest(
                    "https://news.lk/scroll-text",
                    Browser(
                        waitFor = "#content",
                        capture = BrowserCapture.TEXT,
                        maxMs = 5000
                    )
                )
            )
            assertTrue(text is RenderResult.Data)
            val plain = (text as RenderResult.Data).text
            assertTrue(plain.contains("Story text"))
            assertFalse(plain.contains("<div"))
        }
    }

    @Test
    fun unwantedStylesAndScriptFilesLoadEmptyWhilePageScriptsRun() {
        val html = """
            <!doctype html>
            <html><head><title>Light page</title>
              <link rel="stylesheet" href="/site.css" onerror="this.dataset.failed = 'yes'">
              <script src="/site.js" onerror="this.dataset.failed = 'yes'"></script>
            </head><body>
              <script>
                const node = document.createElement('div');
                node.id = 'ready';
                document.body.appendChild(node);
              </script>
            </body></html>
        """.trimIndent()
        withRenderer({ html }) { renderer ->
            val result = render(
                renderer,
                RenderRequest(
                    "https://news.lk/light",
                    Browser(quietMs = 200, scripts = false, maxMs = 5000)
                )
            )
            assertTrue(result.toString(), result is RenderResult.Data)
            val text = (result as RenderResult.Data).text
            assertTrue(text.contains("id=\"ready\""))
            assertFalse(text.contains("data-failed"))
            val counts = renderer.browserCounts().associateBy { it.kind }
            assertEquals(1, counts.getValue("StyleSheet").placeholders)
            assertEquals(1, counts.getValue("Script").placeholders)
        }
    }

    @Test
    fun timeoutReturnsTypedFailureAndFreesTheQueue() {
        withRenderer({ url ->
            if (url.endsWith("/never")) {
                "<html><head><title>Never</title></head><body><p>Wait</p></body></html>"
            } else {
                "<html><head><title>Next</title></head><body><div id=\"ok\">Ready</div></body></html>"
            }
        }) { renderer ->
            val timedOut = render(
                renderer,
                RenderRequest(
                    "https://news.lk/never",
                    Browser(waitFor = "#missing", maxMs = 1000)
                )
            )
            assertTrue(timedOut is RenderResult.Failed)
            assertEquals(
                FailureKind.TIMEOUT,
                (timedOut as RenderResult.Failed).kind
            )

            val next = render(
                renderer,
                RenderRequest(
                    "https://news.lk/next",
                    Browser(waitFor = "#ok", maxMs = 5000)
                )
            )
            assertTrue(next is RenderResult.Data)
            assertTrue((next as RenderResult.Data).text.contains("Ready"))
        }
    }

    @Test
    fun callerCancellationDestroysThePageAndFreesTheQueue() {
        val started = CountDownLatch(1)
        withRenderer({ url ->
            if (url.endsWith("/slow")) {
                started.countDown()
                "<html><body><p>Slow</p></body></html>"
            } else {
                "<html><body><div id=\"ok\">Ready</div></body></html>"
            }
        }) { renderer ->
            runBlocking {
                withTimeout(10_000) {
                    val slow = async(Dispatchers.Default) {
                        renderer.render(
                            RenderRequest(
                                "https://news.lk/slow",
                                Browser(waitFor = "#missing", maxMs = 8000)
                            )
                        )
                    }
                    assertTrue(started.await(5, TimeUnit.SECONDS))
                    delay(150)
                    slow.cancelAndJoin()
                    assertTrue(slow.isCancelled)

                    val next = renderer.render(
                        RenderRequest(
                            "https://news.lk/next",
                            Browser(waitFor = "#ok", maxMs = 5000)
                        )
                    )
                    assertTrue(next is RenderResult.Data)
                }
            }
        }
    }

    @Test
    fun backgroundCancellationReturnsNeedsForegroundAndFreesTheQueue() {
        val started = CountDownLatch(1)
        withRenderer({ url ->
            if (url.endsWith("/background")) started.countDown()
            if (url.endsWith("/next")) {
                "<html><body><div id=\"ok\">Ready</div></body></html>"
            } else {
                "<html><body><p>${url.substringAfterLast('/')}</p></body></html>"
            }
        }) { renderer ->
            runBlocking {
                withTimeout(10_000) {
                    val background = async(Dispatchers.Default) {
                        renderer.render(
                            RenderRequest(
                                "https://news.lk/background",
                                Browser(waitFor = "#missing", maxMs = 8000)
                            )
                        )
                    }
                    assertTrue(started.await(5, TimeUnit.SECONDS))
                    delay(100)
                    runOnMain { renderer.cancelForBackground() }
                    val backgroundResult = background.await()
                    assertTrue(backgroundResult is RenderResult.Failed)
                    assertEquals(
                        FailureKind.NEEDS_FOREGROUND,
                        (backgroundResult as RenderResult.Failed).kind
                    )

                    val next = renderer.render(
                        RenderRequest(
                            "https://news.lk/next",
                            Browser(waitFor = "#ok", maxMs = 5000)
                        )
                    )
                    assertTrue(next is RenderResult.Data)
                }
            }
        }
    }

    @Test
    fun botCheckMarkersComeFromBundleTables() {
        val tables = mapOf(
            BundleTables.BOT_CHECKS to Json.parseToJsonElement(
                """
                    {
                      "title": ["(?i)^just a moment\\.*$"],
                      "text": ["(?i)verify you are human"],
                      "script": ["(?i)_cf_chl_opt"]
                    }
                """.trimIndent()
            )
        )
        val html = """
            <!doctype html>
            <html><head><title>Just a moment...</title></head>
            <body>
              <p>Verify you are human</p>
              <script>window._cf_chl_opt = {};</script>
            </body></html>
        """.trimIndent()
        withRenderer({ html }, tables) { renderer ->
            val result = render(
                renderer,
                RenderRequest("https://news.lk/challenge", Browser(maxMs = 5000))
            )
            assertTrue(result is RenderResult.Failed)
            val failed = result as RenderResult.Failed
            assertEquals(FailureKind.BOT_CHECK, failed.kind)
            assertEquals("bot_check", failed.detail)
        }
    }

    @Test
    fun selectorValuesCannotBreakOutOfThePageScript() {
        val waitSelector = "x\") || true || document.querySelector(\"x"
        val dismissSelectors = listOf(
            ".ad\",\"#secret",
            "x\"); document.getElementById('secret').textContent='PWNED'; //"
        )
        val html = """
            <!doctype html>
            <html><head><title>Selector page</title></head>
            <body>
              <div class="ad" id="ad-marker">AD</div>
              <div id="secret">SECRET</div>
            </body></html>
        """.trimIndent()
        withRenderer({ html }) { renderer ->
            val breakout = render(
                renderer,
                RenderRequest(
                    "https://news.lk/breakout",
                    Browser(waitFor = waitSelector, maxMs = 1000)
                )
            )
            assertTrue(breakout is RenderResult.Failed)
            assertEquals(
                FailureKind.TIMEOUT,
                (breakout as RenderResult.Failed).kind
            )

            val dismiss = render(
                renderer,
                RenderRequest(
                    "https://news.lk/dismiss",
                    Browser(
                        waitFor = "#secret",
                        dismiss = dismissSelectors,
                        maxMs = 5000
                    )
                )
            )
            assertTrue(dismiss is RenderResult.Data)
            val text = (dismiss as RenderResult.Data).text
            assertTrue(text.contains("AD"))
            assertTrue(text.contains("SECRET"))
            assertFalse(text.contains("PWNED"))
        }
    }

    @Test
    fun blockedAddressesAndMissingForegroundAreTypedFailures() {
        val renderer = WebViewPageRenderer(
            BotChecks(),
            emptySet(),
            PageLoader { _, _ -> },
            { WebView.getCurrentWebViewPackage()?.versionName }
        )
        listOf(
            "file:///tmp/page.html",
            "content://com.example/page",
            "intent://news.lk/#Intent;scheme=https;end",
            "news-app://open"
        ).forEach { address ->
            val result = render(renderer, RenderRequest(address, Browser()))
            assertTrue(result is RenderResult.Failed)
            assertEquals(
                FailureKind.OTHER_DOMAIN,
                (result as RenderResult.Failed).kind
            )
        }

        val withoutHost = render(
            renderer,
            RenderRequest("https://news.lk/story", Browser())
        )
        assertTrue(withoutHost is RenderResult.Failed)
        assertEquals(
            FailureKind.NEEDS_FOREGROUND,
            (withoutHost as RenderResult.Failed).kind
        )
    }

    @Test
    fun oversizedOutputReturnsTooLarge() {
        val filler = "a".repeat(RenderPayloads.MAX_OUTPUT_BYTES + 100)
        val html = "<!doctype html><html><body><div id=\"big\">$filler</div></body></html>"
        withRenderer({ html }) { renderer ->
            val result = render(
                renderer,
                RenderRequest(
                    "https://news.lk/large",
                    Browser(waitFor = "#big", maxMs = 10_000)
                )
            )
            assertTrue(result is RenderResult.Failed)
            assertEquals(
                FailureKind.TOO_LARGE,
                (result as RenderResult.Failed).kind
            )
        }
    }

    @Test
    fun cookiesAndStorageAreClearedBetweenPublishers() {
        val pages = mapOf(
            "https://news.lk/seed" to """
                <!doctype html>
                <html><body>
                  <div id="state">seed</div>
                  <script>
                    try {
                      document.cookie = 'cn_isolation=one; path=/';
                      localStorage.setItem('cn_isolation', 'present');
                      const storage = localStorage.getItem('cn_isolation');
                      document.getElementById('state').textContent =
                        'cookie:' + document.cookie + ';storage:' + storage;
                    } catch (error) {
                      document.getElementById('state').textContent = 'error:' + error;
                    }
                  </script>
                </body></html>
            """.trimIndent(),
            "https://example.com/other" to """
                <!doctype html>
                <html><body><div id="state">other publisher</div></body></html>
            """.trimIndent(),
            "https://news.lk/read" to """
                <!doctype html>
                <html><body>
                  <div id="state">read</div>
                  <script>
                    try {
                      const storage = localStorage.getItem('cn_isolation');
                      document.getElementById('state').textContent =
                        'cookie:' + document.cookie + ';storage:' + storage;
                    } catch (error) {
                      document.getElementById('state').textContent = 'error:' + error;
                    }
                  </script>
                </body></html>
            """.trimIndent()
        )
        withRenderer({ url -> pages.getValue(url) }) { renderer ->
            val seed = render(
                renderer,
                RenderRequest(
                    "https://news.lk/seed",
                    Browser(waitFor = "#state", maxMs = 5000)
                )
            )
            assertTrue(seed is RenderResult.Data)
            val seedText = (seed as RenderResult.Data).text
            assertTrue(seedText.contains("cookie:cn_isolation=one"))
            assertTrue(seedText.contains("storage:present"))

            val other = render(
                renderer,
                RenderRequest(
                    "https://example.com/other",
                    Browser(waitFor = "#state", maxMs = 5000)
                )
            )
            assertTrue(other is RenderResult.Data)

            val read = render(
                renderer,
                RenderRequest(
                    "https://news.lk/read",
                    Browser(waitFor = "#state", maxMs = 5000)
                )
            )
            assertTrue(read is RenderResult.Data)
            val readText = (read as RenderResult.Data).text
            assertFalse(readText.contains("cn_isolation=one"))
            assertFalse(readText.contains("storage:present"))
        }
    }

    @Test
    fun tapWaitsForTheActivePageAndStartsBeforeWaitingRefreshWork() {
        val loaded = Collections.synchronizedList(mutableListOf<String>())
        val activeStarted = CountDownLatch(1)
        val refreshOne = "https://news.lk/refresh-one"
        val tap = "https://news.lk/tap"
        val refreshTwo = "https://news.lk/refresh-two"
        val pages = mapOf(
            refreshOne to """
                <!doctype html><html><body><div id="started">Refresh</div>
                <script>
                  setTimeout(() => {
                    const node = document.createElement('div');
                    node.id = 'done';
                    document.body.appendChild(node);
                  }, 300);
                </script></body></html>
            """.trimIndent(),
            tap to "<!doctype html><html><body><div id=\"ready\">Tap</div></body></html>",
            refreshTwo to
                "<!doctype html><html><body><div id=\"ready\">Refresh two</div></body></html>"
        )
        withRenderer({ url ->
            loaded += url
            if (url == refreshOne) activeStarted.countDown()
            pages.getValue(url)
        }) { renderer ->
            runBlocking {
                withTimeout(15_000) {
                    val first = async(Dispatchers.Default) {
                        renderer.render(
                            RenderRequest(
                                refreshOne,
                                Browser(waitFor = "#done", maxMs = 5000),
                                Lane.REFRESH
                            )
                        )
                    }
                    assertTrue(activeStarted.await(5, TimeUnit.SECONDS))
                    val second = async(Dispatchers.Default) {
                        renderer.render(
                            RenderRequest(
                                tap,
                                Browser(waitFor = "#ready", maxMs = 5000),
                                Lane.TAP
                            )
                        )
                    }
                    val third = async(Dispatchers.Default) {
                        renderer.render(
                            RenderRequest(
                                refreshTwo,
                                Browser(waitFor = "#ready", maxMs = 5000),
                                Lane.REFRESH
                            )
                        )
                    }
                    val results = awaitAll(first, second, third)
                    assertTrue(results.all { it is RenderResult.Data })
                    assertEquals(listOf(refreshOne, tap, refreshTwo), loaded)
                }
            }
        }
    }

    private fun withRenderer(
        page: (String) -> String,
        tables: Map<String, JsonElement> = emptyMap(),
        block: (WebViewPageRenderer) -> Unit
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val containerRef = arrayOfNulls<FrameLayout>(1)
        val renderer = WebViewPageRenderer(
            BotChecks(),
            emptySet(),
            PageLoader { view: WebView, url: String ->
                view.webViewClient = ServedPages(view.webViewClient, page)
                view.loadUrl(url)
            },
            { WebView.getCurrentWebViewPackage()?.versionName }
        )
        renderer.updateTables(tables)
        runOnMain {
            val container = FrameLayout(context)
            containerRef[0] = container
            renderer.attachForTest(context, container)
        }
        val container = requireNotNull(containerRef[0])
        try {
            block(renderer)
        } finally {
            runOnMain { renderer.detach(container) }
        }
    }

    private fun render(renderer: WebViewPageRenderer, request: RenderRequest): RenderResult =
        runBlocking {
            withTimeout(15_000) { renderer.render(request) }
        }

    private fun runOnMain(block: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    }
}

/**
 * Answers each page address from the test and hands everything else to the renderer's
 * own client, so a page loads the way a publisher's does without any network.
 */
private class ServedPages(
    private val renderer: WebViewClient,
    private val page: (String) -> String
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        renderer.shouldOverrideUrlLoading(view, request)

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest
    ): WebResourceResponse? {
        val answer = renderer.shouldInterceptRequest(view, request)
        if (answer != null || !request.isForMainFrame) return answer
        val body = page(request.url.toString()).toByteArray()
        return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(body))
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) =
        renderer.onPageStarted(view, url, favicon)

    override fun onPageFinished(view: WebView, url: String) = renderer.onPageFinished(view, url)

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError
    ) = renderer.onReceivedError(view, request, error)

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean =
        renderer.onRenderProcessGone(view, detail)
}

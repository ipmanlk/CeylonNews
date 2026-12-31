package xyz.navinda.ceylonnews.platform.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import xyz.navinda.ceylonnews.data.diagnostics.BrowserRenderCount
import xyz.navinda.ceylonnews.data.diagnostics.BrowserRequestCount
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.engine.RenderRequest
import xyz.navinda.ceylonnews.ingest.engine.RenderResult
import xyz.navinda.ceylonnews.ingest.net.BotChecks
import xyz.navinda.ceylonnews.ingest.net.policy.AdHostList
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDecision
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDiagnostics
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDiagnosticsSnapshot
import xyz.navinda.ceylonnews.ingest.net.policy.ResourcePolicy
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceRequest
import xyz.navinda.ceylonnews.ingest.recipe.BrowserCapture

internal fun interface PageLoader {
    fun load(view: WebView, url: String)
}

private val defaultPageLoader = PageLoader { view, url -> view.loadUrl(url) }

/** The support report rows for the resource counts a renderer has kept. */
internal fun ResourceDiagnosticsSnapshot.browserRequestCounts(): List<BrowserRequestCount> =
    resources.map { count ->
        BrowserRequestCount(
            sourceId = count.sourceId,
            language = count.language,
            kind = count.type.name,
            allowed = count.allowed.toInt(),
            blocked = count.blocked.toInt(),
            placeholders = count.placeholders.toInt()
        )
    }

/** The support report rows for the page renders a renderer has finished. */
internal fun ResourceDiagnosticsSnapshot.browserRenderCounts(): List<BrowserRenderCount> =
    renders.map { count ->
        BrowserRenderCount(
            sourceId = count.sourceId,
            language = count.language,
            renders = count.count,
            failures = count.failures,
            elapsedMillis = count.elapsedMillis
        )
    }

private fun installedWebViewVersion(): String? =
    WebView.getCurrentWebViewPackage()?.versionName

/**
 * Renders one recipe page at a time in an offscreen view attached to the visible
 * Activity. Waiting requests are ordered by lane and the active page runs to its
 * own completion or limit.
 */
class WebViewPageRenderer internal constructor(
    initialBotChecks: BotChecks,
    initialAdHosts: Set<String>,
    private val pageLoader: PageLoader,
    private val webViewVersion: () -> String?
) : PageRenderer {
    constructor() : this(BotChecks(), emptySet(), defaultPageLoader, ::installedWebViewVersion)

    private val handler = Handler(Looper.getMainLooper())
    private val queue = RenderQueue<RenderOperation>()
    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_STOP) cancelForBackground()
    }

    @Volatile private var botChecks = initialBotChecks

    @Volatile private var extraAdHosts = initialAdHosts

    @Volatile private var interceptState: InterceptState? = null

    @Volatile private var resourceCounts = ResourceDiagnostics()

    private var context: Context? = null
    private var lifecycle: Lifecycle? = null
    private var container: FrameLayout? = null
    private var pageView: WebView? = null
    private var storageOwner: BrowserStorageOwner? = null

    /** Replaces the bundle-driven bot-check markers and extra blocked hosts. */
    fun updateTables(tables: Map<String, JsonElement>) {
        botChecks = BotChecks.fromTables(tables)
        extraAdHosts = AdHostList.fromTables(tables)
    }

    /** Request counts by resource type since the last [clearCounts]; no addresses are kept. */
    fun browserCounts(): List<BrowserRequestCount> =
        resourceCounts.snapshot().browserRequestCounts()

    /** Render totals, failures and time per source since the last [clearCounts]. */
    fun renderCounts(): List<BrowserRenderCount> =
        resourceCounts.snapshot().browserRenderCounts()

    fun clearCounts() {
        resourceCounts = ResourceDiagnostics()
    }

    fun attach(activity: Activity, container: FrameLayout) {
        onMain {
            if (this.container === container && this.context === activity) return@onMain
            cancelAll("activity_stopped")
            removeLifecycleObserver()
            this.context = activity
            this.container = container
            val owner = activity as? LifecycleOwner
            this.lifecycle = owner?.lifecycle
            owner?.lifecycle?.addObserver(lifecycleObserver)
        }
    }

    internal fun attachForTest(context: Context, container: FrameLayout) {
        onMain {
            if (this.container === container && this.context === context) return@onMain
            cancelAll("activity_stopped")
            removeLifecycleObserver()
            this.context = context
            this.container = container
        }
    }

    fun detach(container: FrameLayout) {
        onMain {
            if (this.container !== container) return@onMain
            cancelAll("activity_stopped")
            removeLifecycleObserver()
            lifecycle = null
            context = null
            this.container = null
            interceptState = null
            destroyView()
        }
    }

    fun cancelForBackground() {
        onMain { cancelAll("activity_background") }
    }

    /** Every finished render is counted once, success or failure, with the time it took. */
    override suspend fun render(request: RenderRequest): RenderResult {
        val started = SystemClock.elapsedRealtime()
        val result = renderPage(request)
        resourceCounts.recordRender(
            sourceId = request.sourceId,
            language = "",
            elapsedMillis = SystemClock.elapsedRealtime() - started,
            succeeded = result is RenderResult.Data
        )
        return result
    }

    private suspend fun renderPage(request: RenderRequest): RenderResult {
        if (!isAllowedPageAddress(request.url)) {
            return RenderResult.Failed(FailureKind.OTHER_DOMAIN, detail = "unsupported_address")
        }
        return withContext(Dispatchers.Main.immediate) {
            if (!foreground()) {
                return@withContext RenderResult.Failed(
                    FailureKind.NEEDS_FOREGROUND,
                    detail = "needs_foreground"
                )
            }
            suspendCancellableCoroutine<RenderResult> { continuation ->
                val operation = RenderOperation(request, continuation)
                val entry = queue.add(request.lane, operation)
                operation.entry = entry
                continuation.invokeOnCancellation {
                    handler.post { cancelEntry(entry) }
                }
                if (queue.active() == null) startNext()
            }
        }
    }

    private fun cancelEntry(entry: RenderQueue.Entry<RenderOperation>) {
        val operation = entry.value
        if (operation.done) return
        if (queue.active() === entry) {
            operation.done = true
            clearOperationCallbacks(operation)
            queue.finish(entry)
            interceptState = null
            destroyView()
            startNext()
        } else {
            operation.done = true
            queue.remove(entry)
        }
    }

    private fun cancelAll(detail: String) {
        val active = queue.active()
        val waiting = queue.takeWaiting().map { it.value }
        if (active != null) {
            complete(
                active.value,
                RenderResult.Failed(FailureKind.NEEDS_FOREGROUND, detail = detail)
            )
        }
        waiting.forEach { operation ->
            complete(
                operation,
                RenderResult.Failed(FailureKind.NEEDS_FOREGROUND, detail = detail)
            )
        }
    }

    private fun startNext() {
        if (queue.active() != null) return
        val entry = queue.next() ?: return
        val operation = entry.value
        if (!foreground()) {
            complete(
                operation,
                RenderResult.Failed(FailureKind.NEEDS_FOREGROUND, detail = "needs_foreground")
            )
            return
        }
        val counts = resourceCounts
        val policy = renderResourcePolicy(
            operation.request.url,
            operation.request.browser,
            extraAdHosts
        ) { type, decision ->
            counts.recordResource(operation.request.sourceId, "", type, decision)
        }
        if (policy == null) {
            complete(
                operation,
                RenderResult.Failed(FailureKind.OTHER_DOMAIN, detail = "address_not_allowed")
            )
            return
        }
        operation.policy = policy
        val host = renderPublisherHost(operation.request.url)
        if (host != storageOwner()?.host) clearStorageThen(entry) else loadOperation(entry)
    }

    private fun storageOwner(): BrowserStorageOwner? =
        storageOwner ?: context?.let(::BrowserStorageOwner)?.also { storageOwner = it }

    private fun clearStorageThen(entry: RenderQueue.Entry<RenderOperation>) {
        val operation = entry.value
        var done = false
        var fallback: Runnable? = null
        fun proceed() {
            if (done) return
            done = true
            fallback?.let(handler::removeCallbacks)
            if (queue.active() !== entry || operation.done) return
            handler.postDelayed({
                if (queue.active() === entry && !operation.done) loadOperation(entry)
            }, CLEAR_SETTLE_MILLIS)
        }
        val timeoutFallback = Runnable { proceed() }
        fallback = timeoutFallback
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies { _ -> handler.post { proceed() } }
        handler.postDelayed(timeoutFallback, CLEAR_TIMEOUT_MILLIS)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun loadOperation(entry: RenderQueue.Entry<RenderOperation>) {
        val operation = entry.value
        if (operation.done || queue.active() !== entry) return
        val host = container
        val renderContext = context
        if (host == null || renderContext == null || !foreground()) {
            complete(
                operation,
                RenderResult.Failed(FailureKind.NEEDS_FOREGROUND, detail = "activity_unavailable")
            )
            return
        }
        val majorVersion = webViewVersion()?.substringBefore('.')?.toIntOrNull()
        if (majorVersion == null || majorVersion < MIN_WEBVIEW_MAJOR) {
            complete(
                operation,
                RenderResult.Failed(FailureKind.NETWORK, detail = "webview_version")
            )
            return
        }
        val view = runCatching { createView(renderContext, operation.request) }.getOrNull()
        if (view == null) {
            complete(
                operation,
                RenderResult.Failed(FailureKind.NETWORK, detail = "webview_unavailable")
            )
            return
        }
        val policy = operation.policy
        if (policy == null) {
            runCatching { view.destroy() }
            complete(operation, RenderResult.Failed(FailureKind.OTHER_DOMAIN, detail = "no_policy"))
            return
        }
        renderPublisherHost(operation.request.url).let { publisher ->
            val owner = storageOwner()
            if (owner != null && owner.host != publisher) owner.host = publisher
        }
        operation.view = view
        pageView = view
        host.addView(view)
        interceptState = InterceptState(view, policy)
        val timeout = Runnable {
            if (!operation.done && queue.active() === entry) {
                complete(
                    operation,
                    RenderResult.Failed(FailureKind.TIMEOUT, detail = "render_timeout")
                )
            }
        }
        operation.timeout = timeout
        val maxMs = operation.request.browser.maxMs.coerceIn(1, MAX_BROWSER_MS)
        handler.postDelayed(timeout, maxMs.toLong())
        try {
            pageLoader.load(view, operation.request.url)
        } catch (error: Exception) {
            complete(
                operation,
                RenderResult.Failed(FailureKind.NETWORK, detail = error.javaClass.simpleName)
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createView(context: Context, request: RenderRequest): WebView {
        val view = WebView(context)
        // The one pixel host clips the view, so the page can have the size of a phone. A page
        // laid out one pixel wide breaks every word onto its own line, which is slow to do.
        val density = context.resources.displayMetrics.density
        view.layoutParams = FrameLayout.LayoutParams(
            (PAGE_WIDTH_DP * density).toInt(),
            (PAGE_HEIGHT_DP * density).toInt()
        )
        view.setBackgroundColor(Color.TRANSPARENT)
        view.alpha = 0f
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = request.browser.images
            blockNetworkImage = !request.browser.images
            mediaPlaybackRequiresUserGesture = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
        }
        view.webViewClient = client
        return view
    }

    private val client = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val operation = currentOperation(view) ?: return true
            val url = request.url.toString()
            val parsed = renderAddress(url)
            val policy = operation.policy
            val allowed = parsed != null && policy != null && policy.allowsMainFrameUrl(url)
            if (allowed) return false
            if (request.isForMainFrame) {
                view.stopLoading()
                complete(
                    operation,
                    RenderResult.Failed(FailureKind.OTHER_DOMAIN, detail = "redirect_origin")
                )
            }
            return true
        }

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
        ): WebResourceResponse? {
            val state = interceptState?.takeIf { it.view === view }
                ?: return blockedResponse()
            state.lastRequestAt = SystemClock.elapsedRealtime()
            val decision = state.policy.decide(
                ResourceRequest(
                    url = request.url.toString(),
                    type = request.resourceType(),
                    isMainFrame = request.isForMainFrame
                )
            )
            if (request.isRedirect && decision != ResourceDecision.Allow) return blockedResponse()
            return when (decision) {
                ResourceDecision.Allow -> null

                ResourceDecision.Block -> blockedResponse()

                is ResourceDecision.Placeholder ->
                    WebResourceResponse(
                        decision.mimeType,
                        "utf-8",
                        200,
                        "OK",
                        emptyMap(),
                        ByteArrayInputStream(decision.bytes)
                    )
            }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            val operation = currentOperation(view) ?: return
            val policy = operation.policy
            val allowed = renderAddress(url) != null && policy != null &&
                policy.allowsMainFrameUrl(url)
            if (!allowed) {
                view.stopLoading()
                complete(
                    operation,
                    RenderResult.Failed(FailureKind.OTHER_DOMAIN, detail = "redirect_origin")
                )
                return
            }
            if (operation.reloadTracker.isReloadStorm(url, SystemClock.elapsedRealtime())) {
                view.stopLoading()
                complete(
                    operation,
                    RenderResult.Failed(FailureKind.BOT_CHECK, detail = "reload_storm")
                )
                return
            }
            if (operation.request.browser.waitFor != null && !operation.capturing) {
                postStep(operation) { pollReady(operation) }
            }
        }

        override fun onPageFinished(view: WebView, url: String) {
            super.onPageFinished(view, url)
            val operation = currentOperation(view) ?: return
            if (operation.settling || operation.capturing) return
            operation.settling = true
            operation.pageFinishedAt = SystemClock.elapsedRealtime()
            val checks = botChecks
            view.evaluateJavascript(PageScripts.CHALLENGE_PROBE) { encoded ->
                if (operation.capturing || currentOperation(view) !== operation) {
                    return@evaluateJavascript
                }
                val probe = RenderPayloads.parseProbe(encoded)
                if (probe != null && checks.matches(RenderPayloads.challengeHtml(probe))) {
                    complete(
                        operation,
                        RenderResult.Failed(FailureKind.BOT_CHECK, detail = "bot_check")
                    )
                } else {
                    postStep(operation) { pollReady(operation) }
                }
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError
        ) {
            super.onReceivedError(view, request, error)
            if (!request.isForMainFrame) return
            val operation = currentOperation(view) ?: return
            val kind = if (error.errorCode == WebViewClient.ERROR_TIMEOUT) {
                FailureKind.TIMEOUT
            } else {
                FailureKind.NETWORK
            }
            complete(
                operation,
                RenderResult.Failed(kind, detail = "page_error_${error.errorCode}")
            )
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            val operation = currentOperation(view)
            if (operation != null) {
                complete(
                    operation,
                    RenderResult.Failed(FailureKind.NETWORK, detail = "render_process_gone"),
                    deadView = true
                )
            } else if (pageView === view) {
                pageView = null
                interceptState = null
                discardView(view, dead = true)
            }
            return true
        }
    }

    private fun pollReady(operation: RenderOperation) {
        val entry = operation.entry ?: return
        val view = operation.view ?: return
        if (operation.done || queue.active() !== entry) return
        val waitFor = operation.request.browser.waitFor
        if (waitFor == null) {
            if (quiet(operation)) {
                prepareAndCapture(operation, entry, view)
            } else {
                postStep(operation, POLL_MILLIS) { pollReady(operation) }
            }
            return
        }
        view.evaluateJavascript(PageScripts.waitCheck(waitFor)) { result ->
            if (operation.capturing || currentOperation(view) !== operation) {
                return@evaluateJavascript
            }
            if (result == "true") {
                prepareAndCapture(operation, entry, view)
            } else {
                postStep(operation, POLL_MILLIS) { pollReady(operation) }
            }
        }
    }

    /**
     * Whether the finished page has asked for nothing for the recipe's quiet time. A page
     * that never stops asking counts as quiet after [MAX_QUIET_MILLIS]. The requests are
     * seen from the app, so the page's own functions stay untouched.
     */
    private fun quiet(operation: RenderOperation): Boolean {
        val finishedAt = operation.pageFinishedAt ?: return false
        val now = SystemClock.elapsedRealtime()
        val lastRequestAt = interceptState?.lastRequestAt ?: finishedAt
        val quietMillis = operation.request.browser.quietMs.toLong().coerceIn(0, MAX_QUIET_MILLIS)
        return now - maxOf(finishedAt, lastRequestAt) >= quietMillis ||
            now - finishedAt >= MAX_QUIET_MILLIS
    }

    private fun prepareAndCapture(
        operation: RenderOperation,
        entry: RenderQueue.Entry<RenderOperation>,
        view: WebView
    ) {
        operation.capturing = true
        val browser = operation.request.browser
        view.evaluateJavascript(PageScripts.actions(browser.dismiss, browser.scroll)) {
            if (operation.done || queue.active() !== entry || operation.view !== view) {
                return@evaluateJavascript
            }
            val settle = if (browser.dismiss.isNotEmpty() || browser.scroll) {
                SCROLL_SETTLE_MILLIS
            } else {
                0L
            }
            postStep(operation, settle) {
                if (operation.done || queue.active() !== entry || operation.view !== view) {
                    return@postStep
                }
                capture(operation, entry, view)
            }
        }
    }

    private fun capture(
        operation: RenderOperation,
        entry: RenderQueue.Entry<RenderOperation>,
        view: WebView
    ) {
        val checks = botChecks
        val withText = operation.request.browser.capture == BrowserCapture.TEXT
        view.evaluateJavascript(PageScripts.capture(withText)) { encoded ->
            if (operation.done || queue.active() !== entry || operation.view !== view) {
                return@evaluateJavascript
            }
            val payload = RenderPayloads.parsePage(encoded)
            if (payload == null) {
                complete(
                    operation,
                    RenderResult.Failed(FailureKind.NETWORK, detail = "render_payload")
                )
                return@evaluateJavascript
            }
            if (checks.matches(payload.html)) {
                complete(
                    operation,
                    RenderResult.Failed(FailureKind.BOT_CHECK, detail = "bot_check")
                )
                return@evaluateJavascript
            }
            val finalUrl = payload.url?.takeIf { it.isNotBlank() } ?: operation.request.url
            val policy = operation.policy
            if (policy == null || !policy.allowsMainFrameUrl(finalUrl)) {
                complete(
                    operation,
                    RenderResult.Failed(FailureKind.OTHER_DOMAIN, detail = "redirect_origin")
                )
                return@evaluateJavascript
            }
            val text = RenderPayloads.capture(payload, operation.request.browser.capture)
            if (RenderPayloads.outputTooLarge(text)) {
                complete(
                    operation,
                    RenderResult.Failed(FailureKind.TOO_LARGE, detail = "render_too_large")
                )
                return@evaluateJavascript
            }
            if (text.isBlank()) {
                complete(
                    operation,
                    RenderResult.Failed(FailureKind.NO_BODY, detail = "empty_document")
                )
                return@evaluateJavascript
            }
            complete(operation, RenderResult.Data(text, finalUrl = finalUrl))
        }
    }

    private fun postStep(operation: RenderOperation, delay: Long = 0L, block: () -> Unit) {
        if (operation.done) return
        operation.step?.let(handler::removeCallbacks)
        val runnable = object : Runnable {
            override fun run() {
                if (operation.step === this) operation.step = null
                if (operation.done) return
                val entry = operation.entry
                if (entry != null && queue.active() !== entry) return
                block()
            }
        }
        operation.step = runnable
        handler.postDelayed(runnable, delay)
    }

    private fun complete(
        operation: RenderOperation,
        result: RenderResult,
        deadView: Boolean = false
    ) {
        if (operation.done) return
        operation.done = true
        clearOperationCallbacks(operation)
        operation.entry?.let(queue::finish)
        interceptState = null
        destroyView(deadView)
        val continuation = operation.continuation
        if (continuation.isActive) continuation.resumeWith(Result.success(result))
        startNext()
    }

    private fun clearOperationCallbacks(operation: RenderOperation) {
        operation.timeout?.let(handler::removeCallbacks)
        operation.step?.let(handler::removeCallbacks)
        operation.timeout = null
        operation.step = null
    }

    private fun currentOperation(view: WebView): RenderOperation? {
        val operation = queue.active()?.value ?: return null
        if (operation.done || operation.view !== view) return null
        return operation
    }

    internal fun foreground(): Boolean {
        if (context == null || container == null) return false
        val state = lifecycle?.currentState ?: return true
        return state.isAtLeast(Lifecycle.State.RESUMED)
    }

    private fun destroyView(dead: Boolean = false) {
        val view = pageView ?: return
        pageView = null
        discardView(view, dead)
    }

    private fun discardView(view: WebView, dead: Boolean) {
        (view.parent as? ViewGroup)?.removeView(view)
        if (!dead) runCatching { view.stopLoading() }
        runCatching { view.destroy() }
    }

    private fun removeLifecycleObserver() {
        lifecycle?.removeObserver(lifecycleObserver)
        lifecycle = null
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else handler.post(block)
    }

    private fun blockedResponse(): WebResourceResponse =
        WebResourceResponse(
            "text/plain",
            "utf-8",
            403,
            "Blocked",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0))
        )

    private class RenderOperation(
        val request: RenderRequest,
        val continuation: CancellableContinuation<RenderResult>
    ) {
        var entry: RenderQueue.Entry<RenderOperation>? = null
        var policy: ResourcePolicy? = null
        var view: WebView? = null
        var pageFinishedAt: Long? = null
        var timeout: Runnable? = null
        var step: Runnable? = null
        var settling = false
        var capturing = false
        var done = false
        val reloadTracker = MainFrameReloadTracker()
    }

    private class InterceptState(val view: WebView, val policy: ResourcePolicy) {
        @Volatile var lastRequestAt = 0L
    }

    private companion object {
        const val MIN_WEBVIEW_MAJOR = 100
        const val MAX_BROWSER_MS = 20_000
        const val MAX_QUIET_MILLIS = 10_000L
        const val PAGE_WIDTH_DP = 360
        const val PAGE_HEIGHT_DP = 640
        const val POLL_MILLIS = 100L
        const val SCROLL_SETTLE_MILLIS = 250L
        const val CLEAR_SETTLE_MILLIS = 50L
        const val CLEAR_TIMEOUT_MILLIS = 500L
    }
}

package xyz.navinda.ceylonnews.platform.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.ingest.discovery.BrowserRenderRequest
import xyz.navinda.ceylonnews.ingest.discovery.SourceBrowserRenderer
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDecision
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDiagnostics
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDiagnosticsSnapshot
import xyz.navinda.ceylonnews.ingest.net.policy.ResourcePolicy
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceRequest

/** Hosts one short-lived, activity-attached browser session for source rendering. */
@Singleton
class BrowserRenderSession @Inject constructor() : SourceBrowserRenderer {
    private val handler = Handler(Looper.getMainLooper())
    private val diagnostics = ResourceDiagnostics()
    private var activity: Activity? = null
    private var container: FrameLayout? = null
    private var webView: WebView? = null
    private var scriptHandler: ScriptHandler? = null

    @Volatile private var pending: PendingRender? = null

    fun diagnosticsSnapshot(): ResourceDiagnosticsSnapshot = diagnostics.snapshot()

    fun attach(activity: Activity, container: FrameLayout) {
        this.activity = activity
        this.container = container
    }

    fun detach(container: FrameLayout) {
        if (this.container !== container) return
        pending?.let { finish(it, browserFailure(it.request.url, "activity_stopped")) }
        destroyWebView()
        this.container = null
        activity = null
    }

    fun cancelForBackground() {
        pending?.let { operation ->
            webView?.stopLoading()
            finish(operation, browserFailure(operation.request.url, "activity_background"))
        }
        webView?.onPause()
        destroyWebView()
    }

    fun resumeForForeground() {
        webView?.onResume()
    }

    override suspend fun render(request: BrowserRenderRequest): String =
        withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { continuation ->
                val host = container
                val currentActivity = activity
                val activityLifecycle = (currentActivity as? LifecycleOwner)?.lifecycle
                if (host == null || currentActivity == null || activityLifecycle == null ||
                    !activityLifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) {
                    diagnostics.recordRender(
                        request.sourceId,
                        request.language,
                        0,
                        succeeded = false
                    )
                    continuation.resumeWith(
                        Result.failure(
                            browserFailure(request.url, "activity_unavailable")
                        )
                    )
                    return@suspendCancellableCoroutine
                }
                val policy = request.resourcePolicy(diagnostics)
                val operation = PendingRender(
                    request = request,
                    policy = policy,
                    continuation = continuation,
                    startedAt = SystemClock.elapsedRealtime()
                )
                pending?.let { finish(it, browserFailure(it.request.url, "render_replaced")) }
                pending = operation
                try {
                    val view = obtainWebView(currentActivity, host, operation)
                    configure(view, request)
                    installNetworkQuietHook(view, policy)
                    val timeout = Runnable {
                        finish(operation, browserFailure(request.url, "render_timeout"))
                    }
                    operation.timeout = timeout
                    handler.postDelayed(timeout, RENDER_TIMEOUT_MILLIS)
                    continuation.invokeOnCancellation {
                        handler.post {
                            if (pending === operation) {
                                view.stopLoading()
                                recordRender(operation, succeeded = false)
                                clearPending(operation)
                                scheduleIdleDestroy()
                            }
                        }
                    }
                    view.loadUrl(request.url)
                } catch (error: Exception) {
                    finish(operation, browserFailure(request.url, error.javaClass.simpleName))
                }
            }
        }

    @SuppressLint("SetJavaScriptEnabled")
    private fun obtainWebView(
        activity: Activity,
        host: FrameLayout,
        operation: PendingRender
    ): WebView {
        webView?.let { return it }
        val packageInfo = WebView.getCurrentWebViewPackage()
        val majorVersion = packageInfo?.versionName?.substringBefore('.')?.toIntOrNull()
        if (majorVersion == null || majorVersion < MIN_WEBVIEW_MAJOR) {
            throw browserFailure(operation.request.url, "webview_version")
        }
        val view = WebView(activity)
        view.layoutParams = FrameLayout.LayoutParams(1, 1)
        host.addView(view)
        view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        view.alpha = 0f
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = operation.request.allowImages
            blockNetworkImage = !operation.request.allowImages
            mediaPlaybackRequiresUserGesture = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
        }
        view.webViewClient = client
        webView = view
        return view
    }

    private fun configure(view: WebView, request: BrowserRenderRequest) {
        view.stopLoading()
        view.clearHistory()
        view.settings.loadsImagesAutomatically = request.allowImages
        view.settings.blockNetworkImage = !request.allowImages
    }

    private fun installNetworkQuietHook(view: WebView, policy: ResourcePolicy) {
        scriptHandler?.remove()
        scriptHandler = null
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val host = policy.siteHost
        scriptHandler = WebViewCompat.addDocumentStartJavaScript(
            view,
            BrowserJavascript.NETWORK_QUIET_HOOK,
            BrowserJavascript.originRules(host)
        )
    }

    private val client = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            val operation = pending ?: return true
            if (!operation.policy.allowsMainFrameUrl(request.url.toString())) {
                view.stopLoading()
                finish(operation, blockedFailure(operation.request.url, "redirect_origin"))
                return true
            }
            return false
        }

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
        ): WebResourceResponse? {
            val operation = pending
                ?: return response("text/plain", ByteArray(0), 403, "Session idle")
            val decision = operation.policy.decide(
                ResourceRequest(
                    url = request.url.toString(),
                    type = request.resourceType(),
                    isMainFrame = request.isForMainFrame
                )
            )
            // A redirect can move an allowlisted script or XHR to another host.
            // The callback exposes the redirect flag, so apply the policy again
            // instead of trusting only the first request URL.
            if (request.isRedirect && decision != ResourceDecision.Allow) {
                return response("text/plain", ByteArray(0), 403, "Blocked")
            }
            return when (decision) {
                ResourceDecision.Allow -> null

                ResourceDecision.Block -> response("text/plain", ByteArray(0), 403, "Blocked")

                is ResourceDecision.Placeholder ->
                    response(decision.mimeType, decision.bytes, 200, "OK")
            }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            val operation = pending ?: return
            if (!operation.policy.allowsMainFrameUrl(url)) {
                view.stopLoading()
                finish(operation, blockedFailure(operation.request.url, "redirect_origin"))
                return
            }
            if (operation.reloadTracker.isReloadStorm(url, SystemClock.elapsedRealtime())) {
                view.stopLoading()
                finish(operation, blockedFailure(operation.request.url, "challenge"))
            }
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            super.onPageCommitVisible(view, url)
            val operation = pending ?: return
            view.evaluateJavascript(BrowserJavascript.challengeCheck) { result ->
                if (pending !== operation || result != "true") return@evaluateJavascript
                view.stopLoading()
                finish(operation, blockedFailure(operation.request.url, "challenge"))
            }
        }

        override fun onPageFinished(view: WebView, url: String) {
            super.onPageFinished(view, url)
            val operation = pending ?: return
            if (operation.settling) return
            operation.pageFinishedAt = SystemClock.elapsedRealtime()
            operation.settling = true
            pollUntilQuiet(view, operation)
        }

        override fun onRenderProcessGone(
            view: WebView,
            detail: android.webkit.RenderProcessGoneDetail
        ): Boolean {
            val operation = pending
            if (operation != null) {
                finish(operation, browserFailure(operation.request.url, "render_process_gone"))
            }
            destroyWebView()
            return true
        }
    }

    private fun pollUntilQuiet(view: WebView, operation: PendingRender) {
        val script = BrowserJavascript.quietCheck(NETWORK_QUIET_MILLIS)
        view.evaluateJavascript(script) { result ->
            if (pending !== operation) return@evaluateJavascript
            val hooked = result == "true"
            val fallbackQuiet = SystemClock.elapsedRealtime() -
                (operation.pageFinishedAt ?: operation.startedAt) >= NETWORK_QUIET_MILLIS
            if (hooked || fallbackQuiet) {
                preparePage(view, operation)
            } else {
                handler.postDelayed(
                    { if (pending === operation) pollUntilQuiet(view, operation) },
                    POLL_MILLIS
                )
            }
        }
    }

    private fun preparePage(view: WebView, operation: PendingRender) {
        val dismissAndScroll =
            BrowserJavascript.dismissAndScroll(operation.request.dismissSelectors)
        view.evaluateJavascript(dismissAndScroll) {
            handler.postDelayed({
                if (pending !== operation) return@postDelayed
                view.evaluateJavascript(BrowserJavascript.extractContent) { encoded ->
                    if (pending !== operation) return@evaluateJavascript
                    CoroutineScope(Dispatchers.Default).launch {
                        val rendered = renderedBrowserContent(encoded, operation.request)
                        handler.post {
                            if (pending !== operation) return@post
                            when (rendered) {
                                is BrowserRenderedContent.Content -> finish(
                                    operation,
                                    rendered.html
                                )

                                is BrowserRenderedContent.Failure -> finish(
                                    operation,
                                    rendered.error
                                )
                            }
                        }
                    }
                }
            }, SCROLL_SETTLE_MILLIS)
        }
    }

    private fun finish(operation: PendingRender, html: String) {
        recordRender(operation, succeeded = true)
        val continuation = operation.continuation
        clearPending(operation)
        clearRenderedPage()
        if (continuation.isActive) continuation.resumeWith(Result.success(html))
        scheduleIdleDestroy()
    }

    private fun finish(operation: PendingRender, error: Exception) {
        recordRender(operation, succeeded = false)
        val continuation = operation.continuation
        clearPending(operation)
        clearRenderedPage()
        if (continuation.isActive) continuation.resumeWith(Result.failure(error))
        scheduleIdleDestroy()
    }

    private fun clearRenderedPage() {
        webView?.apply {
            stopLoading()
            loadUrl("about:blank")
        }
    }

    private fun clearPending(operation: PendingRender) {
        if (pending !== operation) return
        operation.timeout?.let(handler::removeCallbacks)
        pending = null
    }

    private fun recordRender(operation: PendingRender, succeeded: Boolean) {
        if (operation.recorded) return
        operation.recorded = true
        diagnostics.recordRender(
            operation.request.sourceId,
            operation.request.language,
            SystemClock.elapsedRealtime() - operation.startedAt,
            succeeded
        )
    }

    private fun scheduleIdleDestroy() {
        handler.removeCallbacks(destroyWhenIdle)
        handler.postDelayed(destroyWhenIdle, IDLE_DESTROY_MILLIS)
    }

    private val destroyWhenIdle = Runnable {
        if (pending == null) destroyWebView()
    }

    private fun destroyWebView() {
        handler.removeCallbacks(destroyWhenIdle)
        scriptHandler?.remove()
        scriptHandler = null
        webView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            view.stopLoading()
            view.destroy()
        }
        webView = null
    }

    private fun response(
        mimeType: String,
        bytes: ByteArray,
        status: Int,
        reason: String
    ) = WebResourceResponse(
        mimeType,
        "utf-8",
        status,
        reason,
        emptyMap(),
        ByteArrayInputStream(bytes)
    )

    private companion object {
        const val MIN_WEBVIEW_MAJOR = 100
        const val RENDER_TIMEOUT_MILLIS = 20_000L
        const val NETWORK_QUIET_MILLIS = 1_500L
        const val POLL_MILLIS = 150L
        const val SCROLL_SETTLE_MILLIS = 250L
        const val IDLE_DESTROY_MILLIS = 30_000L
    }
}

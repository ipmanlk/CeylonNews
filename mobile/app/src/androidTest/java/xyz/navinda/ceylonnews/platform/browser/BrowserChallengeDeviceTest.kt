package xyz.navinda.ceylonnews.platform.browser

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserChallengeDeviceTest {
    @Test
    fun webViewJavascriptClassifiesChallengeAndPrunesConfiguredSelector() {
        val challenge = AtomicReference<String?>(null)
        val selectorRemoved = AtomicReference<String?>(null)
        val webView = AtomicReference<WebView?>(null)
        val completed = CountDownLatch(1)

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val view = WebView(InstrumentationRegistry.getInstrumentation().targetContext)
            webView.set(view)
            view.settings.javaScriptEnabled = true
            view.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    view.evaluateJavascript(BrowserJavascript.dismissAndScroll(listOf(".ad"))) {
                        view.evaluateJavascript(BrowserJavascript.challengeCheck) { value ->
                            challenge.set(value)
                            view.evaluateJavascript(
                                "document.querySelector('.ad') === null"
                            ) { removed ->
                                selectorRemoved.set(removed)
                                completed.countDown()
                            }
                        }
                    }
                }
            }
            view.loadDataWithBaseURL(
                "https://news.lk/",
                SUCURI_FIXTURE,
                "text/html",
                "UTF-8",
                null
            )
        }

        try {
            assertTrue(completed.await(10, TimeUnit.SECONDS))
            assertEquals("true", challenge.get())
            assertEquals("true", selectorRemoved.get())
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.get()?.let { view ->
                    view.stopLoading()
                    view.destroy()
                }
            }
        }
    }

    private companion object {
        const val SUCURI_FIXTURE = """
            <!doctype html>
            <html><head><title>You are being redirected...</title></head>
            <body>
              <div class="ad">Advertisement marker</div>
              <noscript>Javascript is required. Please enable javascript before you are allowed
                to see this page.</noscript>
              <script>var sucuri_cloudproxy_js = '';</script>
            </body></html>
        """
    }
}

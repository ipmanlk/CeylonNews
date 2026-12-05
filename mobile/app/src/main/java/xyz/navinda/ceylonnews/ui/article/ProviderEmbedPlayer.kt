package xyz.navinda.ceylonnews.ui.article

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape

/** Stops any playing media when the article leaves the foreground. */
private const val PAUSE_MEDIA_SCRIPT =
    "document.querySelectorAll('video,audio').forEach(function(m){m.pause()})"

/**
 * A provider embed that has no native Android player, such as Facebook or
 * Vimeo, plays through the provider's own IFrame page in a WebView. The page
 * pauses with the screen and the view is destroyed with the article, so a
 * backgrounded or closed article never keeps decoding. This is the one place
 * the app renders a WebView, because these providers ship no native player.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ProviderEmbedPlayer(url: String, label: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val webView = remember(url) {
        WebView(context).apply {
            contentDescription = label
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = true
            webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(
                    view: WebView,
                    detail: android.webkit.RenderProcessGoneDetail
                ): Boolean {
                    (view.parent as? ViewGroup)?.removeView(view)
                    return true
                }
            }
            loadUrl(url)
        }
    }
    DisposableEffect(lifecycle, webView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> webView.onResume()

                Lifecycle.Event.ON_PAUSE -> {
                    webView.onPause()
                    webView.evaluateJavascript(PAUSE_MEDIA_SCRIPT, null)
                }

                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            webView.destroy()
        }
    }
    AndroidView(
        factory = { webView },
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp)
            .aspectRatio(16f / 9f)
            .clip(CnShape.md)
            .background(CnColors.ViewerBackground)
            .testTag("inline-provider")
    )
}

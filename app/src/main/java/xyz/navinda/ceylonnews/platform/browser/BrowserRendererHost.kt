package xyz.navinda.ceylonnews.platform.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.FrameLayout
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/** Keeps the one pixel browser attached to the visible Activity lifecycle. */
@Composable
fun BrowserRendererHost(session: BrowserRenderSession) {
    HiddenBrowserSlot(
        key = session,
        attach = session::attach,
        detach = session::detach
    )
}

/** Keeps the recipe browser renderer attached the same way the source session is. */
@Composable
fun WebViewRendererHost(renderer: WebViewPageRenderer) {
    HiddenBrowserSlot(
        key = renderer,
        attach = renderer::attach,
        detach = renderer::detach
    )
}

@Composable
private fun HiddenBrowserSlot(
    key: Any,
    attach: (Activity, FrameLayout) -> Unit,
    detach: (FrameLayout) -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var container by remember { mutableStateOf<FrameLayout?>(null) }
    AndroidView(
        factory = { viewContext ->
            FrameLayout(viewContext).also { container = it }
        },
        modifier = Modifier
            .size(1.dp)
            .alpha(0f)
            .clearAndSetSemantics {}
    )
    DisposableEffect(activity, container, key) {
        val host = container
        if (activity != null && host != null) attach(activity, host)
        onDispose {
            if (host != null) detach(host)
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

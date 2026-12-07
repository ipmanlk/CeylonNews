package xyz.navinda.ceylonnews.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlin.math.roundToInt
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.PlaceholderImage

/**
 * An article image. It requests the bitmap at the slot's measured pixel size,
 * so a feed card never decodes a hero-sized photo for a thumbnail. A light
 * panel shows while the image arrives, and the placeholder artwork appears only
 * when the article has no image or the load fails, so it never flashes during
 * an ordinary load.
 */
@Composable
fun ArticleImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    placeholderCaption: String? = null,
    referer: String? = null,
    requestScale: Float = 1f,
    crossfadeOnLoad: Boolean = false
) {
    if (url.isNullOrBlank()) {
        PlaceholderImage(
            modifier = modifier,
            contentDescription = contentDescription,
            caption = placeholderCaption
        )
        return
    }
    val context = LocalContext.current
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var failed by remember(url) { mutableStateOf(false) }
    val request = remember(
        context,
        url,
        referer,
        containerSize,
        requestScale,
        crossfadeOnLoad
    ) {
        if (containerSize.width <= 0 || containerSize.height <= 0) {
            null
        } else {
            val scale = requestScale.coerceAtLeast(1f)
            val widthPixels = (containerSize.width * scale).roundToInt()
                .coerceIn(1, MAX_IMAGE_REQUEST_SIDE)
            val heightPixels = (containerSize.height * scale).roundToInt()
                .coerceIn(1, MAX_IMAGE_REQUEST_SIDE)
            ImageRequest.Builder(context)
                .data(url)
                .size(widthPixels, heightPixels)
                .apply {
                    if (crossfadeOnLoad) crossfade(220)
                }
                .apply {
                    referer?.takeIf(String::isNotBlank)?.let { value ->
                        httpHeaders(NetworkHeaders.Builder().set("Referer", value).build())
                    }
                }
                .build()
        }
    }
    Box(
        modifier = modifier
            .onSizeChanged { containerSize = it }
            .background(LocalCnColors.current.borderLight)
    ) {
        if (failed) {
            PlaceholderImage(
                modifier = Modifier.fillMaxSize(),
                caption = placeholderCaption
            )
        } else if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = contentScale,
                onSuccess = { failed = false },
                onError = { failed = true }
            )
        }
    }
}

private const val MAX_IMAGE_REQUEST_SIDE = 4_096

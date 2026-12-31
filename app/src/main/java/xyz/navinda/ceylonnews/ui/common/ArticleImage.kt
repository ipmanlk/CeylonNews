package xyz.navinda.ceylonnews.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlin.math.roundToInt
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.PlaceholderImage
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/**
 * An article image. The loader takes the pixel size from the slot itself, so a
 * feed card never decodes a hero-sized photo for a thumbnail. Only a scaled
 * request, for zooming, has to wait for the measured size first. A quiet
 * crossfade brings the photograph in over its placeholder surface, and the
 * artwork appears only when the article has no image or the load fails.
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
    crossfadeOnLoad: Boolean = true,
    allowManualLoad: Boolean = false,
    onLoadState: ((Boolean) -> Unit)? = null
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
    val policy = LocalDataPolicy.current
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var failed by remember(url) { mutableStateOf(false) }
    var loaded by remember(url) { mutableStateOf(false) }
    var manualLoad by remember(url) { mutableStateOf(false) }
    val networkAllowed = policy.canLoadImages || manualLoad
    val scaled = requestScale > 1f
    val request = remember(
        context,
        url,
        referer,
        containerSize,
        requestScale,
        crossfadeOnLoad,
        networkAllowed
    ) {
        if (scaled && (containerSize.width <= 0 || containerSize.height <= 0)) {
            null
        } else {
            ImageRequest.Builder(context)
                .data(url)
                .apply {
                    if (scaled) {
                        size(
                            scaledSide(containerSize.width, requestScale),
                            scaledSide(containerSize.height, requestScale)
                        )
                    }
                }
                .apply {
                    if (crossfadeOnLoad) crossfade(220)
                }
                .apply {
                    referer?.takeIf(String::isNotBlank)?.let { value ->
                        httpHeaders(NetworkHeaders.Builder().set("Referer", value).build())
                    }
                }
                .networkCachePolicy(
                    if (networkAllowed) CachePolicy.ENABLED else CachePolicy.DISABLED
                )
                .build()
        }
    }
    val blocked = !networkAllowed
    Box(
        modifier = modifier
            .then(if (scaled) Modifier.onSizeChanged { containerSize = it } else Modifier)
            .background(LocalCnColors.current.borderLight)
    ) {
        if (request != null && networkAllowed) {
            // A new painter for each policy state, so enabling the network after
            // a tap really restarts the request instead of reusing the blocked
            // painter's result.
            key(networkAllowed) {
                AsyncImage(
                    model = request,
                    contentDescription = contentDescription,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = contentScale,
                    onSuccess = {
                        failed = false
                        loaded = true
                        onLoadState?.invoke(true)
                    },
                    onError = {
                        failed = true
                        // A policy-blocked cache miss keeps the manual-load
                        // action; only a real allowed-request failure is final.
                        if (networkAllowed) onLoadState?.invoke(false)
                    }
                )
            }
        }
        if (blocked) {
            PlaceholderImage(
                modifier = Modifier.fillMaxSize(),
                caption = placeholderCaption
            )
            if (allowManualLoad) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .cnClickable(
                            onClick = { manualLoad = true },
                            role = Role.Button,
                            pressedScale = 1f
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    CnText(
                        text = stringResource(R.string.data_saver_load_image),
                        style = CnType.textSm,
                        color = LocalCnColors.current.textMain,
                        modifier = Modifier
                            .background(LocalCnColors.current.card)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        } else if (failed && !loaded) {
            PlaceholderImage(
                modifier = Modifier.fillMaxSize(),
                caption = placeholderCaption
            )
        }
    }
}

private fun scaledSide(pixels: Int, scale: Float): Int =
    (pixels * scale).roundToInt().coerceIn(1, MAX_IMAGE_REQUEST_SIDE)

private const val MAX_IMAGE_REQUEST_SIDE = 4_096

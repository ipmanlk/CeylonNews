package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.AbstractYouTubePlayerListener
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.views.YouTubePlayerView
import java.net.URI
import java.util.Locale
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.Span
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/** The article body's media blocks: images with captions, tables and embeds. */
@Composable
internal fun ArticleImageBlock(
    block: ContentBlock.Image,
    bodyStyle: TextStyle,
    onImageClick: (ContentBlock.Image) -> Unit = {}
) {
    val palette = LocalCnColors.current
    val uriHandler = LocalUriHandler.current
    val openLabel = stringResource(R.string.viewer_open)
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp)) {
        val ratio = imageRatio(block.width, block.height)
        val imageModifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .clip(CnShape.md)
        val href = block.href
        if (href != null) {
            Box(
                modifier = Modifier.cnClickable(onClick = { uriHandler.openUri(href) })
            ) {
                ArticleImageSlot(block, imageModifier)
            }
        } else {
            Box(
                modifier = Modifier.cnClickable(
                    onClick = { onImageClick(block) },
                    role = Role.Button,
                    onClickLabel = openLabel,
                    pressedScale = 1f
                )
            ) {
                ArticleImageSlot(block, imageModifier)
            }
        }
        block.caption?.let { caption ->
            Spacer(modifier = Modifier.height(8.dp))
            CnText(
                text = articleAnnotatedString(caption),
                style = bodyStyle.copy(fontStyle = FontStyle.Italic),
                color = palette.textMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ArticleImageSlot(block: ContentBlock.Image, modifier: Modifier) {
    xyz.navinda.ceylonnews.ui.common.ArticleImage(
        url = block.url,
        contentDescription = block.alt.ifBlank { null },
        modifier = modifier,
        contentScale = ContentScale.Fit
    )
}

private fun imageRatio(width: Int?, height: Int?): Float =
    if (width != null && height != null && width > 0 && height > 0) {
        width.toFloat() / height.toFloat()
    } else {
        16f / 9f
    }

@Composable
internal fun ArticleTableBlock(block: ContentBlock.Table, bodyStyle: TextStyle) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp)) {
        block.header?.let { header ->
            TableRow(cells = header, header = true, bodyStyle = bodyStyle)
        }
        block.rows.forEach { row -> TableRow(cells = row, header = false, bodyStyle = bodyStyle) }
    }
}

@Composable
private fun TableRow(cells: List<List<Span>>, header: Boolean, bodyStyle: TextStyle) {
    if (cells.isEmpty()) return
    Row(modifier = Modifier.fillMaxWidth()) {
        cells.forEach { cell ->
            TableCell(spans = cell, header = header, bodyStyle = bodyStyle)
        }
    }
}

@Composable
private fun RowScope.TableCell(spans: List<Span>, header: Boolean, bodyStyle: TextStyle) {
    val palette = LocalCnColors.current
    Box(
        modifier = Modifier
            .weight(1f)
            .border(1.dp, palette.border)
            .background(
                if (header) palette.accentLight else androidx.compose.ui.graphics.Color.Transparent
            )
            .padding(12.dp)
    ) {
        CnText(
            text = articleAnnotatedString(spans),
            style = if (header) bodyStyle.copy(fontWeight = FontWeight.W700) else bodyStyle,
            color = if (header) palette.accent else palette.textSecondary
        )
    }
}

@Composable
internal fun ArticleEmbedBlock(block: ContentBlock.Embed, bodyStyle: TextStyle) {
    val uriHandler = LocalUriHandler.current
    ArticleVideoBlock(
        block = block,
        bodyStyle = bodyStyle,
        onOpenExternal = { uriHandler.openUri(block.url) }
    )
}

/**
 * One embed. A YouTube player runs inside the article through the platform's
 * embedded player, a direct media file plays through Media3, and a provider
 * without a native player keeps a tile that opens its page in the in-app
 * browser.
 */
@Composable
internal fun ArticleVideoBlock(
    block: ContentBlock.Embed,
    bodyStyle: TextStyle = CnType.body,
    onOpenExternal: () -> Unit
) {
    val label = block.title.takeUnless { it.isNullOrBlank() || it.startsWith("http") }
        ?: block.provider?.replaceFirstChar { it.uppercase() }
        ?: stringResource(R.string.play_video)
    val videoId = youtubeVideoId(block.url)
    when {
        videoId != null -> InlineYouTubePlayer(videoId = videoId, label = label)

        playableInline(block.url) -> InlinePlayer(url = block.url, label = label)

        else -> ExternalVideoTile(
            block = block,
            bodyStyle = bodyStyle,
            onOpenExternal = onOpenExternal
        )
    }
}

/** A direct media file plays inline when its extension says it is one. */
fun playableInline(url: String): Boolean {
    if (url.isBlank()) return false
    val last = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
    val extension = last.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return extension in INLINE_VIDEO_EXTENSIONS
}

/** The video id when url is a YouTube watch, embed, shorts or youtu.be link. */
fun youtubeVideoId(url: String): String? {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (host == "youtu.be") return extractVideoId(uri.path?.trim('/'))
    val youtube = host == "youtube.com" || host.endsWith(".youtube.com") ||
        host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
    if (!youtube) return null
    val path = uri.path.orEmpty()
    return when {
        path.startsWith("/embed/") -> extractVideoId(path.removePrefix("/embed/"))
        path.startsWith("/shorts/") -> extractVideoId(path.removePrefix("/shorts/"))
        path == "/watch" -> extractVideoId(queryValue(uri.query, "v"))
        else -> null
    }
}

private fun extractVideoId(value: String?): String? {
    val trimmed = value?.trim('/')
        ?.substringBefore('/')
        ?.substringBefore('&')
        ?.substringBefore('?')
    return trimmed?.takeIf { it.isNotBlank() }
}

private fun queryValue(query: String?, key: String): String? =
    query?.split('&')?.firstNotNullOfOrNull { pair ->
        if (pair.substringBefore('=') == key) pair.substringAfter('=', "") else null
    }

private val INLINE_VIDEO_EXTENSIONS = setOf("mp4", "webm", "m3u8", "mpd", "mov", "m4v")

@Composable
private fun InlinePlayer(url: String, label: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(url) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(url))
            playWhenReady = false
            prepare()
        }
    }
    // Leaving the foreground pauses; leaving the screen releases. The player
    // never survives its composition, so two embeds cannot play at once.
    DisposableEffect(lifecycle, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.release()
        }
    }
    // The key rebuilds the view when the block at this position changes, so a
    // recycled call site never keeps the previous file's player.
    key(url) {
        AndroidView(
            factory = { factoryContext ->
                PlayerView(factoryContext).apply {
                    this.player = player
                    useController = true
                    contentDescription = label
                }
            },
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 20.dp)
                .aspectRatio(16f / 9f)
                .clip(CnShape.md)
                .background(CnColors.ViewerBackground)
                .testTag("inline-player")
        )
    }
}

/**
 * The YouTube embed: YouTube's own IFrame player running inside the article
 * through a lifecycle-aware view, so it pauses with the screen and releases
 * when the article goes away. The video is cued, never autoplayed, matching
 * the player on the publisher's page.
 */
@Composable
private fun InlineYouTubePlayer(videoId: String, label: String, modifier: Modifier = Modifier) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // The key rebuilds the player when the block at this position changes, so
    // a recycled call site never keeps the previous video.
    key(videoId) {
        AndroidView(
            factory = { context ->
                YouTubePlayerView(context).apply {
                    contentDescription = label
                    lifecycle.addObserver(this)
                    addYouTubePlayerListener(object : AbstractYouTubePlayerListener() {
                        override fun onReady(youTubePlayer: YouTubePlayer) {
                            youTubePlayer.cueVideo(videoId, 0f)
                        }
                    })
                }
            },
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 20.dp)
                .aspectRatio(16f / 9f)
                .clip(CnShape.md)
                .background(CnColors.ViewerBackground)
                .testTag("inline-youtube"),
            onRelease = { view ->
                lifecycle.removeObserver(view)
                view.release()
            }
        )
    }
}

@Composable
private fun ExternalVideoTile(
    block: ContentBlock.Embed,
    bodyStyle: TextStyle,
    onOpenExternal: () -> Unit
) {
    val palette = LocalCnColors.current
    val label = block.title.takeUnless { it.isNullOrBlank() || it.startsWith("http") }
        ?: block.provider?.replaceFirstChar { it.uppercase() }
        ?: stringResource(R.string.play_video)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp)
            .aspectRatio(16f / 9f)
            .clip(CnShape.md)
            .background(palette.cardHover)
            .cnClickable(
                onClick = onOpenExternal,
                role = Role.Button,
                onClickLabel = label,
                pressedScale = 1f
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            CnIcon(
                icon = PhosphorIcons.arrowSquareOut,
                contentDescription = null,
                size = 32.dp,
                tint = palette.accent
            )
            CnText(
                text = label,
                style = bodyStyle.copy(fontWeight = FontWeight.W700),
                color = palette.textMain,
                maxLines = 2,
                textAlign = TextAlign.Center
            )
        }
    }
}

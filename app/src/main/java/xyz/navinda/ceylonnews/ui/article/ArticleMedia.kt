package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.ArticleImage
import xyz.navinda.ceylonnews.ui.common.LocalDataPolicy

/** The article body's media blocks: images with captions, tables and embeds. */
@Composable
internal fun ArticleImageBlock(
    block: ContentBlock.Image,
    bodyStyle: TextStyle,
    onImageClick: (ContentBlock.Image) -> Unit = {},
    imageReferer: String? = null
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
                ArticleImageSlot(block, imageModifier, imageReferer)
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
                ArticleImageSlot(block, imageModifier, imageReferer)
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
private fun ArticleImageSlot(
    block: ContentBlock.Image,
    modifier: Modifier,
    imageReferer: String?
) {
    ArticleImage(
        url = block.url,
        contentDescription = block.alt.ifBlank { null },
        modifier = modifier,
        contentScale = ContentScale.Fit,
        referer = imageReferer,
        crossfadeOnLoad = true,
        allowManualLoad = true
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
internal fun ArticleEmbedBlock(block: ContentBlock.Embed) {
    ArticleVideoBlock(block = block)
}

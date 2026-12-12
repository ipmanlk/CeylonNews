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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.Span
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.ui.common.ArticleImage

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
    val viewportHeight = LocalView.current.height
    var nearViewport by remember(block.url) { mutableStateOf(viewportHeight <= 0) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp)
            .onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInWindow()
                val visible = viewportHeight <= 0 ||
                    (bounds.bottom >= 0f && bounds.top <= viewportHeight.toFloat())
                if (visible != nearViewport) nearViewport = visible
            }
    ) {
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
                if (nearViewport) {
                    ArticleImageSlot(block, imageModifier, imageReferer)
                } else {
                    Box(modifier = imageModifier.background(palette.borderLight))
                }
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
                if (nearViewport) {
                    ArticleImageSlot(block, imageModifier, imageReferer)
                } else {
                    Box(modifier = imageModifier.background(palette.borderLight))
                }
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

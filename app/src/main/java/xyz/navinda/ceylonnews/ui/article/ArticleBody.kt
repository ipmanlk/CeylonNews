package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.Span
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnText

/**
 * Renders the article's structured blocks. Every block uses the one body size
 * the reader chose, so headings and captions differ only in weight, colour and
 * margins, exactly like the stylesheet forces them to. Flowing prose is
 * justified; headings, list markers, captions and table cells stay ragged.
 */
@Composable
fun ArticleBody(
    blocks: List<ContentBlock>,
    bodyStyle: TextStyle,
    language: String?,
    modifier: Modifier = Modifier,
    onImageClick: (ContentBlock.Image) -> Unit = {},
    imageReferer: String? = null
) {
    val proseStyle = bodyStyle.readingProse(language)
    Column(modifier = modifier.fillMaxWidth()) {
        blocks.forEachIndexed { index, block ->
            ArticleBlock(
                block = block,
                bodyStyle = bodyStyle,
                proseStyle = proseStyle,
                onImageClick = onImageClick,
                imageReferer = imageReferer,
                previous = blocks.getOrNull(index - 1),
                next = blocks.getOrNull(index + 1),
                isFirst = index == 0
            )
        }
    }
}

@Composable
internal fun ArticleBlock(
    block: ContentBlock,
    bodyStyle: TextStyle,
    proseStyle: TextStyle,
    onImageClick: (ContentBlock.Image) -> Unit = {},
    imageReferer: String? = null,
    previous: ContentBlock? = null,
    next: ContentBlock? = null,
    isFirst: Boolean = false
) {
    when (block) {
        is ContentBlock.Paragraph ->
            ParagraphBlock(
                block.spans,
                proseStyle,
                bottomMargin = if (next is ContentBlock.Heading) 12.dp else 20.dp
            )

        is ContentBlock.Heading -> CnText(
            text = articleAnnotatedString(block.spans),
            style = bodyStyle.copy(fontWeight = FontWeight.W700),
            color = LocalCnColors.current.textMain,
            heading = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    top = when {
                        isFirst -> 0.dp
                        previous is ContentBlock.Divider -> 0.dp
                        previous is ContentBlock.Heading -> 8.dp
                        else -> 20.dp
                    },
                    bottom = 10.dp
                )
        )

        is ContentBlock.ListBlock -> ListBlock(
            block,
            bodyStyle,
            proseStyle,
            onImageClick,
            imageReferer
        )

        is ContentBlock.Quote -> QuoteBlock(
            block,
            bodyStyle,
            proseStyle,
            onImageClick,
            imageReferer
        )

        is ContentBlock.Divider -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 20.dp)
                .height(1.dp)
                .background(LocalCnColors.current.border)
        )

        is ContentBlock.Image -> ArticleImageBlock(block, bodyStyle, onImageClick, imageReferer)

        is ContentBlock.Table -> ArticleTableBlock(block, bodyStyle)

        is ContentBlock.Embed -> ArticleEmbedBlock(block)
    }
}

@Composable
private fun ParagraphBlock(
    spans: List<Span>,
    style: TextStyle,
    bottomMargin: Dp,
    italic: Boolean = false
) {
    val palette = LocalCnColors.current
    val face = if (italic) style.copy(fontStyle = FontStyle.Italic) else style
    CnText(
        text = articleAnnotatedString(spans),
        style = face,
        color = palette.textSecondary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = bottomMargin)
    )
}

@Composable
private fun ListBlock(
    block: ContentBlock.ListBlock,
    bodyStyle: TextStyle,
    proseStyle: TextStyle,
    onImageClick: (ContentBlock.Image) -> Unit = {},
    imageReferer: String? = null
) {
    val palette = LocalCnColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        block.items.forEachIndexed { index, item ->
            Row(modifier = Modifier.fillMaxWidth().padding(start = 24.dp)) {
                CnText(
                    text = if (block.ordered) "${index + 1}." else "•",
                    style = bodyStyle,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    item.forEachIndexed { childIndex, child ->
                        if (child is ContentBlock.Paragraph) {
                            ParagraphBlock(child.spans, proseStyle, bottomMargin = 0.dp)
                        } else {
                            ArticleBlock(
                                child,
                                bodyStyle,
                                proseStyle,
                                onImageClick,
                                imageReferer,
                                previous = item.getOrNull(childIndex - 1),
                                next = item.getOrNull(childIndex + 1),
                                isFirst = childIndex == 0
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuoteBlock(
    block: ContentBlock.Quote,
    bodyStyle: TextStyle,
    proseStyle: TextStyle,
    onImageClick: (ContentBlock.Image) -> Unit = {},
    imageReferer: String? = null
) {
    val palette = LocalCnColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .padding(vertical = 20.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(palette.accent)
        )
        Column(modifier = Modifier.padding(start = 16.dp)) {
            block.blocks.forEachIndexed { childIndex, child ->
                if (child is ContentBlock.Paragraph) {
                    ParagraphBlock(child.spans, proseStyle, bottomMargin = 0.dp, italic = true)
                } else {
                    ArticleBlock(
                        child,
                        bodyStyle.copy(fontStyle = FontStyle.Italic),
                        proseStyle.copy(fontStyle = FontStyle.Italic),
                        onImageClick,
                        imageReferer,
                        previous = block.blocks.getOrNull(childIndex - 1),
                        next = block.blocks.getOrNull(childIndex + 1),
                        isFirst = childIndex == 0
                    )
                }
            }
        }
    }
}

/**
 * Reading text stays start-aligned so Sinhala and Tamil never open the wide
 * word gaps that full justification creates with shaped scripts. High-quality
 * line breaking and locale-aware hyphenation remain on for the scripts that
 * support them.
 */
internal fun TextStyle.readingProse(language: String?): TextStyle = copy(
    textAlign = TextAlign.Start,
    hyphens = if (language == "si") Hyphens.None else Hyphens.Auto,
    lineBreak = LineBreak(
        strategy = LineBreak.Strategy.HighQuality,
        strictness = LineBreak.Strictness.Default,
        wordBreak = LineBreak.WordBreak.Default
    ),
    localeList = language?.let(::LocaleList) ?: this.localeList
)

package xyz.navinda.ceylonnews.ui.common.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnContentText
import xyz.navinda.ceylonnews.designsystem.tokens.withContentFont
import xyz.navinda.ceylonnews.ui.common.ArticleImage
import xyz.navinda.ceylonnews.ui.common.articleTimeLabel
import xyz.navinda.ceylonnews.ui.common.timeDisplay

/**
 * The opening package: one photograph-led story and the next three headlines.
 * The lead is deliberately not a pager, so every opening story is visible at a
 * glance; wide windows put the secondary headlines beside the lead.
 */
@Composable
internal fun HomeTopStories(
    items: List<FeedItem>,
    now: Long,
    readLabel: String,
    actionsLabel: String,
    sourceClickLabel: String,
    onOpenArticle: (String) -> Unit,
    onOpenMenu: (FeedItem) -> Unit,
    onOpenSource: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    resume: ResumeEntry? = null
) {
    if (items.isEmpty()) return
    val lead = items.first()
    val secondary = items.drop(1).take(3)
    val resumePercent = resume?.let { ((it.scroll * 100).toInt()).coerceIn(1, 99) }
    val resumeId = resume?.article?.id
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = CnSpacing.containerPadding,
                end = CnSpacing.containerPadding,
                top = 16.dp
            )
    ) {
        val wide = maxWidth >= 520.dp
        if (wide) {
            val gap = 24.dp
            val leadWidth = (maxWidth - gap) * 0.6f
            val secondaryWidth = (maxWidth - gap) * 0.4f
            Row(
                modifier = Modifier.height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(gap)
            ) {
                LeadStory(
                    item = lead,
                    now = now,
                    readLabel = readLabel,
                    actionsLabel = actionsLabel,
                    sourceClickLabel = sourceClickLabel,
                    onOpen = { onOpenArticle(lead.article.id) },
                    onLongPress = { onOpenMenu(lead) },
                    onOpenSource = onOpenSource,
                    resumePercent = resumePercent.takeIf { resumeId == lead.article.id },
                    wideWidth = leadWidth,
                    modifier = Modifier.width(leadWidth).fillMaxHeight()
                )
                Column(
                    modifier = Modifier.width(secondaryWidth).fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    secondary.forEachIndexed { index, item ->
                        if (index > 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp)
                                    .height(1.dp)
                                    .background(LocalCnColors.current.border)
                            )
                        }
                        SecondaryStory(
                            item = item,
                            now = now,
                            readLabel = readLabel,
                            actionsLabel = actionsLabel,
                            sourceClickLabel = sourceClickLabel,
                            showImage = false,
                            onOpen = { onOpenArticle(item.article.id) },
                            onLongPress = { onOpenMenu(item) },
                            onOpenSource = onOpenSource,
                            resumePercent = resumePercent.takeIf { resumeId == item.article.id }
                        )
                    }
                }
            }
        } else {
            Column {
                LeadStory(
                    item = lead,
                    now = now,
                    readLabel = readLabel,
                    actionsLabel = actionsLabel,
                    sourceClickLabel = sourceClickLabel,
                    onOpen = { onOpenArticle(lead.article.id) },
                    onLongPress = { onOpenMenu(lead) },
                    onOpenSource = onOpenSource,
                    resumePercent = resumePercent.takeIf { resumeId == lead.article.id }
                )
                if (secondary.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    secondary.forEachIndexed { index, item ->
                        if (index > 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(LocalCnColors.current.border)
                            )
                        }
                        SecondaryStory(
                            item = item,
                            now = now,
                            readLabel = readLabel,
                            actionsLabel = actionsLabel,
                            sourceClickLabel = sourceClickLabel,
                            showImage = true,
                            onOpen = { onOpenArticle(item.article.id) },
                            onLongPress = { onOpenMenu(item) },
                            onOpenSource = onOpenSource,
                            resumePercent = resumePercent.takeIf { resumeId == item.article.id }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LeadStory(
    item: FeedItem,
    now: Long,
    readLabel: String,
    actionsLabel: String,
    sourceClickLabel: String,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onOpenSource: (String, String) -> Unit,
    resumePercent: Int?,
    modifier: Modifier = Modifier,
    wideWidth: Dp? = null
) {
    val palette = LocalCnColors.current
    val article = item.article
    val content = LocalCnContentText.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .cnClickable(
                onClick = onOpen,
                role = Role.Button,
                pressedScale = 0.995f,
                onLongClick = onLongPress,
                onLongClickLabel = actionsLabel
            )
    ) {
        if (!article.imageUrl.isNullOrBlank()) {
            // Let the photograph absorb extra height when the headlines wrap.
            val imageSize = if (wideWidth == null) {
                Modifier.aspectRatio(16f / 9f)
            } else {
                Modifier.weight(1f).heightIn(min = wideWidth * 9 / 16)
            }
            ArticleImage(
                article.imageUrl,
                null,
                Modifier
                    .fillMaxWidth()
                    .then(imageSize)
                    .clip(CnShape.sm),
                placeholderCaption = "",
                referer = article.imageReferer
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
        CnText(
            text = article.title,
            style = CnType.leadTitle.withContentFont(content),
            color = palette.textMain,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(8.dp))
        HomeByline(
            item = item,
            now = now,
            readLabel = readLabel,
            sourceClickLabel = sourceClickLabel,
            onOpenSource = onOpenSource,
            resumePercent = resumePercent
        )
    }
}

@Composable
private fun SecondaryStory(
    item: FeedItem,
    now: Long,
    readLabel: String,
    actionsLabel: String,
    sourceClickLabel: String,
    showImage: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onOpenSource: (String, String) -> Unit,
    resumePercent: Int?,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    val article = item.article
    val content = LocalCnContentText.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .cnClickable(
                onClick = onOpen,
                role = Role.Button,
                pressedScale = 0.995f,
                onLongClick = onLongPress,
                onLongClickLabel = actionsLabel
            )
            .padding(vertical = if (showImage) 16.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            CnText(
                text = article.title,
                style = CnType.secondaryTitle.withContentFont(content),
                color = if (item.isRead) palette.textSecondary else palette.textMain,
                maxLines = if (showImage) 3 else 4,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(6.dp))
            HomeByline(
                item = item,
                now = now,
                readLabel = readLabel,
                sourceClickLabel = sourceClickLabel,
                onOpenSource = onOpenSource,
                resumePercent = resumePercent
            )
        }
        if (showImage && !article.imageUrl.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(16.dp))
            ArticleImage(
                article.imageUrl,
                null,
                Modifier
                    .width(104.dp)
                    .height(78.dp)
                    .clip(CnShape.sm),
                placeholderCaption = "",
                referer = article.imageReferer
            )
        }
    }
}

@Composable
internal fun HomeByline(
    item: FeedItem,
    now: Long,
    readLabel: String,
    sourceClickLabel: String,
    onOpenSource: ((String, String) -> Unit)?,
    modifier: Modifier = Modifier,
    resumePercent: Int? = null
) {
    val palette = LocalCnColors.current
    val article = item.article
    Column(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CnText(
                text = article.sourceName,
                style = CnType.sourceLabel,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = (
                    if (onOpenSource != null) {
                        Modifier.cnClickable(
                            onClick = { onOpenSource(article.sourceId, article.sourceName) },
                            role = Role.Button,
                            onClickLabel = sourceClickLabel,
                            pressedScale = 1f
                        )
                    } else {
                        Modifier
                    }
                    ).weight(1f, fill = false)
            )
            CnText(
                text = "•",
                style = CnType.textSm,
                color = palette.textMuted
            )
            CnText(
                text = articleTimeLabel(article.timeDisplay(), now),
                style = CnType.textSm,
                color = palette.textMuted,
                maxLines = 1
            )
            if (item.isRead && resumePercent == null) {
                CnIcon(
                    icon = PhosphorIcons.checkCircle,
                    contentDescription = readLabel,
                    size = 14.dp,
                    tint = palette.textSecondary
                )
            }
        }
        if (resumePercent != null) {
            Spacer(modifier = Modifier.height(2.dp))
            CnText(
                text = stringResource(R.string.home_resume_percent, resumePercent),
                style = CnType.textSm.copy(fontWeight = FontWeight.Medium),
                color = palette.accent
            )
        }
    }
}

/** The sentence-case section heading used between the front page bands. */
@Composable
internal fun HomeSectionHeading(text: String, modifier: Modifier = Modifier) {
    CnText(
        text = text,
        style = CnType.homeSection,
        color = LocalCnColors.current.textMain,
        heading = true,
        modifier = modifier.padding(
            start = CnSpacing.containerPadding,
            end = CnSpacing.containerPadding,
            top = 24.dp,
            bottom = 8.dp
        )
    )
}

/** A hairline between the front-page bands, aligned to the content gutters. */
@Composable
internal fun HomeRule(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(LocalCnColors.current.border)
    )
}

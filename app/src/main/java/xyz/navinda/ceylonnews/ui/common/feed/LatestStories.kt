package xyz.navinda.ceylonnews.ui.common.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnSkeletonBox
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnContentText
import xyz.navinda.ceylonnews.designsystem.tokens.withContentFont
import xyz.navinda.ceylonnews.ui.common.ArticleImage

/**
 * The flat river below the front page package. There is no card shell here:
 * a headline, one line of attribution and a small thumbnail separated by a
 * hairline. Compact density tightens the same row rather than switching to a
 * different card language.
 */
@Composable
internal fun LatestStory(
    item: FeedItem,
    now: Long,
    readLabel: String,
    actionsLabel: String,
    sourceClickLabel: String,
    dense: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onOpenSource: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    val article = item.article
    val content = LocalCnContentText.current
    val side = if (dense) 64.dp else 72.dp
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .cnClickable(
                    onClick = onOpen,
                    role = Role.Button,
                    pressedScale = 0.995f,
                    onLongClick = onLongPress,
                    onLongClickLabel = actionsLabel
                )
                .padding(
                    start = CnSpacing.containerPadding,
                    end = CnSpacing.containerPadding,
                    top = if (dense) 10.dp else 14.dp,
                    bottom = if (dense) 10.dp else 14.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                CnText(
                    text = article.title,
                    style = CnType.latestTitle.withContentFont(content),
                    color = if (item.isRead) palette.textSecondary else palette.textMain,
                    maxLines = if (dense) 2 else 3,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                HomeByline(
                    item = item,
                    now = now,
                    readLabel = readLabel,
                    sourceClickLabel = sourceClickLabel,
                    onOpenSource = onOpenSource
                )
            }
            if (!article.imageUrl.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(12.dp))
                ArticleImage(
                    article.imageUrl,
                    null,
                    Modifier
                        .size(side)
                        .clip(CnShape.sm),
                    placeholderCaption = "",
                    referer = article.imageReferer
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CnSpacing.containerPadding)
                .height(1.dp)
                .background(palette.border)
        )
    }
}

/** The same row geometry while a paged story has not arrived yet. */
@Composable
internal fun LatestStoryPlaceholder(
    dense: Boolean,
    modifier: Modifier = Modifier
) {
    val side = if (dense) 64.dp else 72.dp
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = CnSpacing.containerPadding,
                vertical = if (dense) 10.dp else 14.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            CnSkeletonBox(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .height(16.dp),
                shape = CnShape.skeletonBar
            )
            Spacer(modifier = Modifier.height(8.dp))
            CnSkeletonBox(
                modifier = Modifier
                    .width(120.dp)
                    .height(11.dp),
                shape = CnShape.skeletonBar
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        CnSkeletonBox(
            modifier = Modifier.size(side),
            shape = CnShape.sm
        )
    }
}

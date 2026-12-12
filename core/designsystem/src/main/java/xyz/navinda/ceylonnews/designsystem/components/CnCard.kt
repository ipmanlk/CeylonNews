package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnContentText
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow
import xyz.navinda.ceylonnews.designsystem.tokens.withContentFont

/**
 * The circled check that marks a read story. Every feed card puts it at the
 * trailing edge of its metadata line, and the localized label is carried by the
 * icon's description rather than as visible text.
 */
@Composable
internal fun CnReadMark(readLabel: String, tint: Color) {
    CnIcon(
        icon = PhosphorIcons.checkCircle,
        contentDescription = readLabel,
        size = 16.dp,
        tint = tint
    )
}

/**
 * The large lead card: a 280 dp image with the dark overlay, a source badge in
 * the top corner and the headline over the image. No ripple; it shrinks while
 * pressed. Hover effects are not ported because touch devices have no hover.
 * Every card title takes the custom-font family, so one switch on the settings
 * screen reaches the whole feed. The height is a minimum: the card grows with
 * font scale, and the line caps (title 3, excerpt 2, meta 1) bound that growth.
 */
@Composable
fun CnCardHero(
    title: String,
    source: String,
    meta: String,
    image: (@Composable BoxScope.() -> Unit)?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    excerpt: String? = null,
    isRead: Boolean = false,
    readLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onSourceClick: (() -> Unit)? = null,
    sourceClickLabel: String? = null
) {
    val palette = LocalCnColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 260.dp)
            .cnShadow(CnShadows.sm, CnShape.xl)
            .background(palette.card, CnShape.xl)
            .clip(CnShape.xl)
            .border(1.dp, palette.border, CnShape.xl)
            .cnClickable(
                onClick = onClick,
                role = Role.Button,
                pressedScale = 0.99f,
                animationSpec = CnMotion.tween(CnMotion.cardPressMs),
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel
            ),
        contentAlignment = Alignment.TopStart
    ) {
        if (image != null) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(palette.borderLight),
                content = image
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(CnColors.heroOverlayBrush(palette))
            )
        }
        val textColor = when {
            image == null -> palette.textMain
            isRead -> palette.heroMeta
            else -> palette.onAccent
        }
        val secondaryColor = if (image == null) palette.textSecondary else palette.heroMeta
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp, top = 80.dp)
        ) {
            CnText(
                text = title,
                style = CnType.heroTitle.withContentFont(LocalCnContentText.current),
                color = textColor,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (!excerpt.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(CnSpacing.sm))
                CnText(
                    text = excerpt.trim(),
                    style = CnType.textSm,
                    color = secondaryColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CnSpacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CnText(
                    text = meta,
                    style = CnType.textSm,
                    color = secondaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isRead && !readLabel.isNullOrBlank()) {
                    CnReadMark(readLabel = readLabel, tint = secondaryColor)
                }
            }
        }
        CnBadge(
            text = source,
            solid = true,
            modifier = Modifier.padding(16.dp),
            onClick = onSourceClick,
            onClickLabel = sourceClickLabel
        )
    }
}

/**
 * The standard feed card: a fixed thumbnail beside a bounded text column. The
 * source and metadata form a compact byline inside that column, so long source
 * names stay readable without creating a separate footer section.
 */
@Composable
fun CnCardStandard(
    title: String,
    source: String,
    meta: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    image: (@Composable BoxScope.() -> Unit)? = null,
    excerpt: String? = null,
    excerptAnnotated: AnnotatedString? = null,
    isRead: Boolean = false,
    readLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onSourceClick: (() -> Unit)? = null,
    sourceClickLabel: String? = null,
    metaSecondary: String? = null
) {
    val palette = LocalCnColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .cnShadow(CnShadows.sm, CnShape.lg)
            .background(palette.card, CnShape.lg)
            .clip(CnShape.lg)
            .border(1.dp, palette.border, CnShape.lg)
            .cnClickable(
                onClick = onClick,
                role = Role.Button,
                pressedScale = 0.99f,
                animationSpec = CnMotion.tween(CnMotion.cardPressMs),
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel
            )
            .padding(CnSpacing.cardPadding)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(CnSpacing.standardGap),
            verticalAlignment = Alignment.Top
        ) {
            if (image != null) {
                CnImageSlot(
                    modifier = Modifier
                        .width(110.dp)
                        .fillMaxHeight()
                        .clip(CnShape.md)
                        .background(palette.borderLight),
                    content = { image() }
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 110.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    CnText(
                        text = title,
                        style = CnType.standardTitle.withContentFont(LocalCnContentText.current),
                        color = if (isRead) palette.textSecondary else palette.textMain,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    val markedExcerpt = excerptAnnotated?.takeIf { it.text.isNotBlank() }
                        ?: excerpt?.takeIf { it.isNotBlank() }?.trim()?.let { AnnotatedString(it) }
                    if (markedExcerpt != null) {
                        Spacer(modifier = Modifier.height(CnSpacing.sm))
                        CnText(
                            text = markedExcerpt,
                            style = CnType.textSm,
                            color = palette.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.height(CnSpacing.sm))
                CnStandardByline(
                    source = source,
                    meta = meta,
                    metaSecondary = metaSecondary,
                    isRead = isRead,
                    readLabel = readLabel,
                    onSourceClick = onSourceClick,
                    sourceClickLabel = sourceClickLabel
                )
            }
        }
    }
}

/**
 * The compact card: a 64 dp thumbnail with the headline and a
 * "source - recency" line. It can take a trailing slot, which the saved list
 * uses for its bookmark button.
 */
@Composable
fun CnCardCompact(
    title: String,
    meta: String,
    image: @Composable BoxScope.() -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    isRead: Boolean = false,
    readLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    metaSecondary: String? = null,
    selected: Boolean = false,
    flat: Boolean = false
) {
    val palette = LocalCnColors.current
    val surface = if (flat) {
        Modifier
            .background(
                if (selected) palette.accentLight else Color.Transparent,
                CnShape.lg
            )
            .clip(CnShape.lg)
    } else {
        Modifier
            .cnShadow(CnShadows.sm, CnShape.lg)
            .background(palette.card, CnShape.lg)
            .clip(CnShape.lg)
            .border(1.dp, if (selected) palette.accent else palette.border, CnShape.lg)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(surface)
            .cnClickable(
                onClick = onClick,
                role = Role.Button,
                pressedScale = 0.99f,
                animationSpec = CnMotion.tween(CnMotion.cardPressMs),
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel
            )
            .semantics { this.selected = selected }
            .padding(
                horizontal = if (flat) 0.dp else CnSpacing.cardPadding,
                vertical = if (flat) CnSpacing.sm else CnSpacing.cardPadding
            ),
        horizontalArrangement = Arrangement.spacedBy(CnSpacing.compactGap),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CnShape.sm)
                .background(palette.borderLight),
            content = image
        )
        Column(modifier = Modifier.weight(1f)) {
            CnText(
                text = title,
                style = CnType.compactTitle.withContentFont(LocalCnContentText.current),
                color = if (isRead) palette.textSecondary else palette.textMain,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(CnSpacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CnSpacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CnText(
                    text = meta,
                    style = CnType.textXs,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isRead && !readLabel.isNullOrBlank()) {
                    CnReadMark(readLabel = readLabel, tint = palette.textSecondary)
                }
            }
            if (!metaSecondary.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(CnSpacing.xs))
                CnText(
                    text = metaSecondary,
                    style = CnType.textXs,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            trailing()
        }
    }
}

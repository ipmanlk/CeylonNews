package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnContentText
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow
import xyz.navinda.ceylonnews.designsystem.tokens.withContentFont

/** A circled check that marks a read story without adding visible text. */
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

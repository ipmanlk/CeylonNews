package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcon
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/** One destination in the primary navigation: an icon and its label. */
@Immutable
data class CnNavItem(val icon: PhosphorIcon, val label: String)

/**
 * A single navigation destination. The active item turns accent and swaps to
 * the fill weight; its icon shrinks slightly while pressed and the label stays
 * on one line. An [indicator] paints the soft accent surface behind the active
 * item, which the rail uses to mark it from further away.
 */
@Composable
fun CnNavItem(
    item: CnNavItem,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    indicator: Boolean = false,
    showBadge: Boolean = false,
    horizontalPadding: Dp = 16.dp
) {
    val palette = LocalCnColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val tint = if (active) palette.accent else palette.textSecondary
    val surface = if (indicator && active) {
        Modifier.background(palette.accentLight, CnShape.full)
    } else {
        Modifier
    }
    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(CnShape.full)
            .then(surface)
            .semantics { selected = active }
            .cnClickable(
                onClick = onClick,
                role = Role.Tab,
                onClickLabel = item.label,
                pressedScale = 1f,
                interactionSource = interactionSource
            )
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            CnIcon(
                icon = item.icon,
                contentDescription = null,
                modifier = Modifier.pressScale(
                    interactionSource,
                    pressedScale = 0.9f,
                    animationSpec = CnMotion.tween(CnMotion.navPressMs)
                ),
                fill = active,
                size = 24.dp,
                tint = tint
            )
            if (showBadge) {
                Box(
                    modifier = Modifier
                        .testTag("navItem.badge")
                        .size(8.dp)
                        .clip(CnShape.full)
                        .background(palette.accent)
                )
            }
        }
        CnText(
            text = item.label,
            style = CnType.navLabel,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

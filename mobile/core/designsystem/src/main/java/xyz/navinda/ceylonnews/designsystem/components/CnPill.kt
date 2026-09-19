package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/**
 * A source filter pill. It has no ripple; the border and text turn accent while
 * it is pressed and the selected pill inverts to the main text colour. The
 * tappable area is at least 48 dp tall while the visible pill keeps its size.
 */
@Composable
fun CnPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null
) {
    val palette = LocalCnColors.current
    val background = if (selected) palette.textMain else palette.card
    val contentColor = if (selected) palette.card else palette.textSecondary
    val borderColor = if (selected) palette.textMain else palette.border
    val isSelected = selected
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .cnClickable(
                onClick = onClick,
                role = Role.Button,
                pressedScale = 0.99f,
                animationSpec = CnMotion.tween(CnMotion.pillMs),
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel
            )
            .semantics { this.selected = isSelected },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(CnShape.full)
                .background(background)
                .border(1.dp, borderColor, CnShape.full)
                .padding(horizontal = 18.dp, vertical = 10.dp)
        ) {
            CnText(
                text = text,
                style = CnType.pill,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

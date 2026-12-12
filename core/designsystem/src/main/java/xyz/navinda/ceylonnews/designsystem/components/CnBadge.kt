package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.util.Locale
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/**
 * A small uppercase source badge. The outline version sits on the accent-tinted
 * background used on cards; the solid version is drawn directly on the accent
 * colour for hero images.
 */
@Composable
fun CnBadge(
    text: String,
    modifier: Modifier = Modifier,
    solid: Boolean = false,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null
) {
    val palette = LocalCnColors.current
    val background = if (solid) palette.accentStrong else palette.accentLight
    val contentColor = if (solid) palette.onAccent else palette.accent
    val clickModifier = if (onClick != null) {
        Modifier
            .testTag("sourceBadge")
            .cnClickable(
                onClick = onClick,
                role = Role.Button,
                onClickLabel = onClickLabel,
                pressedScale = 1f
            )
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .clip(CnShape.badge)
            .background(background)
            .then(clickModifier)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        CnText(
            text = text.uppercase(Locale.ROOT),
            style = if (solid) CnType.badgeSolid else CnType.badge,
            color = contentColor,
            maxLines = 1
        )
    }
}

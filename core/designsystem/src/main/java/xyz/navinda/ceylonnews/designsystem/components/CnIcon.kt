package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcon

/**
 * Draws one Phosphor icon, tinted to the active palette. The fill weight is used
 * only when the icon ships one; otherwise the regular glyph is drawn. A
 * directional icon (an arrow or a caret) is mirrored in a right-to-left layout.
 */
@Composable
fun CnIcon(
    icon: PhosphorIcon,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    fill: Boolean = false,
    size: Dp = 24.dp,
    tint: Color = LocalCnColors.current.textMuted,
    autoMirror: Boolean = false
) {
    val mirror = autoMirror && LocalLayoutDirection.current == LayoutDirection.Rtl
    Image(
        painter = painterResource(if (fill && icon.hasFill) icon.fillRes else icon.regularRes),
        contentDescription = contentDescription,
        modifier = modifier
            .size(size)
            .then(if (mirror) Modifier.scale(scaleX = -1f, scaleY = 1f) else Modifier),
        colorFilter = ColorFilter.tint(tint)
    )
}

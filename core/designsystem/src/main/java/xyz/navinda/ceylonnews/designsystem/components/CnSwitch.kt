package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow

/**
 * The app's switch: a 52 x 30 dp track with a 24 dp thumb that slides 22 dp.
 * It has no ripple; the thumb and track animate over the shared curve and the
 * whole control meets the 48 dp touch target through its surrounding box.
 */
@Composable
fun CnSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val palette = LocalCnColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 0.dp,
        animationSpec = CnMotion.tween(CnMotion.switchMs),
        label = "switchThumb"
    )
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .let { base ->
                if (onCheckedChange == null) {
                    base
                } else {
                    base.toggleable(
                        value = checked,
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        role = Role.Switch,
                        onValueChange = onCheckedChange
                    )
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 52.dp, height = 30.dp)
                .clip(CnShape.full)
                .background(if (checked) palette.accent else palette.border)
        ) {
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(x = (3.dp + thumbOffset).roundToPx(), y = 3.dp.roundToPx())
                    }
                    .size(24.dp)
                    .cnShadow(CnShadows.sm, CircleShape)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

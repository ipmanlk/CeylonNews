package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion

/**
 * Shrinks the element while it is pressed, matching the stylesheet's `:active`
 * scale. The animation is driven by the press interaction source so it can share
 * one with the click handler.
 */
@Composable
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.98f,
    animationSpec: FiniteAnimationSpec<Float> = CnMotion.tween(CnMotion.pressMs)
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = animationSpec,
        label = "pressScale"
    )
    // The layer exists only while the press animation is moving. A card at
    // rest draws straight into its parent instead of through a render node.
    val scaled by remember { derivedStateOf { scale != 1f } }
    return if (scaled) {
        graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    } else {
        this
    }
}

/**
 * Makes the element tappable without a ripple. Press feedback comes from the
 * press scale, and the semantics carry the role and label so screen readers can
 * still announce it. A long-press handler turns the same element into a
 * combined target with its own accessibility label.
 */
@Composable
fun Modifier.cnClickable(
    onClick: () -> Unit,
    enabled: Boolean = true,
    role: Role? = null,
    onClickLabel: String? = null,
    pressedScale: Float = 0.98f,
    animationSpec: FiniteAnimationSpec<Float> = CnMotion.tween(CnMotion.pressMs),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null
): Modifier {
    val scaled = pressScale(
        interactionSource = interactionSource,
        pressedScale = pressedScale,
        animationSpec = animationSpec
    )
    return if (onLongClick != null) {
        scaled.combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = role,
            onClickLabel = onClickLabel,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            onClick = onClick
        )
    } else {
        scaled.clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = role,
            onClickLabel = onClickLabel,
            onClick = onClick
        )
    }
}

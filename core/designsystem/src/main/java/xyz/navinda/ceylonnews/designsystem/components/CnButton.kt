package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import xyz.navinda.ceylonnews.designsystem.LocalCnBlurEnabled
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcon
import xyz.navinda.ceylonnews.designsystem.tokens.CnAlpha
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/** The visual treatment of a button. */
enum class CnButtonVariant {
    /** Filled with the accent colour. */
    Primary,

    /** Transparent with a border, turning accent while pressed. */
    Outline,

    /** A red outline for destructive actions. */
    DangerOutline,

    /** A neutral outline for the contact link. */
    ContactOutline
}

/** The two button sizes. */
enum class CnButtonSize {
    /** The default 14 x 24 dp padding. */
    Normal,

    /** The 18 x 32 dp padding used by "Read Original". */
    Large
}

/**
 * The app's button. It paints the variant's colours, shrinks while pressed and
 * never shows a ripple. The content slot lets a caller add a leading or trailing
 * icon; use [CnButton] with text for the common case.
 */
@Composable
fun CnButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: CnButtonVariant = CnButtonVariant.Primary,
    size: CnButtonSize = CnButtonSize.Normal,
    autoWidth: Boolean = false,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val palette = LocalCnColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shape = if (size == CnButtonSize.Large) CnShape.lg else CnShape.md
    val background = if (variant == CnButtonVariant.Primary) palette.accent else Color.Transparent
    val borderColor = when (variant) {
        CnButtonVariant.Primary -> Color.Transparent
        CnButtonVariant.Outline -> if (pressed) palette.accent else palette.border
        CnButtonVariant.DangerOutline -> CnColors.Danger
        CnButtonVariant.ContactOutline -> palette.border
    }
    val horizontal = if (size == CnButtonSize.Large) 32.dp else 24.dp
    val vertical = if (size == CnButtonSize.Large) 18.dp else 14.dp

    Box(
        modifier = modifier
            .then(if (autoWidth) Modifier else Modifier.fillMaxWidth())
            .defaultMinSize(minHeight = 48.dp)
            .cnClickable(
                onClick = onClick,
                enabled = enabled,
                role = Role.Button,
                pressedScale = 0.98f,
                animationSpec = CnMotion.tween(CnMotion.buttonPressMs),
                interactionSource = interactionSource
            )
            .clip(shape)
            // The dim is outside the fill and border so disabling the button
            // fades the whole control, not only its label.
            .alpha(if (enabled) 1f else CnAlpha.disabled)
            .background(background)
            .border(width = 2.dp, color = borderColor, shape = shape),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.padding(horizontal = horizontal, vertical = vertical),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
        if (variant == CnButtonVariant.Primary && pressed) {
            // The stylesheet darkens the fill while pressed; a black wash over the
            // accent gives the same effect without changing the token.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.05f))
            )
        }
    }
}

/** A button whose only content is a centred label. */
@Composable
fun CnButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: CnButtonVariant = CnButtonVariant.Primary,
    size: CnButtonSize = CnButtonSize.Normal,
    autoWidth: Boolean = false,
    enabled: Boolean = true
) {
    val palette = LocalCnColors.current
    val contentColor = when (variant) {
        CnButtonVariant.Primary -> palette.onAccent
        CnButtonVariant.Outline, CnButtonVariant.ContactOutline -> palette.textMain
        CnButtonVariant.DangerOutline -> CnColors.Danger
    }
    CnButton(
        onClick = onClick,
        modifier = modifier,
        variant = variant,
        size = size,
        autoWidth = autoWidth,
        enabled = enabled
    ) {
        CnText(
            text = text,
            style = if (size == CnButtonSize.Large) CnType.buttonLarge else CnType.button,
            color = contentColor,
            maxLines = 1
        )
    }
}

/**
 * A circular icon button. It is 44 dp so it matches the stylesheet, and its
 * touch target reaches the 48 dp minimum through the surrounding padding.
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
fun CnIconButton(
    icon: PhosphorIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    tint: Color = LocalCnColors.current.textMain,
    background: Color = LocalCnColors.current.card,
    borderColor: Color = LocalCnColors.current.border,
    fill: Boolean = false,
    pressedScale: Float = 0.95f,
    hazeState: HazeState? = null,
    autoMirror: Boolean = false
) {
    val shape = RoundedCornerShape(percent = 50)
    val blurEnabled = LocalCnBlurEnabled.current
    val surface = if (blurEnabled && hazeState != null) {
        Modifier.hazeEffect(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = background,
                tints = listOf(HazeTint(color = background, blendMode = BlendMode.SrcOver)),
                blurRadius = 20.dp
            )
        ) {
            inputScale = HazeInputScale.Fixed(0.5f)
        }
    } else {
        Modifier.background(background)
    }
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .cnClickable(
                onClick = onClick,
                role = Role.Button,
                pressedScale = pressedScale,
                animationSpec = CnMotion.tween(CnMotion.pressMs)
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(shape)
                .then(surface)
                .border(1.dp, borderColor, shape),
            contentAlignment = Alignment.Center
        ) {
            CnIcon(
                icon = icon,
                contentDescription = contentDescription,
                fill = fill,
                size = 24.dp,
                tint = tint,
                autoMirror = autoMirror
            )
        }
    }
}

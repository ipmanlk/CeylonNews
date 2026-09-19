package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcon
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnAlpha
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow

/**
 * One row in a settings card: an optional accent icon box, a label, an optional
 * trailing value and a caret for rows that open something. Rows are separated
 * by a hairline; the card turns the last one off.
 */
@Composable
fun CnSettingRow(
    label: String,
    modifier: Modifier = Modifier,
    icon: PhosphorIcon? = null,
    iconTint: Color = LocalCnColors.current.accent,
    value: String? = null,
    showCaret: Boolean = false,
    showDivider: Boolean = true,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    toggleChecked: Boolean? = null,
    onToggleChange: ((Boolean) -> Unit)? = null
) {
    val palette = LocalCnColors.current
    require((toggleChecked == null) == (onToggleChange == null)) {
        "toggleChecked and onToggleChange must be provided together"
    }
    val rowModifier = if (toggleChecked != null && onToggleChange != null) {
        Modifier.toggleable(
            value = toggleChecked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onToggleChange
        )
    } else if (onClick != null) {
        Modifier.cnClickable(
            onClick = onClick,
            enabled = enabled,
            role = Role.Button,
            onClickLabel = label,
            pressedScale = 1f
        )
    } else {
        Modifier
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = rowModifier
                .fillMaxWidth()
                .alpha(if (enabled) 1f else CnAlpha.disabled)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                SettingIcon(icon = icon, tint = iconTint)
                Spacer(modifier = Modifier.width(12.dp))
            }
            CnText(
                text = label,
                style = CnType.settingLabel,
                color = palette.textMain,
                modifier = Modifier.weight(1f)
            )
            if (value != null) {
                CnText(text = value, style = CnType.textSm, color = palette.textSecondary)
            }
            if (showCaret) {
                Spacer(modifier = Modifier.width(8.dp))
                CnIcon(
                    icon = PhosphorIcons.caretRight,
                    contentDescription = null,
                    size = 20.dp,
                    tint = palette.textMuted,
                    autoMirror = true
                )
            }
            if (toggleChecked != null || trailing != null) {
                Spacer(modifier = Modifier.width(8.dp))
                if (toggleChecked != null) {
                    CnSwitch(
                        checked = toggleChecked,
                        onCheckedChange = null,
                        enabled = enabled
                    )
                } else {
                    trailing?.invoke()
                }
            }
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(palette.border)
            )
        }
    }
}

/** The 36 dp accent-tinted box that holds a settings icon. */
@Composable
private fun SettingIcon(icon: PhosphorIcon, tint: Color) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CnShape.sm)
            .background(LocalCnColors.current.accentLight),
        contentAlignment = Alignment.Center
    ) {
        CnIcon(icon = icon, contentDescription = null, size = 20.dp, tint = tint)
    }
}

/**
 * A card that groups settings rows. The rows draw their own dividers, so this
 * only supplies the rounded, bordered surface.
 */
@Composable
fun CnSettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val palette = LocalCnColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .cnShadow(
                shadow = xyz.navinda.ceylonnews.designsystem.tokens.CnShadows.sm,
                shape = CnShape.lg
            )
            .background(palette.card, CnShape.lg)
            .padding(
                horizontal = CnSpacing.cardPadding,
                vertical = CnSpacing.settingsCardPaddingVertical
            ),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        content()
    }
}

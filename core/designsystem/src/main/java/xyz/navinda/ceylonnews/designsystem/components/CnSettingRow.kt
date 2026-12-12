package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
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
 * trailing value and a caret for rows that open something. A value that cannot
 * sit beside the label moves onto a second line, so a long translated value
 * never squeezes the label away. Rows are separated by a hairline; the card
 * turns the last one off.
 */
@Composable
fun CnSettingRow(
    label: String,
    modifier: Modifier = Modifier,
    icon: PhosphorIcon? = null,
    iconTint: Color = LocalCnColors.current.textSecondary,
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
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = rowModifier
                .fillMaxWidth()
                .alpha(if (enabled) 1f else CnAlpha.disabled)
                .defaultMinSize(minHeight = CnSpacing.touchTarget)
        ) {
            val valueBudget = maxWidth * VALUE_BUDGET_FRACTION
            val valueOverflows = remember(value, valueBudget, density, measurer) {
                if (value == null) {
                    false
                } else {
                    val layout = measurer.measure(
                        text = AnnotatedString(value),
                        style = CnType.textSm,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                        constraints = with(density) {
                            Constraints(maxWidth = valueBudget.roundToPx())
                        }
                    )
                    layout.hasVisualOverflow
                }
            }
            val stacked = value != null &&
                (valueOverflows || value.length > SINGLE_LINE_VALUE_MAX_LENGTH)
            if (stacked) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = CnSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SettingIconSlot(icon = icon, tint = iconTint)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CnText(
                                text = label,
                                style = CnType.settingLabel,
                                color = palette.textMain,
                                modifier = Modifier.weight(1f)
                            )
                            if (showCaret) {
                                SettingCaret()
                            }
                        }
                        CnText(
                            text = value.orEmpty(),
                            style = CnType.textSm,
                            color = palette.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    SettingEnd(
                        toggleChecked = toggleChecked,
                        enabled = enabled,
                        trailing = trailing
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SettingIconSlot(icon = icon, tint = iconTint)
                    CnText(
                        text = label,
                        style = CnType.settingLabel,
                        color = palette.textMain,
                        modifier = Modifier.weight(1f)
                    )
                    if (value != null) {
                        CnText(
                            text = value,
                            style = CnType.textSm,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = valueBudget)
                        )
                    }
                    if (showCaret) {
                        SettingCaret()
                    }
                    SettingEnd(
                        toggleChecked = toggleChecked,
                        enabled = enabled,
                        trailing = trailing
                    )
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

/**
 * A single-choice row shared by settings and sorting dialogs. The active choice
 * keeps the accent colour and a checkmark, and reads as a selected radio button
 * to screen readers.
 */
@Composable
fun CnChoiceRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val palette = LocalCnColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = CnSpacing.touchTarget)
            .semantics { this.selected = selected }
            .cnClickable(
                onClick = onClick,
                enabled = enabled,
                role = Role.RadioButton,
                onClickLabel = label,
                pressedScale = 1f
            )
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CnText(
            text = label,
            style = CnType.settingLabel,
            color = if (selected) palette.accent else palette.textMain,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            CnIcon(
                icon = PhosphorIcons.checkCircle,
                contentDescription = null,
                size = 20.dp,
                tint = palette.accent
            )
        }
    }
}

/** A bare icon in a fixed alignment column, so rows read as one list. */
@Composable
private fun SettingIconSlot(icon: PhosphorIcon?, tint: Color) {
    if (icon != null) {
        Box(
            modifier = Modifier.size(28.dp),
            contentAlignment = Alignment.Center
        ) {
            CnIcon(icon = icon, contentDescription = null, size = 22.dp, tint = tint)
        }
        Spacer(modifier = Modifier.width(12.dp))
    }
}

/** The caret that marks a row opening another screen or dialog. */
@Composable
private fun SettingCaret() {
    Spacer(modifier = Modifier.width(8.dp))
    CnIcon(
        icon = PhosphorIcons.caretRight,
        contentDescription = null,
        size = 20.dp,
        tint = LocalCnColors.current.textMuted,
        autoMirror = true
    )
}

/** The switch or custom content at the end of a row. */
@Composable
private fun SettingEnd(
    toggleChecked: Boolean?,
    enabled: Boolean,
    trailing: (@Composable () -> Unit)?
) {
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
                shadow = CnShadows.sm,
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

/** The share of a row the value may take before it moves to its own line. */
private const val VALUE_BUDGET_FRACTION = 0.55f

/** A value this long always takes the second line, even before it is laid out. */
private const val SINGLE_LINE_VALUE_MAX_LENGTH = 32

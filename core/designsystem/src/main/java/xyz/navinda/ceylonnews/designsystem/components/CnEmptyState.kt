package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcon
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/**
 * The centred message shown when a list has nothing in it. It can carry a large
 * muted icon, a second line and an outline action button.
 */
@Composable
fun CnEmptyState(
    message: String,
    modifier: Modifier = Modifier,
    icon: PhosphorIcon? = null,
    iconSize: Dp = 56.dp,
    subMessage: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val palette = LocalCnColors.current
    Column(
        modifier = modifier
            .padding(horizontal = 20.dp, vertical = 60.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            CnIcon(
                icon = icon,
                contentDescription = null,
                size = iconSize,
                tint = palette.textMuted.copy(alpha = 0.6f)
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
        CnText(
            text = message,
            style = CnType.emptyState,
            color = palette.textMuted,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        if (subMessage != null) {
            Spacer(modifier = Modifier.height(8.dp))
            CnText(
                text = subMessage,
                style = CnType.textSm,
                color = palette.textMuted,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.height(24.dp))
            CnButton(
                text = actionLabel,
                onClick = onAction,
                variant = CnButtonVariant.Outline,
                autoWidth = true
            )
        }
    }
}

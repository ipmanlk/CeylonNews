package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow

/**
 * A theme-aware offline notice. The app shell anchors it above the bottom bar.
 */
@Composable
fun CnOfflineBanner(
    visible: Boolean,
    modifier: Modifier = Modifier,
    message: String = "You are offline. Showing cached content."
) {
    val palette = LocalCnColors.current
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(CnMotion.toastMs)) +
            slideInVertically(tween(CnMotion.toastMs)) { height -> height },
        exit = fadeOut(tween(CnMotion.toastMs)) +
            slideOutVertically(tween(CnMotion.toastMs)) { height -> height }
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 360.dp)
                .cnShadow(CnShadows.md, CnShape.lg)
                .clip(CnShape.lg)
                .background(palette.card)
                .border(1.dp, palette.border, CnShape.lg)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
        ) {
            CnIcon(
                icon = PhosphorIcons.wifiSlash,
                contentDescription = null,
                size = 20.dp,
                tint = palette.accent
            )
            CnText(text = message, style = CnType.offlineBanner, color = palette.textMain)
        }
    }
}

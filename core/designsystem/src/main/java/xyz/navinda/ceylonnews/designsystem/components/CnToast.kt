package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/**
 * A short-lived message pill. The caller positions it above the bottom bar; it
 * fades in and rises a little, and fades out the same way.
 */
@Composable
fun CnToast(
    message: String,
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(CnMotion.toastMs)) +
            slideInVertically(tween(CnMotion.toastMs)) { height -> height / 2 },
        exit = fadeOut(tween(CnMotion.toastMs)) +
            slideOutVertically(tween(CnMotion.toastMs)) { height -> height / 2 }
    ) {
        androidx.compose.foundation.layout.Box(
            modifier = modifier
                .widthIn(max = 360.dp)
                .clip(CnShape.full)
                .background(palette.textMain)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            CnText(
                text = message,
                style = CnType.toast,
                color = palette.card,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}

package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.util.Locale
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/** Whether the article voice is idle, speaking or held. */
enum class ListenState {
    Idle,
    Playing,
    Paused
}

/** The voice locale for a content code, falling back to English. */
fun ttsLocale(code: String?): Locale = when (code) {
    "si" -> Locale.forLanguageTag("si")
    "ta" -> Locale.forLanguageTag("ta")
    else -> Locale.ENGLISH
}

/**
 * One labeled listen control: the pill says what the action does, and the stop
 * control joins it only while speech is active. A single bar is easier to
 * reach and reads more clearly than stacked floating circles.
 */
@Composable
fun ListenControls(
    state: ListenState,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    val label = stringResource(
        when (state) {
            ListenState.Playing -> R.string.article_pause
            ListenState.Paused -> R.string.article_resume
            else -> R.string.article_listen
        }
    )
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier = modifier
            .heightIn(min = CnSpacing.touchTarget)
            .clip(shape)
            .background(palette.accentStrong)
            .cnClickable(
                onClick = { if (state == ListenState.Playing) onPause() else onPlay() },
                role = Role.Button,
                onClickLabel = label,
                pressedScale = 0.98f
            )
            .padding(start = CnSpacing.lg, end = CnSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CnSpacing.sm)
    ) {
        CnIcon(
            icon = if (state == ListenState.Playing) PhosphorIcons.pause else PhosphorIcons.play,
            contentDescription = label,
            size = 20.dp,
            tint = palette.onAccent
        )
        CnText(
            text = label,
            style = CnType.button,
            color = palette.onAccent
        )
        if (state != ListenState.Idle) {
            Spacer(modifier = Modifier.width(CnSpacing.sm))
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(24.dp)
                    .background(palette.onAccent.copy(alpha = 0.35f))
            )
            Spacer(modifier = Modifier.width(CnSpacing.sm))
            Box(
                modifier = Modifier
                    .heightIn(min = CnSpacing.touchTarget)
                    .padding(horizontal = CnSpacing.xs)
                    .cnClickable(
                        onClick = onStop,
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.article_stop),
                        pressedScale = 1f
                    ),
                contentAlignment = Alignment.Center
            ) {
                CnIcon(
                    icon = PhosphorIcons.stop,
                    contentDescription = stringResource(R.string.article_stop),
                    size = 18.dp,
                    tint = palette.onAccent
                )
            }
        }
    }
}

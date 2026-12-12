package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.util.Locale
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.LocalCnHazeState
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons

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
 * The listen cluster: one circular button toggling play and pause, with a
 * smaller stop button beside it whenever speech is engaged.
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
    val hazeState = LocalCnHazeState.current
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state != ListenState.Idle) {
            CnIconButton(
                icon = PhosphorIcons.stop,
                contentDescription = stringResource(R.string.article_stop),
                onClick = onStop,
                size = 36.dp,
                tint = palette.textMain,
                background = palette.glassBackground,
                borderColor = palette.glassBorder,
                hazeState = hazeState
            )
        }
        CnIconButton(
            icon = if (state == ListenState.Playing) PhosphorIcons.pause else PhosphorIcons.play,
            contentDescription = stringResource(
                if (state ==
                    ListenState.Playing
                ) {
                    R.string.article_pause
                } else {
                    R.string.article_listen
                }
            ),
            onClick = { if (state == ListenState.Playing) onPause() else onPlay() },
            tint = palette.onAccent,
            background = palette.accentStrong,
            borderColor = palette.accentStrong,
            hazeState = hazeState
        )
    }
}

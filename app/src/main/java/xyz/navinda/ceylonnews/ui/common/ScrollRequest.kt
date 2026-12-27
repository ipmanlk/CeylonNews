package xyz.navinda.ceylonnews.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Runs [onRequest] once for each new [tick], such as a second tap on the open tab. The last
 * answered tick is saved with the screen, so coming back from an article does not repeat
 * an old request and lose the reader's place.
 */
@Composable
internal fun OnScrollRequest(tick: Int, onRequest: suspend () -> Unit) {
    var answered by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(tick) {
        if (tick > 0 && tick != answered) {
            answered = tick
            onRequest()
        }
    }
}

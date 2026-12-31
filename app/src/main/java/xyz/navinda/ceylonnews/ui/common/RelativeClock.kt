package xyz.navinda.ceylonnews.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

const val RELATIVE_CLOCK_PERIOD_MILLIS = 60_000L

/** The delay that reaches the next minute boundary without polling. */
internal fun nextRelativeClockDelay(now: Long): Long {
    val remainder = now % RELATIVE_CLOCK_PERIOD_MILLIS
    return if (remainder == 0L) {
        RELATIVE_CLOCK_PERIOD_MILLIS
    } else {
        RELATIVE_CLOCK_PERIOD_MILLIS - remainder
    }
}

/**
 * One lifecycle-aware clock for every visible relative timestamp. It updates
 * on the minute boundary and refreshes immediately when the screen resumes,
 * so labels stay correct after the app has been in the background.
 */
@Composable
fun rememberRelativeNow(): Long {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            now = System.currentTimeMillis()
            while (true) {
                delay(nextRelativeClockDelay(System.currentTimeMillis()))
                now = System.currentTimeMillis()
            }
        }
    }
    return now
}

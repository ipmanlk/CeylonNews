package xyz.navinda.ceylonnews.ui.home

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

internal const val HOME_CLOCK_PERIOD_MILLIS = 60_000L

/** The delay that reaches the next minute boundary without polling. */
internal fun nextHomeClockDelay(now: Long): Long {
    val remainder = now % HOME_CLOCK_PERIOD_MILLIS
    return if (remainder == 0L) {
        HOME_CLOCK_PERIOD_MILLIS
    } else {
        HOME_CLOCK_PERIOD_MILLIS - remainder
    }
}

/** One lifecycle-aware clock shared by every visible Home card. */
@Composable
internal fun rememberHomeNow(): Long {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(nextHomeClockDelay(System.currentTimeMillis()))
                now = System.currentTimeMillis()
            }
        }
    }
    return now
}

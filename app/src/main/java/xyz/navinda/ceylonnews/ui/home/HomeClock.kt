package xyz.navinda.ceylonnews.ui.home

import androidx.compose.runtime.Composable
import xyz.navinda.ceylonnews.ui.common.RELATIVE_CLOCK_PERIOD_MILLIS
import xyz.navinda.ceylonnews.ui.common.nextRelativeClockDelay
import xyz.navinda.ceylonnews.ui.common.rememberRelativeNow

internal const val HOME_CLOCK_PERIOD_MILLIS = RELATIVE_CLOCK_PERIOD_MILLIS

/** The delay that reaches the next minute boundary without polling. */
internal fun nextHomeClockDelay(now: Long): Long = nextRelativeClockDelay(now)

/** One lifecycle-aware clock shared by every visible Home card. */
@Composable
internal fun rememberHomeNow(): Long = rememberRelativeNow()

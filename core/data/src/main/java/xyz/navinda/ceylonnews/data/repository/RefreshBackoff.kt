package xyz.navinda.ceylonnews.data.repository

/** Bounded retry delay for a source pipeline that failed its latest refresh. */
internal object RefreshBackoff {
    fun delayMillis(failureCount: Int): Long =
        (15 * MINUTE_MILLIS * (1L shl failureCount.coerceIn(0, MAX_EXPONENT)))
            .coerceAtMost(MAX_DELAY_MILLIS)

    private const val MINUTE_MILLIS = 60_000L
    private const val MAX_EXPONENT = 5
    private const val MAX_DELAY_MILLIS = 6 * 60 * MINUTE_MILLIS
}

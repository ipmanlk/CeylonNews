package xyz.navinda.ceylonnews.ingest.engine.time

import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.abs

/**
 * Keeps the difference between each host's response `Date` header and the phone clock.
 * A shared cache adds its `Age` to that header, so the observation uses `Date + Age` while
 * a stored answer's relative dates are still read against its plain `Date`.
 * The app clock follows the median difference over at least three hosts when it is more
 * than ten minutes; within ten minutes, or with fewer hosts, the phone clock is used.
 */
data class NetworkClock(val offsetsMillis: Map<String, Long> = emptyMap()) {
    fun observe(
        host: String,
        dateHeader: Instant,
        phoneNow: Instant,
        ageSeconds: Long = 0L
    ): NetworkClock {
        val key = host.trim().lowercase(Locale.ROOT)
        val corrected = dateHeader.plusSeconds(ageSeconds.coerceAtLeast(0L))
        val difference = corrected.toEpochMilli() - phoneNow.toEpochMilli()
        return copy(offsetsMillis = offsetsMillis + (key to difference))
    }

    val offsetMillis: Long
        get() {
            if (offsetsMillis.size < MINIMUM_HOSTS) return 0L
            val sorted = offsetsMillis.values.sorted()
            val middle = sorted.size / 2
            val median = if (sorted.size % 2 == 1) {
                sorted[middle]
            } else {
                val low = sorted[middle - 1]
                val high = sorted[middle]
                low + (high - low) / 2
            }
            return if (abs(median) > TEN_MINUTES_MILLIS) median else 0L
        }

    fun now(phoneNow: Instant): Instant = phoneNow.plusMillis(offsetMillis)

    /** Judges one answer by its own header, or by the corrected app clock when absent. */
    fun answerNow(dateHeader: Instant?, phoneNow: Instant): Instant =
        dateHeader ?: now(phoneNow)

    companion object {
        private const val MINIMUM_HOSTS = 3
        private val TEN_MINUTES_MILLIS = Duration.ofMinutes(10).toMillis()
    }
}

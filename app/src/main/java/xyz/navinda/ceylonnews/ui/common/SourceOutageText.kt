package xyz.navinda.ceylonnews.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.health.SourceOutage

/** Plain-language status for a source that has not refreshed successfully. */
@Composable
fun sourceOutageText(outage: SourceOutage, now: Long): String =
    when (outage) {
        is SourceOutage.Since -> stringResource(
            R.string.source_outage_since,
            sourceOutageDate(outage.lastOkAt, now)
        )

        SourceOutage.NeverWorked -> stringResource(R.string.source_outage_never_worked)
    }

internal fun sourceOutageDate(
    lastOkAt: Long,
    now: Long,
    locale: Locale = Locale.getDefault()
): String {
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val lastOk = Instant.ofEpochMilli(lastOkAt).atZone(zone).toLocalDate()
    return if (ChronoUnit.DAYS.between(lastOk, today) in 0..6) {
        Formatters.weekday(lastOkAt, locale = locale)
    } else {
        Formatters.shortDate(lastOkAt, locale = locale)
    }
}

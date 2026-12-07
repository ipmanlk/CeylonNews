package xyz.navinda.ceylonnews.ingest.time

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import xyz.navinda.ceylonnews.ingest.config.DateStyle

/**
 * Parses the date strings publishers actually emit. The caller passes where the
 * string came from, so the same text can be trusted differently as a feed date
 * or a page date.
 */
class TimestampParser {
    private val fallbacks = DateFallbacks(this)

    fun parse(
        raw: String,
        context: TimeContext,
        source: TimeSource,
        kind: TimeKind
    ): ParsedTime? {
        val original = raw.trim()
        if (original.isEmpty()) return null
        val cleaned = TimeText.clean(original)
        val candidate = parseIso(cleaned, context)
            ?: parseRfc(cleaned, context)
            ?: parseExtra(cleaned, context)
            ?: return null
        return finish(candidate, original, context, source, kind)
    }

    /** Extracts a date from a URL path such as /2026/12/03/ or /261129/. */
    fun parseUrlDate(url: String, context: TimeContext): ParsedTime? =
        fallbacks.parseUrlDate(url, context)

    /** Last-resort body dateline; only called for a source that opts in. */
    fun parseBodyDate(text: String, context: TimeContext, style: DateStyle): ParsedTime? =
        fallbacks.parseBodyDate(text, context, style)

    private fun parseIso(text: String, context: TimeContext): Candidate? {
        val iso = if (Regex("""^\d{4}-\d{2}-\d{2} \d{2}:\d{2}""").containsMatchIn(text)) {
            text.replaceFirst(' ', 'T')
        } else {
            text
        }
        if (Regex("""^\d{4}-\d{2}-\d{2}$""").matches(iso)) {
            val date = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return null
            return Candidate(
                date.atStartOfDay(context.sourceZone).toInstant(),
                TimePrecision.Day,
                false,
                context.sourceZone
            )
        }
        if (!iso.contains('T')) return null

        val normalized = iso
            .replace(Regex("""([+-]\d{2})(\d{2})$"""), "$1:$2")
            .replace(Regex("""([+-]\d{2})$"""), "$1:00")
        val precision = precisionOf(normalized)

        if (normalized.endsWith("Z")) {
            return runCatching {
                Candidate(Instant.parse(normalized), precision, true, ZoneOffset.UTC)
            }.getOrNull()
        }
        if (Regex("""[+-]\d{2}:\d{2}$""").containsMatchIn(normalized)) {
            return runCatching {
                val parsed = OffsetDateTime.parse(
                    normalized,
                    DateTimeFormatter.ISO_OFFSET_DATE_TIME
                )
                Candidate(parsed.toInstant(), precision, true, parsed.offset)
            }.getOrNull()
        }
        return runCatching {
            val parsed = LocalDateTime.parse(normalized, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            Candidate(
                parsed.atZone(context.sourceZone).toInstant(),
                precision,
                false,
                context.sourceZone
            )
        }.getOrNull()
    }

    private fun parseRfc(text: String, context: TimeContext): Candidate? {
        val withoutWeekday = TimeText.stripWeekday(text)
        val withZone = TimeText.replaceAbbreviations(withoutWeekday, context)
        val patterns = listOf(
            "d MMM yyyy HH:mm:ss Z",
            "d MMM yyyy HH:mm Z",
            "d MMM yyyy HH:mm:ss",
            "d MMM yyyy HH:mm",
            "d MMM yyyy",
            "d MMM yy HH:mm:ss Z",
            "d MMM yy HH:mm:ss",
            "MMM d, yyyy h:mm a",
            "MMMM d, yyyy h:mm a",
            "MMM d, yyyy HH:mm:ss Z",
            "MMMM d, yyyy HH:mm:ss Z",
            "MMM d, yyyy HH:mm:ss",
            "MMMM d, yyyy HH:mm:ss",
            "MMM d, yyyy",
            "MMMM d, yyyy",
            "yyyy/MM/dd HH:mm:ss",
            "yyyy/MM/dd HH:mm",
            "yyyy/MM/dd"
        )
        return patterns.firstNotNullOfOrNull { pattern ->
            parsePattern(withZone, pattern, context)
        }
    }

    private fun parseExtra(text: String, context: TimeContext): Candidate? =
        context.extraFormats.firstNotNullOfOrNull { pattern ->
            parsePattern(text, pattern, context)
        }

    private fun parsePattern(text: String, pattern: String, context: TimeContext): Candidate? {
        val formatter = DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH)
        val hasZone = pattern.any { it == 'Z' || it == 'X' || it == 'z' }
        val hasTime = pattern.any { it == 'H' || it == 'h' }
        return runCatching {
            if (!hasTime) {
                val date = LocalDate.parse(text, formatter)
                return@runCatching Candidate(
                    date.atStartOfDay(context.sourceZone).toInstant(),
                    TimePrecision.Day,
                    false,
                    context.sourceZone
                )
            }
            if (hasZone) {
                val parsed = OffsetDateTime.parse(text, formatter)
                return@runCatching Candidate(
                    parsed.toInstant(),
                    if (pattern.contains("ss")) TimePrecision.Instant else TimePrecision.Minute,
                    true,
                    parsed.offset
                )
            }
            val parsed = LocalDateTime.parse(text, formatter)
            Candidate(
                parsed.atZone(context.sourceZone).toInstant(),
                if (pattern.contains("ss")) TimePrecision.Instant else TimePrecision.Minute,
                false,
                context.sourceZone
            )
        }.getOrNull()
    }

    private fun finish(
        candidate: Candidate,
        raw: String,
        context: TimeContext,
        source: TimeSource,
        kind: TimeKind
    ): ParsedTime? {
        val earliest = Instant.parse("2000-01-01T00:00:00Z")
        if (candidate.instant.isBefore(earliest)) return null
        if (candidate.instant.isAfter(context.now.plus(24, ChronoUnit.HOURS))) return null

        var confidence = baseConfidence(source, candidate.zoneExplicit, candidate.precision)
        if (candidate.instant.isAfter(context.now.plus(1, ChronoUnit.HOURS))) {
            confidence = TimeConfidence.Low
        }
        if (candidate.precision == TimePrecision.Day && confidence.value > 2) {
            confidence = TimeConfidence.Medium
        }
        return ParsedTime(
            instant = candidate.instant,
            precision = candidate.precision,
            confidence = confidence,
            source = source,
            kind = kind,
            raw = raw.take(160),
            zone = candidate.zone,
            zoneExplicit = candidate.zoneExplicit
        )
    }

    private fun baseConfidence(
        source: TimeSource,
        explicitZone: Boolean,
        precision: TimePrecision
    ): TimeConfidence = when (source) {
        TimeSource.PageJsonLd,
        TimeSource.PageMeta,
        TimeSource.FeedPublished -> if (explicitZone && precision != TimePrecision.Day) {
            TimeConfidence.High
        } else {
            TimeConfidence.Medium
        }

        TimeSource.PageTime,
        TimeSource.FeedUpdated,
        TimeSource.PageUpdated -> TimeConfidence.Medium

        TimeSource.BodyDateline,
        TimeSource.UrlPattern -> TimeConfidence.Low
    }

    private fun precisionOf(text: String): TimePrecision {
        val time = text.substringAfter('T', "")
        return when {
            time.count { it == ':' } >= 2 -> TimePrecision.Instant
            time.count { it == ':' } == 1 -> TimePrecision.Minute
            else -> TimePrecision.Day
        }
    }

    private data class Candidate(
        val instant: Instant,
        val precision: TimePrecision,
        val zoneExplicit: Boolean,
        val zone: ZoneId
    )
}

package xyz.navinda.ceylonnews.ingest.time

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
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
            ?: parseRelative(cleaned, context)
            ?: return null
        return finish(candidate, original, context, source, kind)
    }

    /** Extracts a date from a URL path such as /2026/12/03/ or /261129/. */
    fun parseUrlDate(url: String, context: TimeContext): ParsedTime? =
        fallbacks.parseUrlDate(url, context)

    /** Last-resort body dateline; only called for a source that opts in. */
    fun parseBodyDate(text: String, context: TimeContext, style: DateStyle): ParsedTime? =
        fallbacks.parseBodyDate(text, context, style)

    /**
     * Parses the relative labels publishers put on listing cards. They are
     * resolved against the refresh instant, so a feed that only says "5 hours
     * ago" still gets an absolute value without a second request.
     */
    private fun parseRelative(text: String, context: TimeContext): Candidate? {
        val value = text.trim().trimStart('/', '-', '•', '|', '·', ':').trim()
        if (value.isEmpty()) return null
        if (value.lowercase(Locale.ROOT) in NOW_WORDS) {
            return Candidate(context.now, TimePrecision.Minute, false, context.sourceZone)
        }
        if (value.lowercase(Locale.ROOT) in YESTERDAY_WORDS) {
            return Candidate(
                context.now.minus(1, ChronoUnit.DAYS),
                TimePrecision.Day,
                false,
                context.sourceZone
            )
        }
        if (value.lowercase(Locale.ROOT) in TODAY_WORDS) {
            return Candidate(context.now, TimePrecision.Day, false, context.sourceZone)
        }
        RELATIVE_EN.matchEntire(value)?.let { match ->
            val amount = match.groupValues[1].toLongOrNull() ?: 1L
            return relativeCandidate(amount, match.groupValues[2], context)
        }
        RELATIVE_SI.find(value)?.let { match ->
            val amount = match.groupValues[2].toLongOrNull() ?: return@let
            return relativeCandidate(amount, match.groupValues[1], context)
        }
        RELATIVE_TA.find(value)?.let { match ->
            val amount = match.groupValues[1].toLongOrNull() ?: return@let
            return relativeCandidate(amount, match.groupValues[2], context)
        }
        return null
    }

    private fun relativeCandidate(
        amount: Long,
        unit: String,
        context: TimeContext
    ): Candidate? {
        val (secondsPerUnit, precision) = relativeUnit(unit) ?: return null
        return Candidate(
            context.now.minus(amount.coerceAtLeast(0) * secondsPerUnit, ChronoUnit.SECONDS),
            precision,
            false,
            context.sourceZone
        )
    }

    private fun relativeUnit(unit: String): Pair<Long, TimePrecision>? {
        val value = unit.lowercase(Locale.ROOT)
        return when {
            value.startsWith("second") || value == "sec" || value == "secs" ||
                unit == "තත්පර" -> 1L to TimePrecision.Minute

            value.startsWith("minute") || value == "min" || value == "mins" ||
                unit == "මිනිත්තු" || unit.startsWith("நிமிட") ->
                60L to TimePrecision.Minute

            value.startsWith("hour") || value == "hr" || value == "hrs" ||
                unit == "පැය" || unit.startsWith("மணி") ->
                3_600L to TimePrecision.Minute

            value.startsWith("day") || unit == "දින" || unit.startsWith("நாட்கள்") ->
                86_400L to TimePrecision.Day

            value.startsWith("week") || unit == "සති" || unit.startsWith("வாரங்கள்") ->
                604_800L to TimePrecision.Day

            value.startsWith("month") || unit == "මාස" || unit.startsWith("மாதங்கள்") ->
                2_592_000L to TimePrecision.Day

            value.startsWith("year") || unit == "වසර" || unit.startsWith("ஆண்டுகள்") ->
                31_536_000L to TimePrecision.Day

            else -> null
        }
    }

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

        REGION_ZONE.matchEntire(iso)?.let { match ->
            val local = runCatching {
                LocalDateTime.parse(match.groupValues[1])
            }.getOrNull()
            val zone = runCatching { ZoneId.of(match.groupValues[2]) }.getOrNull()
            if (local != null && zone != null) {
                return Candidate(
                    local.atZone(zone).toInstant(),
                    precisionOf(match.groupValues[1]),
                    true,
                    zone
                )
            }
        }

        val normalized = iso
            .replace(Regex("""([+-]\d{2}:\d{2})Z$"""), "$1")
            .replace(Regex("""([+-]\d{2})(\d{2})Z$"""), "$1:$2")
            .replace(Regex("""([+-]\d{2})Z$"""), "$1:00")
            .replace(Regex("""([+-]\d{2})(\d{2})$"""), "$1:$2")
            .replace(Regex("""([+-]\d{2})$"""), "$1:00")
        val parsedPrecision = precisionOf(normalized)
        // Publishers that only know the day emit midnight ISO values. Treat
        // them as day precision so listing times can order the day correctly.
        val precision = if (
            parsedPrecision == TimePrecision.Instant &&
            normalized.contains("T00:00:00")
        ) {
            TimePrecision.Day
        } else {
            parsedPrecision
        }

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

    private fun parseExtra(text: String, context: TimeContext): Candidate? {
        val normalized = TimeText.replaceAbbreviations(text, context)
        return context.extraFormats.firstNotNullOfOrNull { pattern ->
            parsePattern(normalized, pattern, context)
        }
    }

    private fun parsePattern(text: String, pattern: String, context: TimeContext): Candidate? {
        val locales = if (context.locale == Locale.ENGLISH) {
            listOf(Locale.ENGLISH)
        } else {
            listOf(context.locale, Locale.ENGLISH)
        }
        return locales.firstNotNullOfOrNull { locale ->
            parsePattern(text, pattern, context, locale)
        }
    }

    private fun parsePattern(
        text: String,
        pattern: String,
        context: TimeContext,
        locale: Locale
    ): Candidate? {
        val effectivePattern = if (pattern.contains('z')) {
            pattern.replace('z', 'Z')
        } else {
            pattern
        }
        val formatter = DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern(effectivePattern)
            .toFormatter(locale)
        val hasZone = effectivePattern.any { it == 'Z' || it == 'X' }
        val hasTime = effectivePattern.any { it == 'H' || it == 'h' }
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
                    if (effectivePattern.contains("ss")) {
                        TimePrecision.Instant
                    } else {
                        TimePrecision.Minute
                    },
                    true,
                    parsed.offset
                )
            }
            val parsed = LocalDateTime.parse(text, formatter)
            Candidate(
                parsed.atZone(context.sourceZone).toInstant(),
                if (effectivePattern.contains("ss")) {
                    TimePrecision.Instant
                } else {
                    TimePrecision.Minute
                },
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
        TimeSource.FeedPublished,
        TimeSource.ListingPublished -> if (explicitZone && precision != TimePrecision.Day) {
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

    private companion object {
        val REGION_ZONE = Regex(
            """^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2})?)\s*""" +
                """([A-Za-z][A-Za-z_]+/[A-Za-z_]+)$"""
        )
        val NOW_WORDS = setOf(
            "now",
            "just now",
            "a moment ago",
            "moments ago",
            "දැන්",
            "මේ මොහොතේ",
            "இப்போது"
        )
        val YESTERDAY_WORDS = setOf("yesterday", "ඊයේ", "நேற்று")
        val TODAY_WORDS = setOf("today", "අද", "இன்று")
        val RELATIVE_EN = Regex(
            """(?i)^(?:(\d+)|a|an)\s+(second|sec|minute|min|hour|hr|day|week|month|year)s?\s+ago$"""
        )
        val RELATIVE_SI = Regex(
            """(පැය|මිනිත්තු|තත්පර|දින|සති|මාස|වසර)\s*(\d+)\s*කට\s*පෙර"""
        )
        val RELATIVE_TA = Regex(
            """(\d+)\s*(நிமிட(?:ங்கள்|ங்களுக்கு)?|மணி(?:\s*நேர(?:ம்|த்திற்கு)?)?|""" +
                """நாட்கள்(?:க்கு)?|வாரங்கள்(?:க்கு)?|மாதங்கள்(?:க்கு)?|ஆண்டுகள்(?:க்கு)?)\s*முன்"""
        )
    }
}

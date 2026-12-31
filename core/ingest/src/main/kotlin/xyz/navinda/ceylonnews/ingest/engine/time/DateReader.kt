package xyz.navinda.ceylonnews.ingest.engine.time

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.recipe.Dates

/** The fixed rules and clock one date is read with. */
data class DateReadContext(
    val now: Instant,
    val zone: ZoneId = ZoneId.of("Asia/Colombo"),
    val dates: Dates = Dates(),
    val source: TimeSource = TimeSource.LIST,
    val format: String? = null,
    val zoneOverride: String? = null
)

internal data class DateCandidate(
    val instant: Instant,
    val precision: TimePrecision,
    val zoneExplicit: Boolean,
    val zone: ZoneId
)

/**
 * Reads dates without asking the platform for any month or weekday names. The input
 * is cleaned, the language's date words become English, and then the recipe's formats
 * and the built-in forms are tried in order.
 */
class DateReader(words: WordTable, english: WordTable) {
    private val table = WordTable.combine(english, words)
    private val absolute = AbsoluteDateParser(table, english)

    private val unitLookup: Map<String, RelativeUnit> = buildMap {
        RelativeUnit.entries.forEach { unit ->
            table.units[unit].orEmpty().forEach { name ->
                if (name.isNotBlank()) put(DateText.normalizeWords(name), unit)
            }
        }
    }

    private val unitPattern: String = RelativeUnit.entries
        .flatMap { unit -> table.units[unit].orEmpty() }
        .filter { it.isNotBlank() }
        .distinctBy { DateText.normalizeWords(it) }
        .sortedByDescending { it.length }
        .joinToString("|") { DateText.plainRegex(it) }

    private val onePattern: String = table.one
        .filter { it.isNotBlank() }
        .sortedByDescending { it.length }
        .joinToString("|") { DateText.plainRegex(it) }

    private val numberPattern: String = if (onePattern.isEmpty()) {
        """\d+"""
    } else {
        """(?:\d+|$onePattern)"""
    }

    private val nowPatterns = phrasePatterns(table.now)
    private val todayPatterns = phrasePatterns(table.today)
    private val yesterdayPatterns = phrasePatterns(table.yesterday)
    private val relativePatterns = table.relative.mapNotNull(::compileRelative)

    fun read(text: String, context: DateReadContext): ParsedTime? {
        val original = text.trim()
        if (original.isEmpty()) return null
        val cleaned = DateText.clean(original)
        if (cleaned.isEmpty()) return null
        val defaultZone = defaultZone(context)
        val candidate = parseRelative(cleaned, context, defaultZone)
            ?: absolute.parse(cleaned, context, defaultZone)
            ?: return null
        return ParsedTime(
            at = candidate.instant,
            precision = candidate.precision,
            source = context.source,
            confidence = confidence(context.source, candidate.zoneExplicit, candidate.precision),
            text = original.take(160),
            zone = candidate.zone.id
        )
    }

    private fun defaultZone(context: DateReadContext): ZoneId {
        val override = context.zoneOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: return context.zone
        return zoneFromName(override) ?: context.zone
    }

    private fun zoneFromName(value: String): ZoneId? {
        val normalized = when {
            DatePatterns.compactOffset.matches(value) ->
                "${value.substring(0, 3)}:${value.substring(3)}"

            DatePatterns.hourOffset.matches(value) -> "$value:00"

            else -> value
        }
        return runCatching { ZoneId.of(normalized) }.getOrNull()
    }

    private fun parseRelative(
        text: String,
        context: DateReadContext,
        defaultZone: ZoneId
    ): DateCandidate? {
        val value = DateText.stripSeparators(text)
        if (value.isEmpty()) return null
        if (nowPatterns.any { it.matches(value) }) {
            return DateCandidate(context.now, TimePrecision.EXACT, false, defaultZone)
        }
        if (yesterdayPatterns.any { it.matches(value) }) {
            return DateCandidate(
                startOfDay(context.now.minus(1, ChronoUnit.DAYS), defaultZone),
                TimePrecision.DAY,
                false,
                defaultZone
            )
        }
        if (todayPatterns.any { it.matches(value) }) {
            return DateCandidate(
                startOfDay(context.now, defaultZone),
                TimePrecision.DAY,
                false,
                defaultZone
            )
        }
        val match = relativePatterns.firstNotNullOfOrNull { it.matchEntire(value) } ?: return null
        val nText = match.groups["n"]?.value ?: return null
        val unitText = match.groups["unit"]?.value ?: return null
        val amount = nText.toLongOrNull() ?: 1L
        val unit = unitLookup[DateText.normalizeWords(unitText)] ?: return null
        val seconds = runCatching {
            Math.multiplyExact(amount.coerceAtLeast(0L), unit.seconds)
        }.getOrNull() ?: return null
        val precision = when (unit) {
            RelativeUnit.SECOND, RelativeUnit.MINUTE -> TimePrecision.EXACT

            RelativeUnit.HOUR -> TimePrecision.HOUR

            RelativeUnit.DAY, RelativeUnit.WEEK, RelativeUnit.MONTH, RelativeUnit.YEAR ->
                TimePrecision.DAY
        }
        val base = context.now.minusSeconds(seconds)
        val at = when (precision) {
            TimePrecision.HOUR -> startOfHour(base, defaultZone)
            TimePrecision.DAY -> startOfDay(base, defaultZone)
            TimePrecision.EXACT -> base
        }
        return DateCandidate(at, precision, false, defaultZone)
    }

    private fun startOfHour(at: Instant, zone: ZoneId): Instant =
        at.atZone(zone).truncatedTo(ChronoUnit.HOURS).toInstant()

    private fun startOfDay(at: Instant, zone: ZoneId): Instant =
        at.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()

    private fun phrasePatterns(phrases: List<String>): List<Regex> =
        phrases.filter { it.isNotBlank() }
            .map { Regex("^${DateText.plainRegex(it)}$", RegexOption.IGNORE_CASE) }

    private fun compileRelative(template: String): Regex? {
        if (!template.contains("{n}") || !template.contains("{unit}")) return null
        val builder = StringBuilder("^")
        var index = 0
        while (index < template.length) {
            when {
                template.startsWith("{n}", index) -> {
                    builder.append("(?<n>$numberPattern)")
                    index += 3
                }

                template.startsWith("{unit}", index) -> {
                    builder.append("(?<unit>$unitPattern)")
                    index += 6
                }

                template[index].isWhitespace() -> {
                    builder.append("""\s*""")
                    index++
                }

                else -> {
                    builder.append(Regex.escape(template[index].toString()))
                    index++
                }
            }
        }
        builder.append("$")
        return runCatching { Regex(builder.toString(), RegexOption.IGNORE_CASE) }.getOrNull()
    }

    private fun confidence(
        source: TimeSource,
        zoneExplicit: Boolean,
        precision: TimePrecision
    ): Int = when (source) {
        TimeSource.PAGE, TimeSource.META, TimeSource.LIST ->
            if (zoneExplicit && precision != TimePrecision.DAY) 3 else 2

        TimeSource.UPDATED -> 2

        TimeSource.URL -> 1
    }
}

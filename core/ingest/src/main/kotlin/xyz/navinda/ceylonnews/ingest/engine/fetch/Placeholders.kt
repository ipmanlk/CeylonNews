package xyz.navinda.ceylonnews.ingest.engine.fetch

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import xyz.navinda.ceylonnews.ingest.recipe.DateStep
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.FetchBody
import xyz.navinda.ceylonnews.ingest.recipe.HeaderValues
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.PagerTimeFormat
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/**
 * Replaces list variables and placeholders in one request. Variables are written
 * `{{name}}` and are known before the request; placeholders are written `{name}` and
 * belong to the pager or to an earlier prepare request.
 */
internal object Placeholders {
    private val NAME = Regex(
        """\{\{([^{}]+)\}\}|\{([A-Za-z][A-Za-z0-9_]*)(?::number)?\}"""
    )
    private val NUMBER = Regex("^\\{([A-Za-z][A-Za-z0-9_]*):number\\}" + "$")
    private const val EXPANSION_ROUNDS = 4
    private val WHOLE_SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
    private const val NANOS_PER_MILLI = 1_000_000

    /** The same request with every known name replaced; unknown names stay written. */
    fun expand(fetch: Fetch, values: Map<String, String>): Fetch = fetch.copy(
        url = text(fetch.url, values),
        query = fetch.query?.mapValues { (_, value) -> element(value, values) },
        headers = fetch.headers?.let { headers ->
            HeaderValues(
                headers.values.mapValues { (_, value) ->
                    value?.let { text(it, values) }
                }
            )
        },
        body = fetch.body?.let { body ->
            when (body) {
                is FetchBody.Json -> FetchBody.Json(element(body.json, values))

                is FetchBody.Form -> FetchBody.Form(
                    body.form.mapValues { (_, value) -> text(value, values) }
                )

                is FetchBody.Text -> FetchBody.Text(text(body.text, values))
            }
        }
    )

    /** Named values for the first page of one pager. */
    fun firstPage(pager: Pager, now: Instant, zone: ZoneId): Map<String, String> = when (pager) {
        is Pager.None, is Pager.Segments -> emptyMap()

        is Pager.Time -> mapOf(
            "before" to timeValue(
                now.plusMillis(pager.overlapMs.toLong().coerceAtLeast(0)),
                pager,
                zone
            )
        )

        is Pager.Page -> mapOf("page" to pager.first.toString())

        is Pager.Offset -> mapOf("offset" to pager.first.toString())

        is Pager.Next -> mapOf("next" to pager.first.orEmpty())

        is Pager.Date -> dateValues(pager, now, zone)
    }

    /** Named values for the page a saved cursor points at. */
    fun fromCursor(
        pager: Pager,
        cursor: Cursor?,
        now: Instant,
        zone: ZoneId
    ): Map<String, String> = when {
        cursor == null -> firstPage(pager, now, zone)

        pager is Pager.Time && cursor is Cursor.Time -> mapOf(
            "before" to timeValue(cursor.before, pager, zone)
        )

        pager is Pager.Page && cursor is Cursor.Page -> mapOf("page" to cursor.page.toString())

        pager is Pager.Offset && cursor is Cursor.Offset ->
            mapOf("offset" to cursor.offset.toString())

        pager is Pager.Next && cursor is Cursor.Next ->
            mapOf("next" to (cursor.token ?: pager.first).orEmpty())

        pager is Pager.Date && cursor is Cursor.Date -> dateValues(cursor.day)

        else -> firstPage(pager, now, zone)
    }

    /** The page number used for a second answer within the same time boundary. */
    fun tiesPage(cursor: Cursor?): String? =
        (cursor as? Cursor.Time)?.tiesPage?.toString()

    /** The day or week a first dated page asks for, from the recipe's weekday. */
    fun firstDate(pager: Pager.Date, now: Instant, zone: ZoneId): LocalDate {
        val today = now.atZone(zone).toLocalDate()
        return when (pager.step) {
            DateStep.DAY -> today
            DateStep.WEEK -> latestWeekday(today, pager.weekday?.name)
        }
    }

    /** The named values of one dated address. */
    fun dateValues(day: LocalDate): Map<String, String> = mapOf(
        "yyyy" to day.year.toString(),
        "yy" to twoDigits(day.year % 100),
        "MM" to twoDigits(day.monthValue),
        "dd" to twoDigits(day.dayOfMonth)
    )

    /** The issue day a dated request was built for, or null when its values are no date. */
    fun requestedDate(values: Map<String, String>): LocalDate? {
        val year = values["yyyy"]?.toIntOrNull() ?: return null
        val month = values["MM"]?.toIntOrNull() ?: return null
        val day = values["dd"]?.toIntOrNull() ?: return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    /** The issue one step older than [day]. */
    fun previousDate(pager: Pager.Date, day: LocalDate): LocalDate =
        day.minusDays(if (pager.step == DateStep.WEEK) 7L else 1L)

    /** The zone a recipe reads its dates and address days in. */
    fun recipeZone(recipe: Recipe): ZoneId =
        runCatching { ZoneId.of(recipe.site.timezone) }
            .getOrDefault(ZoneId.of("Asia/Colombo"))

    private fun dateValues(pager: Pager.Date, now: Instant, zone: ZoneId): Map<String, String> =
        dateValues(firstDate(pager, now, zone))

    private fun latestWeekday(today: LocalDate, weekday: String?): LocalDate {
        val wanted = weekday ?: return today
        var day = today
        repeat(7) {
            if (day.dayOfWeek.name == wanted) return day
            day = day.minusDays(1)
        }
        return today
    }

    private fun timeValue(before: Instant, pager: Pager.Time, zone: ZoneId): String {
        val value = before.truncatedTo(ChronoUnit.MILLIS)
        val millis = value.nano / NANOS_PER_MILLI
        val fraction = if (millis == 0) "" else String.format(Locale.ROOT, ".%03d", millis)
        return when (pager.format) {
            PagerTimeFormat.ISO_UTC ->
                WHOLE_SECONDS.format(value.atOffset(ZoneOffset.UTC)) + fraction + "Z"

            PagerTimeFormat.ISO_LOCAL ->
                WHOLE_SECONDS.format(value.atZone(zone)) + fraction

            PagerTimeFormat.EPOCH_S -> value.epochSecond.toString()

            PagerTimeFormat.EPOCH_MS -> value.toEpochMilli().toString()
        }
    }

    private fun twoDigits(value: Int): String = value.toString().padStart(2, '0')

    private fun text(value: String, values: Map<String, String>): String {
        var current = value
        repeat(EXPANSION_ROUNDS) {
            val next = NAME.replace(current) { match ->
                val name = match.groupValues[1].ifEmpty { match.groupValues[2] }
                values[name] ?: match.value
            }
            if (next == current) return current
            current = next
        }
        return current
    }

    private fun element(value: JsonElement, values: Map<String, String>): JsonElement =
        when (value) {
            is JsonObject -> JsonObject(
                value.entries.associate { (name, child) -> name to element(child, values) }
            )

            is JsonArray -> JsonArray(value.map { element(it, values) })

            is JsonPrimitive -> if (value.isString) {
                number(value.content, values) ?: JsonPrimitive(text(value.content, values))
            } else {
                value
            }
        }

    /** A whole string `{name:number}` writes a JSON number instead of text. */
    private fun number(value: String, values: Map<String, String>): JsonPrimitive? {
        val name = NUMBER.matchEntire(value)?.groupValues?.get(1) ?: return null
        val raw = values[name]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val whole = raw.toLongOrNull()
        if (whole != null) return JsonPrimitive(whole)
        return raw.toDoubleOrNull()?.let { JsonPrimitive(it) }
    }
}

package xyz.navinda.ceylonnews.sources.tools

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.recipe.DateStep
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Fill
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.PagerTimeFormat
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.Site

/** One address a pipeline reads, named by the phase that reads it. */
internal data class RecipeAddress(val pipeline: String, val phase: String, val url: String)

/** The addresses found in one recipe plus the placeholders that stayed unresolved. */
internal data class AddressPlan(val addresses: List<RecipeAddress>, val problems: List<String>)

/**
 * Lists the request addresses in a finished recipe with sample pager and article values,
 * so the app's robots rules can be checked without reading a page.
 */
internal object RecipeAddresses {
    private val PLACEHOLDER = Regex(
        """\{\{([^{}]+)\}\}|\{([A-Za-z][A-Za-z0-9_]*)(?::number)?\}"""
    )
    private const val EXPANSION_ROUNDS = 4
    private const val SAMPLE_REF = "12345"
    private const val SAMPLE_TOKEN = "1"
    private val ISO_LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

    fun plan(pipeline: ToolPipeline, sampleStory: String?, now: Instant): AddressPlan {
        val recipe = pipeline.recipe
        val zone = zone(recipe.site)
        val addresses = mutableListOf<RecipeAddress>()
        val problems = mutableListOf<String>()
        val latest = recipe.latest
        if (latest is Listing.Own) {
            val lists = latest.lists
            if (lists.isNullOrEmpty()) {
                addFetch(pipeline.id, "latest", latest.fetch, emptyMap(), addresses, problems)
                addFill(
                    pipeline.id,
                    "latest",
                    latest.fill,
                    emptyMap(),
                    now,
                    zone,
                    addresses,
                    problems
                )
            } else {
                for (list in lists) {
                    addFetch(
                        pipeline.id,
                        "latest ${list.id}",
                        latest.fetch,
                        list.vars.orEmpty(),
                        addresses,
                        problems
                    )
                    addFill(
                        pipeline.id,
                        "latest ${list.id}",
                        latest.fill,
                        list.vars.orEmpty(),
                        now,
                        zone,
                        addresses,
                        problems
                    )
                }
            }
        }
        val history = recipe.history as? History.Pages
        if (history != null) {
            for (list in history.lists) {
                for ((label, pageValues) in pagerSamples(history.pager, now, zone)) {
                    val values = list.vars.orEmpty() + pageValues
                    addFetch(
                        pipeline.id,
                        "history ${list.id} $label",
                        history.fetch,
                        values,
                        addresses,
                        problems
                    )
                    addFill(
                        pipeline.id,
                        "history ${list.id} $label",
                        history.fill,
                        values,
                        now,
                        zone,
                        addresses,
                        problems
                    )
                }
            }
        }
        val base = siteBase(recipe)
        val articleValues = articleValues(recipe.site, base, sampleStory)
        for ((index, entry) in recipe.article.from.withIndex()) {
            addFetch(
                pipeline.id,
                "article ${index + 1} ${entry.kind.name.lowercase()}",
                entry.fetch,
                articleValues,
                addresses,
                problems
            )
        }
        return AddressPlan(addresses.distinctBy { it.url }, problems.distinct())
    }

    private fun addFetch(
        pipeline: String,
        phase: String,
        fetch: Fetch?,
        values: Map<String, String>,
        addresses: MutableList<RecipeAddress>,
        problems: MutableList<String>
    ) {
        if (fetch == null) return
        val tokens = fetch.prepare?.take?.keys.orEmpty().associateWith { SAMPLE_TOKEN }
        val expanded = values + tokens
        val url = expand(fetch.url, expanded)
        val missing = missingNames(url)
        if (missing.isEmpty()) {
            addresses += RecipeAddress(pipeline, phase, url)
        } else {
            problems += "$pipeline $phase: unresolved placeholder " +
                missing.joinToString(", ")
        }
        fetch.prepare?.let { prepare ->
            addFetch(pipeline, "$phase prepare", prepare.fetch, expanded, addresses, problems)
        }
    }

    private fun addFill(
        pipeline: String,
        phase: String,
        steps: List<Fill>?,
        values: Map<String, String>,
        now: Instant,
        zone: ZoneId,
        addresses: MutableList<RecipeAddress>,
        problems: MutableList<String>
    ) {
        steps.orEmpty().forEachIndexed { index, step ->
            val listing = step as? Fill.FromListing ?: return@forEachIndexed
            addFetch(
                pipeline,
                "$phase fill ${index + 1}",
                listing.fetch,
                values,
                addresses,
                problems
            )
        }
    }

    /** Sample values for one history pager, including the second page where it matters. */
    private fun pagerSamples(
        pager: Pager,
        now: Instant,
        zone: ZoneId
    ): List<Pair<String, Map<String, String>>> = when (pager) {
        is Pager.None, is Pager.Segments -> listOf("page" to emptyMap())

        is Pager.Page -> listOf(
            "page ${pager.first}" to mapOf("page" to pager.first.toString()),
            "page ${pager.first + 1}" to mapOf("page" to (pager.first + 1).toString())
        )

        is Pager.Offset -> listOf(
            "offset ${pager.first}" to mapOf("offset" to pager.first.toString()),
            "offset ${pager.first + pager.step}" to
                mapOf("offset" to (pager.first + pager.step).toString())
        )

        is Pager.Time -> {
            val newest = timeValues(pager, now, zone)
            val older = timeValues(pager, now.minus(1, ChronoUnit.DAYS), zone)
            val ties = pager.ties
            if (ties == null) {
                listOf("newest" to newest, "older" to older)
            } else {
                listOf(
                    "newest" to (newest + (ties to "1")),
                    "older" to (older + (ties to "1"))
                )
            }
        }

        is Pager.Next -> {
            val first = pager.first.orEmpty().ifEmpty { SAMPLE_TOKEN }
            listOf(
                "next $first" to mapOf("next" to first),
                "next $first-2" to mapOf("next" to "$first-2")
            )
        }

        is Pager.Date -> {
            val today = pager.firstDay(now, zone)
            val step = if (pager.step == DateStep.WEEK) 7L else 1L
            listOf(
                "date $today" to dateValues(today),
                "date older" to dateValues(today.minusDays(step))
            )
        }
    }

    private fun timeValues(pager: Pager.Time, at: Instant, zone: ZoneId): Map<String, String> {
        val value = when (pager.format) {
            PagerTimeFormat.ISO_UTC ->
                DateTimeFormatter.ISO_INSTANT.format(at.truncatedTo(ChronoUnit.SECONDS))

            PagerTimeFormat.ISO_LOCAL ->
                ISO_LOCAL.format(at.atZone(zone))

            PagerTimeFormat.EPOCH_S ->
                at.epochSecond.toString()

            PagerTimeFormat.EPOCH_MS ->
                at.toEpochMilli().toString()
        }
        return mapOf("before" to value)
    }

    private fun Pager.Date.firstDay(now: Instant, zone: ZoneId): LocalDate {
        val today = now.atZone(zone).toLocalDate()
        val wanted = weekday ?: return today
        if (step != DateStep.WEEK) return today
        var day = today
        repeat(7) {
            if (day.dayOfWeek.name == wanted.name) return day
            day = day.minusDays(1)
        }
        return today
    }

    private fun dateValues(day: LocalDate): Map<String, String> = mapOf(
        "yyyy" to day.year.toString(),
        "yy" to (day.year % 100).toString().padStart(2, '0'),
        "MM" to day.monthValue.toString().padStart(2, '0'),
        "dd" to day.dayOfMonth.toString().padStart(2, '0')
    )

    /** The origin the recipe's own requests use, so a bare domain never stands in for it. */
    private fun siteBase(recipe: Recipe): String? {
        fun seen(fetch: Fetch?): String? = fetch?.url
        fun fill(steps: List<Fill>?): String? = steps.orEmpty()
            .filterIsInstance<Fill.FromListing>()
            .firstNotNullOfOrNull { seen(it.fetch) }

        val own = recipe.latest as? Listing.Own
        val pages = recipe.history as? History.Pages
        val candidates = listOfNotNull(
            own?.let { seen(it.fetch) } ?: fill(own?.fill),
            pages?.let { seen(it.fetch) } ?: fill(pages?.fill),
            recipe.article.from.firstNotNullOfOrNull { seen(it.fetch) }
        )
        return candidates.firstNotNullOfOrNull { url ->
            val parsed = url.toHttpUrlOrNull() ?: return@firstNotNullOfOrNull null
            "${parsed.scheme}://${parsed.host}"
        }
    }

    private fun articleValues(
        site: Site,
        base: String?,
        sampleStory: String?
    ): Map<String, String> {
        val domainBase = site.domains.firstOrNull()
            ?.trim()
            ?.trim('.')
            ?.trimEnd('/')
            ?.takeIf { it.isNotEmpty() }
            ?.let { "https://$it" }
        val homepage = (base ?: domainBase)?.let { "$it/" } ?: "https://example.invalid/"
        return mapOf(
            "url" to (sampleStory ?: homepage),
            "ref" to SAMPLE_REF,
            "site" to homepage.trimEnd('/')
        )
    }

    private fun zone(site: Site): ZoneId =
        runCatching { ZoneId.of(site.timezone) }.getOrDefault(ZoneOffset.UTC)

    private fun expand(text: String, values: Map<String, String>): String {
        var current = text
        repeat(EXPANSION_ROUNDS) {
            val next = PLACEHOLDER.replace(current) { match ->
                val name = match.groupValues[1].ifEmpty { match.groupValues[2] }
                values[name] ?: match.value
            }
            if (next == current) return current
            current = next
        }
        return current
    }

    private fun missingNames(text: String): List<String> = PLACEHOLDER.findAll(text)
        .map { match -> match.groupValues[1].ifEmpty { match.groupValues[2] } }
        .distinct()
        .toList()
}

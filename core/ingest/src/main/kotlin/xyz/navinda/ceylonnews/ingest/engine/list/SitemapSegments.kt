package xyz.navinda.ceylonnews.ingest.engine.list

import java.time.Instant
import java.time.LocalDate
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern

/** One child sitemap address and the index's own lastmod for it, when it gave one. */
internal data class SitemapEntry(val address: String, val time: Instant? = null)

/** Ordered child sitemaps, and whether their numbers may be probed for newer files. */
internal data class OrderedSegments(val addresses: List<String>, val numbered: Boolean)

/**
 * Orders the child sitemaps of an index newest first and guesses the numbers an
 * out-of-date index leaves out. A date in the name wins when every child has one,
 * then the index's own lastmod when every child has one, then the number, highest
 * first. When none of those can order every child, the index is not usable.
 */
internal object SitemapSegments {
    private val DATE = Regex("""(?i)(\d{4})[-_]?(\d{2})[-_]?(\d{2})""")
    private val NUMBER = Regex("""\d+""")
    private const val PROBE_SPAN = 50

    /** Keeps the entries the pager matches. */
    fun matched(entries: List<SitemapEntry>, match: RecipePattern?): List<SitemapEntry> {
        if (match == null) return entries
        return entries.filter { entry -> Patterns.first(match, entry.address) != null }
    }

    fun order(entries: List<SitemapEntry>): OrderedSegments? {
        val distinct = entries.distinctBy { it.address }
        if (distinct.isEmpty()) return OrderedSegments(emptyList(), numbered = false)
        if (distinct.size == 1) {
            return OrderedSegments(
                distinct.map { it.address },
                numbered = number(distinct.first().address) != null
            )
        }
        val dates = distinct.map { date(it.address) }
        if (dates.all { it != null }) {
            val ordered = distinct.sortedWith(
                compareByDescending<SitemapEntry> { date(it.address) }
                    .thenByDescending { number(it.address) ?: -1 }
            )
            return OrderedSegments(ordered.map { it.address }, numbered = false)
        }
        if (distinct.all { it.time != null }) {
            val ordered = distinct.sortedWith(
                compareByDescending<SitemapEntry> { it.time }
                    .thenByDescending { number(it.address) ?: -1 }
            )
            return OrderedSegments(ordered.map { it.address }, numbered = false)
        }
        if (distinct.all { number(it.address) != null }) {
            val ordered = distinct.sortedWith(
                compareByDescending<SitemapEntry> { number(it.address) ?: -1 }
            )
            return OrderedSegments(ordered.map { it.address }, numbered = true)
        }
        return null
    }

    /** The first number to try above the highest listed child. */
    fun probeStart(ordered: List<String>): Int? {
        val highest = ordered.firstOrNull() ?: return null
        return number(highest)?.plus(1)
    }

    /** The same address with its last number replaced. */
    fun withNumber(address: String, number: Int): String? {
        val queryStart = address.indexOf('?')
        val path = if (queryStart >= 0) address.substring(0, queryStart) else address
        val found = NUMBER.findAll(path).lastOrNull() ?: return null
        val replaced = path.replaceRange(found.range, number.toString())
        return replaced + address.substring(path.length)
    }

    /** Whether a number may be tried past [start], staying inside the probe span. */
    fun withinSpan(start: Int, number: Int): Boolean = number in start until start + PROBE_SPAN

    private fun date(address: String): LocalDate? {
        val name = address.substringAfterLast('/')
        val found = DATE.find(name) ?: return null
        val (year, month, day) = found.destructured
        return runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.getOrNull()
    }

    private fun number(address: String): Int? {
        val name = address.substringAfterLast('/')
        return NUMBER.findAll(name).lastOrNull()?.value?.toIntOrNull()
    }
}

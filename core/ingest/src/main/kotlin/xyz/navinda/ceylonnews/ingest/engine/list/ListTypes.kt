package xyz.navinda.ceylonnews.ingest.engine.list

import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.time.DateReadContext
import xyz.navinda.ceylonnews.ingest.engine.time.DateReader

/**
 * One story exactly as a list wrote it: the address is still relative, the text is
 * not cleaned and no story key is made yet. The list runner finishes those steps.
 * The source is the card the parser read, so a `value` check can look at it again.
 */
data class RawStory(
    val url: String,
    val ref: String? = null,
    val title: String? = null,
    val excerpt: String? = null,
    val image: String? = null,
    val body: String? = null,
    val time: ParsedTime? = null,
    val source: ExtractionSource? = null
)

/**
 * What one list answer gave. A sitemap index names child sitemaps instead of
 * stories, so the runner can fetch them before it reads stories.
 */
data class ParsedList(val items: List<RawStory> = emptyList(), val sitemapIndex: Boolean = false)

/**
 * The words and clock a list reads its dates with. A recipe extractor may name its
 * own format and zone; those win over the list's defaults.
 */
data class ListDates(private val reader: DateReader, private val context: DateReadContext) {
    fun read(
        text: String?,
        format: String? = null,
        zone: String? = null,
        source: TimeSource? = null
    ): ParsedTime? {
        val value = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val context = context.copy(
            format = format ?: context.format,
            zoneOverride = zone ?: context.zoneOverride,
            source = source ?: context.source
        )
        return runCatching { reader.read(value, context) }.getOrNull()
    }
}

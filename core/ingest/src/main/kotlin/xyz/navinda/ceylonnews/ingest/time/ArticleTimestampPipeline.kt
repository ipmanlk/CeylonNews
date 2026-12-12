package xyz.navinda.ceylonnews.ingest.time

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import xyz.navinda.ceylonnews.ingest.clean.ArticleCleanup
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.extraction.ExtractedArticlePage

/** Feed and page evidence kept until the resolver sees the full feed batch. */
data class ArticleTimestampInput(
    val url: String,
    val firstSeen: Instant,
    val sourceTimezone: String = "Asia/Colombo",
    val feedPosition: Int = 0,
    val feedPublishedRaw: String? = null,
    val listingPublishedRaw: String? = null,
    val feedUpdatedRaw: String? = null,
    val pagePublishedRaw: String? = null,
    val pagePublishedSource: TimeSource? = null,
    val pageUpdatedRaw: String? = null,
    val pageUpdatedSource: TimeSource? = null,
    val bodyText: String = ""
) {
    companion object {
        fun fromPage(
            page: ExtractedArticlePage,
            firstSeen: Instant,
            sourceTimezone: String = "Asia/Colombo",
            feedPosition: Int = 0,
            feedPublishedRaw: String? = null,
            feedUpdatedRaw: String? = null,
            listingPublishedRaw: String? = null
        ) = ArticleTimestampInput(
            url = page.canonicalUrl,
            firstSeen = firstSeen,
            sourceTimezone = sourceTimezone,
            feedPosition = feedPosition,
            feedPublishedRaw = feedPublishedRaw,
            listingPublishedRaw = listingPublishedRaw,
            feedUpdatedRaw = feedUpdatedRaw,
            pagePublishedRaw = page.publishedRaw,
            pagePublishedSource = page.publishedSource,
            pageUpdatedRaw = page.updatedRaw,
            pageUpdatedSource = page.updatedSource,
            bodyText = ArticleCleanup.visibleText(page.bodyHtml)
        )
    }
}

/** Parses source-aware date evidence and resolves a feed batch before sorting it. */
object ArticleTimestampPipeline {
    private val parser = TimestampParser()

    fun resolve(
        input: ArticleTimestampInput,
        sourceLanguage: SourceLanguage,
        now: Instant
    ): ResolvedTime = resolveBatch(listOf(input), sourceLanguage, now).single()

    fun resolveBatch(
        inputs: List<ArticleTimestampInput>,
        sourceLanguage: SourceLanguage,
        now: Instant
    ): List<ResolvedTime> {
        if (inputs.isEmpty()) return emptyList()
        val zone = ZoneId.of(sourceLanguage.timezone ?: inputs.first().sourceTimezone)
        val context = TimeContext(
            sourceZone = zone,
            now = now,
            extraFormats = sourceLanguage.dateFormats,
            zoneAbbreviations = sourceLanguage.zoneAbbreviations,
            locale = Locale.forLanguageTag(sourceLanguage.language)
        )
        val candidates = inputs.map { input -> parseCandidates(input, sourceLanguage, context) }
        val penalized = TimeResolver.penalizeFeedBatch(candidates.flatten())
        var offset = 0
        return candidates.mapIndexed { index, itemCandidates ->
            val resolvedCandidates = penalized.subList(offset, offset + itemCandidates.size)
            offset += itemCandidates.size
            TimeResolver.resolve(
                resolvedCandidates,
                inputs[index].firstSeen,
                now,
                inputs[index].feedPosition
            )
        }
    }

    private fun parseCandidates(
        input: ArticleTimestampInput,
        source: SourceLanguage,
        context: TimeContext
    ): List<ParsedTime> = buildList {
        input.feedPublishedRaw?.let { raw ->
            parser.parse(raw, context, TimeSource.FeedPublished, TimeKind.Published)?.let(::add)
        }
        input.listingPublishedRaw?.let { raw ->
            parser.parse(raw, context, TimeSource.ListingPublished, TimeKind.Published)?.let(::add)
        }
        input.feedUpdatedRaw?.let { raw ->
            parser.parse(raw, context, TimeSource.FeedUpdated, TimeKind.Updated)?.let(::add)
        }
        input.pagePublishedRaw?.let { raw ->
            parser.parse(
                raw,
                context,
                input.pagePublishedSource ?: TimeSource.PageMeta,
                TimeKind.Published
            )?.let(::add)
        }
        input.pageUpdatedRaw?.let { raw ->
            parser.parse(
                raw,
                context,
                input.pageUpdatedSource ?: TimeSource.PageUpdated,
                TimeKind.Updated
            )?.let(::add)
        }
        parser.parseUrlDate(input.url, context)?.let(::add)
        if (source.extraction.content.bodyDateline) {
            val style = source.dateStyle
            parser.parseBodyDate(input.bodyText, context, style)?.let(::add)
        }
    }
}

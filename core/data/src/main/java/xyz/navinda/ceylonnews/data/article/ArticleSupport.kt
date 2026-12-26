package xyz.navinda.ceylonnews.data.article

import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Instant
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.content.ContentCodec
import xyz.navinda.ceylonnews.data.content.ContentValidator
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.Content
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.store.ArticleBodyEntity
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ImageRef
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleBlockConverter
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ImageReferer
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

internal const val QUIET_UPDATE_MILLIS: Long = 60L * 60 * 1000
internal const val WRONG_TYPE_RETRY_MILLIS: Long = 2_000L

internal fun failureReason(kind: FailureKind?, detail: String?): FailureReason = when (kind) {
    FailureKind.OFFLINE -> FailureReason.OFFLINE

    FailureKind.TIMEOUT -> FailureReason.TIMEOUT

    FailureKind.NETWORK -> FailureReason.NETWORK

    FailureKind.HTTP -> {
        val status = detail?.let {
            Regex("""(?:status_)?(\d{3})""").find(it)?.groupValues?.get(1)?.toInt()
        }
        if (status == 404 || status == 410) {
            FailureReason.REMOVED_BY_PUBLISHER
        } else {
            FailureReason.PUBLISHER_ERROR
        }
    }

    FailureKind.RATE_LIMITED -> FailureReason.RATE_LIMITED

    FailureKind.ROBOTS -> FailureReason.ROBOTS

    FailureKind.BOT_CHECK -> FailureReason.BOT_CHECK

    FailureKind.NEEDS_FOREGROUND -> FailureReason.NEEDS_FOREGROUND

    FailureKind.TOO_LARGE -> FailureReason.TOO_LARGE

    FailureKind.OTHER_DOMAIN -> FailureReason.OTHER_DOMAIN

    FailureKind.WRONG_TYPE -> FailureReason.WRONG_TYPE

    FailureKind.NO_ITEMS -> FailureReason.NO_ITEMS

    FailureKind.NO_BODY -> FailureReason.NO_BODY

    FailureKind.CHECKS_FAILED -> FailureReason.CHECKS_FAILED

    FailureKind.REFETCH -> FailureReason.REFETCH

    null -> FailureReason.UNKNOWN
}

internal fun failureFor(
    kind: FailureKind?,
    detail: String?,
    publisherUrl: String,
    retryAt: Instant? = null,
    usingFallback: Boolean = false
): ArticleFailure = ArticleFailure(
    kind = kind,
    reason = failureReason(kind, detail),
    detail = detail,
    publisherUrl = publisherUrl,
    retryAt = retryAt,
    usingFallback = usingFallback
)

internal fun ArticleResult.problemKind(): FailureKind? = when (this) {
    is ArticleResult.Failed -> kind
    is ArticleResult.Success -> failure
}

internal fun ArticleResult.problemRetryAt(): Instant? = when (this) {
    is ArticleResult.Failed -> retryAt
    is ArticleResult.Success -> retryAt
}

internal fun sourceOfExtractor(value: String?): ArticleAs? =
    ArticleAs.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }

internal fun sourceRank(source: ArticleAs?): Int = when (source) {
    ArticleAs.PAGE, ArticleAs.JSON -> 3
    ArticleAs.INLINE -> 2
    ArticleAs.EXCERPT -> 1
    null -> 0
}

internal fun oldSourceRank(extractor: String?): Int =
    sourceOfExtractor(extractor)?.let(::sourceRank) ?: sourceRank(ArticleAs.INLINE)

internal fun codePointLength(text: String): Int =
    text.codePointCount(0, text.length)

/**
 * Whether a raw answer is worth keeping for another try. Only a real page or answer
 * counts, and a refused request or a bot check must not replace a good copy.
 */
internal fun RawArticle.isWorthStoring(resultFailure: FailureKind? = null): Boolean {
    if (content.isNullOrBlank() && inlineBody.isNullOrBlank()) return false
    val rawFailure = failure
    if (rawFailure != null && !rawFailure.isRecipeProblem) return false
    if (resultFailure != null && !resultFailure.isRecipeProblem) return false
    return true
}

/** Applies the replacement rules so a worse or shorter answer never overwrites good text. */
internal fun replacementAllowed(
    existing: ArticleBodyEntity?,
    result: ArticleResult.Success,
    storedUpdatedAtMillis: Long?,
    recipeChanged: Boolean = false,
    saved: Boolean = false,
    rawStored: Boolean = false
): Boolean {
    val oldText = existing?.text
    if (oldText.isNullOrBlank()) return result.text.isNotBlank()
    if (result.text.isBlank()) return false
    if (sourceRank(result.source) < oldSourceRank(existing.extractor)) return false
    if (recipeChanged && !saved && rawStored && result.failure == null) return true
    val oldLength = codePointLength(oldText).toLong()
    val newLength = codePointLength(result.text).toLong()
    if (newLength * 100 >= oldLength * 60) return true
    val updated = result.updated
    return updated != null &&
        (storedUpdatedAtMillis == null || updated.at.toEpochMilli() > storedUpdatedAtMillis)
}

/** Whether saved list text or an excerpt has an earlier recipe entry that needs a request. */
internal fun hasEarlierRequest(extractor: String?, recipe: Recipe): Boolean {
    val saved = sourceOfExtractor(extractor) ?: return false
    if (saved != ArticleAs.INLINE && saved != ArticleAs.EXCERPT) return false
    val entries = recipe.article.from
    val matching = entries.indexOfFirst { it.kind == saved }.let {
        if (it <
            0
        ) {
            entries.size
        } else {
            it
        }
    }
    return entries.take(matching).any { entry ->
        (entry.kind == ArticleAs.PAGE || entry.kind == ArticleAs.JSON) && entry.fetch != null
    }
}

internal fun isBodyStale(body: ArticleBodyEntity, pipeline: CatalogPipeline): Boolean {
    val current = pipeline.hashes?.article ?: return false
    return body.articleHash != current
}

internal fun isQuietUpdateDue(
    body: ArticleBodyEntity,
    row: StoredArticleEntity,
    nowMillis: Long
): Boolean {
    val last = body.checkedAt ?: body.fetchedAt ?: row.changedAt ?: row.firstSeenAt
    return nowMillis - last >= QUIET_UPDATE_MILLIS
}

internal fun decodeContent(body: ArticleBodyEntity?): Content? {
    val bytes = body?.blocks ?: return null
    val json = String(bytes, StandardCharsets.UTF_8)
    val blocks = ContentCodec.decode(json)
    return ContentValidator.parse(ArticleBlockConverter.VERSION, blocks)
}

internal fun imageRefererFor(recipe: Recipe?, url: String): String? {
    val mode = recipe?.article?.image?.referer ?: ImageReferer.ARTICLE
    return when (mode) {
        ImageReferer.ARTICLE -> url
        ImageReferer.SITE -> originOf(url)
        ImageReferer.NONE -> null
    }
}

private fun originOf(url: String): String? = runCatching {
    val uri = URI(url)
    val scheme = uri.scheme ?: return@runCatching null
    val host = uri.host ?: return@runCatching null
    val port = if (uri.port == -1) "" else ":${uri.port}"
    "$scheme://$host$port/"
}.getOrNull()

internal fun summaryOf(row: StoredArticleEntity, recipe: Recipe?): ArticleSummary = ArticleSummary(
    id = row.articleId,
    sourceId = row.sourceId,
    sourceName = row.sourceName,
    title = row.title,
    url = row.url,
    language = Language.fromCode(row.language),
    ingestedAtMillis = row.firstSeenAt,
    excerpt = row.excerpt,
    imageUrl = row.imageUrl,
    imageWidth = row.imageWidth,
    imageHeight = row.imageHeight,
    imageReferer = row.imageReferer ?: imageRefererFor(recipe, row.url),
    publishedAtMillis = row.publishedAt,
    updatedAtMillis = row.updatedAt,
    timePrecision = row.timePrecision ?: "day",
    timeConfidence = row.timeConfidence ?: 0,
    timeKind = "added",
    timeStatus = row.timeStatus ?: "missing",
    publishedZone = row.timeZone,
    wordCount = row.wordCount
)

internal fun articleRefFor(row: StoredArticleEntity, savedRaw: RawArticle?): ArticleRef =
    ArticleRef(
        url = row.url,
        ref = row.ref,
        title = row.title,
        time = rowTime(row),
        image = rowImage(row),
        inlineBody = savedRaw?.inlineBody,
        excerpt = savedRaw?.excerpt ?: row.excerptRaw ?: row.excerpt
    )

private fun rowTime(row: StoredArticleEntity): ParsedTime? {
    val at = row.publishedAt ?: return null
    return ParsedTime(
        at = Instant.ofEpochMilli(at),
        precision = precisionOf(row.timePrecision),
        source = sourceOf(row.timeSource) ?: TimeSource.LIST,
        confidence = row.timeConfidence ?: 0,
        text = row.timeRaw,
        zone = row.timeZone
    )
}

private fun rowImage(row: StoredArticleEntity): ImageRef? {
    val url = row.imageUrl ?: return null
    return ImageRef(url = url, width = row.imageWidth, height = row.imageHeight)
}

internal fun precisionOf(value: String?): TimePrecision =
    runCatching { TimePrecision.valueOf(value.orEmpty().uppercase()) }
        .getOrDefault(TimePrecision.DAY)

internal fun sourceOf(value: String?): TimeSource? =
    runCatching { TimeSource.valueOf(value.orEmpty().uppercase()) }.getOrNull()

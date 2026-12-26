package xyz.navinda.ceylonnews.data.repository

import java.security.MessageDigest
import xyz.navinda.ceylonnews.data.article.contentHash
import xyz.navinda.ceylonnews.data.content.StoredContentCodec
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.reading.countWords
import xyz.navinda.ceylonnews.ingest.clean.ArticleCleanup
import xyz.navinda.ceylonnews.ingest.clean.PreparedArticle
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.discovery.SourceArticleCandidate
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleBlockConverter
import xyz.navinda.ceylonnews.ingest.extraction.ExtractedArticlePage
import xyz.navinda.ceylonnews.ingest.time.ResolvedTime
import xyz.navinda.ceylonnews.ingest.time.TimeStatus

internal data class StoredArticle(val article: ArticleEntity, val content: ArticleContentEntity)

/** Converts validated ingest output into bounded local rows. */
internal object ArticleRecordFactory {
    fun summary(
        source: SourceConfig,
        language: SourceLanguage,
        candidate: SourceArticleCandidate,
        now: Long,
        time: ResolvedTime,
        discoveredVia: String = "feed"
    ): ArticleEntity = ArticleEntity(
        id = articleId(candidate.url),
        sourceId = source.id,
        sourceName = source.name,
        title = ArticleCleanup.cleanTitle(candidate.title.orEmpty()),
        url = candidate.url,
        language = Language.fromCode(language.language).code.ifEmpty { language.language },
        ingestedAt = now,
        excerpt = candidate.excerpt?.let(ArticleCleanup::cleanText),
        imageUrl = candidate.imageUrl,
        imageReferer = candidate.url,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = now,
        feedPosition = candidate.feedPosition,
        rowUpdatedAt = now,
        state = "summary",
        sourceRevision = source.revision,
        discoveredVia = discoveredVia
    ).withResolvedTime(time)

    private fun articleId(url: String): String = MessageDigest.getInstance("SHA-256")
        .digest(url.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun prepared(
        current: ArticleEntity,
        page: ExtractedArticlePage,
        prepared: PreparedArticle,
        sourceRevision: Int,
        now: Long,
        preserveTimeOnMissing: Boolean = false
    ): StoredArticle? {
        if (!prepared.accepted) return null
        val json = prepared.blocksJson
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        if (jsonBytes.size > StoredContentCodec.MAX_BLOCK_BYTES) return null
        val bodyText = StoredContentCodec.truncateUtf8(
            prepared.bodyText,
            StoredContentCodec.MAX_TEXT_BYTES
        )
        val bodyHtml = StoredContentCodec.truncateUtf8(
            prepared.bodyHtml,
            StoredContentCodec.MAX_HTML_BYTES
        )
        val compressed = StoredContentCodec.encode(json)
        val image = page.image
        val time = prepared.resolvedTime
        val updated = current.copy(
            title = prepared.title,
            url = prepared.canonicalUrl,
            language = prepared.language,
            excerpt = prepared.excerpt,
            imageUrl = image?.url ?: current.imageUrl,
            imageReferer = image?.referer ?: current.imageReferer,
            imageWidth = image?.width ?: current.imageWidth,
            imageHeight = image?.height ?: current.imageHeight,
            fetchedAt = now,
            contentFetchedAt = now,
            wordCount = countWords(bodyText),
            rowUpdatedAt = now,
            state = "content",
            sourceRevision = sourceRevision,
            claimOwner = null,
            claimUntil = null
        )
        val article = if (preserveTimeOnMissing &&
            time.status == TimeStatus.Missing &&
            current.publishedAt != null
        ) {
            updated
        } else {
            updated.withResolvedTime(time)
        }
        val content = ArticleContentEntity(
            articleId = article.id,
            blocksVersion = ArticleBlockConverter.VERSION,
            blocksJson = "",
            contentText = bodyText,
            fetchedAt = now,
            blocksGzip = compressed,
            bodyBytes = compressed.size + bodyText.toByteArray(Charsets.UTF_8).size +
                bodyHtml.toByteArray(Charsets.UTF_8).size,
            extractor = prepared.extractor,
            contentHash = contentHash(json),
            bodyHtml = bodyHtml
        )
        return StoredArticle(article, content)
    }

    private fun ArticleEntity.withResolvedTime(time: ResolvedTime): ArticleEntity = copy(
        publishedAt = time.publishedAt?.toEpochMilli(),
        timePrecision = time.precision.name.lowercase(),
        timeConfidence = time.confidence.value,
        timeSource = time.source?.name?.lowercase(),
        timeKind = time.kind.name.lowercase(),
        timeStatus = time.status.name.lowercase(),
        publishedRaw = time.raw,
        publishedZone = time.zone?.id,
        updatedAt = time.updatedAt?.toEpochMilli(),
        sortAt = time.sortAt.toEpochMilli()
    )
}

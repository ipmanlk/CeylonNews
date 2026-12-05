package xyz.navinda.ceylonnews.data.repository

import java.security.MessageDigest
import xyz.navinda.ceylonnews.data.content.StoredContentCodec
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.reading.countWords
import xyz.navinda.ceylonnews.ingest.clean.ArticleCleanup
import xyz.navinda.ceylonnews.ingest.clean.PreparedArticle
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.discovery.SourceArticleCandidate
import xyz.navinda.ceylonnews.ingest.extraction.ExtractedArticlePage
import xyz.navinda.ceylonnews.ingest.time.ResolvedTime

data class StoredArticle(val article: ArticleEntity, val content: ArticleContentEntity)

/** Converts validated ingest output into bounded local rows. */
object ArticleRecordFactory {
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
        publishedAt = time.publishedAt?.toEpochMilli(),
        timePrecision = time.precision.name.lowercase(),
        timeConfidence = time.confidence.value,
        timeSource = time.source?.name?.lowercase(),
        timeKind = time.kind.name.lowercase(),
        timeStatus = time.status.name.lowercase(),
        publishedRaw = time.raw,
        publishedZone = time.zone?.id,
        updatedAt = time.updatedAt?.toEpochMilli(),
        feedPosition = candidate.feedPosition,
        sortAt = time.sortAt.toEpochMilli(),
        rowUpdatedAt = now,
        state = "summary",
        sourceRevision = source.revision,
        discoveredVia = discoveredVia
    )

    private fun articleId(url: String): String = MessageDigest.getInstance("SHA-256")
        .digest(url.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun prepared(
        current: ArticleEntity,
        page: ExtractedArticlePage,
        prepared: PreparedArticle,
        sourceRevision: Int,
        now: Long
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
        val article = current.copy(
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
            publishedAt = time.publishedAt?.toEpochMilli(),
            timePrecision = time.precision.name.lowercase(),
            timeConfidence = time.confidence.value,
            timeSource = time.source?.name?.lowercase(),
            timeKind = time.kind.name.lowercase(),
            timeStatus = time.status.name.lowercase(),
            publishedRaw = time.raw,
            publishedZone = time.zone?.id,
            updatedAt = time.updatedAt?.toEpochMilli(),
            sortAt = time.sortAt.toEpochMilli(),
            rowUpdatedAt = now,
            state = "content",
            sourceRevision = sourceRevision,
            claimOwner = null,
            claimUntil = null
        )
        val content = ArticleContentEntity(
            articleId = article.id,
            blocksVersion = 1,
            blocksJson = "",
            contentText = bodyText,
            fetchedAt = now,
            blocksGzip = compressed,
            bodyBytes = compressed.size + bodyText.toByteArray(Charsets.UTF_8).size +
                bodyHtml.toByteArray(Charsets.UTF_8).size,
            extractor = prepared.extractor,
            contentHash = StoredContentCodec.contentHash(json),
            bodyHtml = bodyHtml
        )
        return StoredArticle(article, content)
    }
}

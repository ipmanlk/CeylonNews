package xyz.navinda.ceylonnews.data.mapper

import java.time.Instant
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.db.entity.SourceEntity
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.network.dto.ArticleDetailDto
import xyz.navinda.ceylonnews.data.network.dto.ArticleDto
import xyz.navinda.ceylonnews.data.network.dto.SourceDto

/**
 * Maps an article from the wire into its cached row. A timestamp the server
 * promised but did not send correctly fails the item instead of silently
 * defaulting to now.
 */
fun ArticleDto.toEntity(fetchedAt: Long): ArticleEntity? {
    val ingestedMillis =
        runCatching { Instant.parse(ingestedAt).toEpochMilli() }.getOrNull() ?: return null
    return ArticleEntity(
        id = id,
        sourceId = source.id,
        sourceName = source.name,
        title = title,
        url = url,
        language = Language.fromCode(language).code.ifEmpty { language },
        ingestedAt = ingestedMillis,
        excerpt = excerpt,
        imageUrl = image?.url,
        imageWidth = image?.width,
        imageHeight = image?.height,
        fetchedAt = fetchedAt
    )
}

fun ArticleEntity.toSummary(): ArticleSummary = ArticleSummary(
    id = id,
    sourceId = sourceId,
    sourceName = sourceName,
    title = title,
    url = url,
    language = Language.fromCode(language),
    ingestedAtMillis = ingestedAt,
    excerpt = excerpt,
    imageUrl = imageUrl,
    imageWidth = imageWidth,
    imageHeight = imageHeight
)

fun SourceDto.toEntity(fetchedAt: Long): SourceEntity = SourceEntity(
    id = id,
    name = name,
    languages = languages.joinToString(","),
    homepage = homepage,
    fetchedAt = fetchedAt
)

/** The detail payload maps to the same cached row as a list item. */
fun ArticleDetailDto.toEntity(fetchedAt: Long): ArticleEntity? {
    val ingestedMillis =
        runCatching { Instant.parse(ingestedAt).toEpochMilli() }.getOrNull() ?: return null
    return ArticleEntity(
        id = id,
        sourceId = source.id,
        sourceName = source.name,
        title = title,
        url = url,
        language = Language.fromCode(language).code.ifEmpty { language },
        ingestedAt = ingestedMillis,
        excerpt = excerpt,
        imageUrl = image?.url,
        imageWidth = image?.width,
        imageHeight = image?.height,
        fetchedAt = fetchedAt
    )
}

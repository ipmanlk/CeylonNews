package xyz.navinda.ceylonnews.data.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SourceRefDto(val id: String, val name: String)

@Serializable
data class ImageDto(val url: String, val width: Int? = null, val height: Int? = null)

/**
 * One article as the feed and search endpoints return it. `ingested_at` is the
 * only timestamp the product uses; it arrives as RFC 3339 text.
 */
@Serializable
data class ArticleDto(
    val id: String,
    val source: SourceRefDto,
    val title: String,
    val url: String,
    val language: String,
    @SerialName("ingested_at") val ingestedAt: String,
    val excerpt: String? = null,
    val image: ImageDto? = null,
    val relevance: Double? = null,
    val snippet: String? = null
)

@Serializable
data class SourceDto(
    val id: String,
    val name: String,
    val languages: List<String> = emptyList(),
    val homepage: String? = null
)

@Serializable
data class ListEnvelope<T>(
    val items: List<T> = emptyList(),
    @SerialName("next_cursor") val nextCursor: String? = null,
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("generated_at") val generatedAt: String? = null
)

@Serializable
data class SourcesEnvelope(
    val items: List<SourceDto> = emptyList(),
    @SerialName("generated_at") val generatedAt: String? = null
)

@Serializable
data class HealthDto(
    val status: String,
    val version: String,
    @SerialName("git_sha") val gitSha: String? = null,
    val db: String? = null
)

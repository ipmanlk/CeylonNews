package xyz.navinda.ceylonnews.data.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * The article body as the server sends it. The blocks stay as raw JSON here; the
 * content parser turns them into the render model.
 */
@Serializable
data class ContentDto(val version: Int = 0, val blocks: List<JsonElement> = emptyList())

@Serializable
data class ArticleDetailDto(
    val id: String,
    val source: SourceRefDto,
    val title: String,
    val url: String,
    val language: String,
    @SerialName("ingested_at") val ingestedAt: String,
    val excerpt: String? = null,
    val image: ImageDto? = null,
    val content: ContentDto? = null,
    @SerialName("content_text") val contentText: String? = null
)

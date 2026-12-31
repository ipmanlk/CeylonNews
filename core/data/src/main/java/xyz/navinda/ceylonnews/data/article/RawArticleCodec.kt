package xyz.navinda.ceylonnews.data.article

import java.time.Instant
import kotlinx.serialization.Serializable
import xyz.navinda.ceylonnews.data.serialization.CnJson
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ImageRef
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs

@Serializable
internal data class StoredTimeDto(
    val at: Long? = null,
    val precision: String? = null,
    val source: String? = null,
    val confidence: Int = 0,
    val text: String? = null,
    val zone: String? = null
)

@Serializable
internal data class StoredImageDto(val url: String, val width: Int? = null, val height: Int? = null)

/** The complete reduced answer kept on disk so a changed recipe can read it again. */
@Serializable
internal data class StoredRawDto(
    val url: String,
    val finalUrl: String? = null,
    val ref: String? = null,
    val status: Int = 200,
    val contentType: String? = null,
    val fetchedAt: Long? = null,
    val content: String? = null,
    val title: String? = null,
    val time: StoredTimeDto? = null,
    val image: StoredImageDto? = null,
    val inlineBody: String? = null,
    val excerpt: String? = null,
    val kind: String? = null,
    val failure: String? = null,
    val retryAt: Long? = null,
    val detail: String? = null,
    val tried: List<String> = emptyList(),
    val entryIndex: Int? = null,
    val answerNow: Long? = null
)

internal object RawArticleCodec {
    fun encode(raw: RawArticle): String = CnJson.encodeToString(
        StoredRawDto.serializer(),
        raw.toDto()
    )

    fun decode(json: String): RawArticle = CnJson.decodeFromString(
        StoredRawDto.serializer(),
        json
    ).toRaw()

    private fun RawArticle.toDto(): StoredRawDto = StoredRawDto(
        url = url,
        finalUrl = finalUrl,
        ref = ref,
        status = status,
        contentType = contentType,
        fetchedAt = fetchedAt?.toEpochMilli(),
        content = content,
        title = title,
        time = time?.let {
            StoredTimeDto(
                it.at.toEpochMilli(),
                it.precision.name,
                it.source.name,
                it.confidence,
                it.text,
                it.zone
            )
        },
        image = image?.let { StoredImageDto(it.url, it.width, it.height) },
        inlineBody = inlineBody,
        excerpt = excerpt,
        kind = kind?.name,
        failure = failure?.name,
        retryAt = retryAt?.toEpochMilli(),
        detail = detail,
        tried = tried,
        entryIndex = entryIndex,
        answerNow = answerNow?.toEpochMilli()
    )

    private fun StoredRawDto.toRaw(): RawArticle = RawArticle(
        url = url,
        finalUrl = finalUrl,
        ref = ref,
        status = status,
        contentType = contentType,
        fetchedAt = fetchedAt?.let(Instant::ofEpochMilli),
        content = content,
        title = title,
        time = time?.let { dto ->
            val at = dto.at ?: return@let null
            val precision = runCatching {
                TimePrecision.valueOf(dto.precision.orEmpty().uppercase())
            }.getOrDefault(TimePrecision.DAY)
            val source = runCatching {
                TimeSource.valueOf(dto.source.orEmpty().uppercase())
            }.getOrDefault(TimeSource.LIST)
            ParsedTime(
                Instant.ofEpochMilli(at),
                precision,
                source,
                dto.confidence,
                dto.text,
                dto.zone
            )
        },
        image = image?.let { ImageRef(it.url, it.width, it.height) },
        inlineBody = inlineBody,
        excerpt = excerpt,
        kind = kind?.let { runCatching { ArticleAs.valueOf(it) }.getOrNull() },
        failure = failure?.let { runCatching { FailureKind.valueOf(it) }.getOrNull() },
        retryAt = retryAt?.let(Instant::ofEpochMilli),
        detail = detail,
        tried = tried,
        entryIndex = entryIndex,
        answerNow = answerNow?.let(Instant::ofEpochMilli)
    )
}

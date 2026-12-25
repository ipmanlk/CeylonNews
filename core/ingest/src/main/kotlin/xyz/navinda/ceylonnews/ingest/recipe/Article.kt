package xyz.navinda.ceylonnews.ingest.recipe

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * How one article is fetched, read, cleaned and judged. The `from` list is tried in
 * order until an entry passes the checks and the quality rules.
 */
@Serializable
data class Article(
    val from: List<ArticleSource> = RecipeDefaults.ARTICLE_FROM,
    val body: Value = RecipeDefaults.ARTICLE_BODY,
    val title: Value = RecipeDefaults.ARTICLE_TITLE,
    val published: Value = RecipeDefaults.ARTICLE_PUBLISHED,
    val updated: Value = RecipeDefaults.ARTICLE_UPDATED,
    val image: ArticleImage = ArticleImage(),
    val clean: Clean = RecipeDefaults.CLEAN,
    val checks: List<Check>? = null,
    val quality: Quality = RecipeDefaults.QUALITY
)

/** One place the text may come from. Entries carry their own overrides for clean and quality. */
@Serializable
data class ArticleSource(
    @SerialName("as")
    val kind: ArticleAs,
    val fetch: Fetch? = null,
    val embedded: Embedded? = null,
    val body: Value? = null,
    val title: Value? = null,
    val published: Value? = null,
    val updated: Value? = null,
    val clean: CleanOverride? = null,
    val quality: QualityOverride? = null
)

@Serializable
enum class ArticleAs {
    @SerialName("page")
    PAGE,

    @SerialName("json")
    JSON,

    @SerialName("inline")
    INLINE,

    @SerialName("excerpt")
    EXCERPT
}

/** Where the lead image may come from, and what makes one unacceptable. */
@Serializable
data class ArticleImage(
    val from: List<ImageSource> = RecipeDefaults.IMAGE_FROM,
    val reject: List<RecipePattern> = RecipeDefaults.IMAGE_REJECT,
    @SerialName("min_width")
    val minWidth: Int = RecipeDefaults.IMAGE_MIN_WIDTH,
    val referer: ImageReferer = ImageReferer.ARTICLE,
    @SerialName("lazy_attributes")
    val lazyAttributes: List<String> = RecipeDefaults.IMAGE_LAZY_ATTRIBUTES
)

/** One image source: an extractor, or the list's image, or the first good image in the text. */
@Serializable(with = ImageSourceSerializer::class)
sealed interface ImageSource {
    data object Card : ImageSource

    data object Body : ImageSource

    @Serializable
    data class Given(val extractor: Extractor) : ImageSource
}

@Serializable
enum class ImageReferer {
    @SerialName("article")
    ARTICLE,

    @SerialName("site")
    SITE,

    @SerialName("none")
    NONE
}

/** Removing junk from the text, in the order the recipe format gives. */
@Serializable
data class Clean(
    val remove: List<String> = RecipeDefaults.CLEAN.remove,
    @SerialName("remove_words")
    val removeWords: List<String> = RecipeDefaults.CLEAN.removeWords,
    val leading: List<BlockOp> = RecipeDefaults.CLEAN.leading,
    val trailing: List<BlockOp> = RecipeDefaults.CLEAN.trailing,
    val anywhere: List<BlockOp> = RecipeDefaults.CLEAN.anywhere,
    val tidy: Tidy = RecipeDefaults.CLEAN.tidy
)

/** One text-block operation; exactly one field is set. */
@Serializable
data class BlockOp(
    @SerialName("drop_if")
    val dropIf: RecipePattern? = null,
    @SerialName("drop_words")
    val dropWords: String? = null,
    val cut: RecipePattern? = null,
    val replace: List<Replacement>? = null
)

/** Built-in removals at the end of the text, each switched on or off. */
@Serializable
data class Tidy(
    @SerialName("repeated_title")
    val repeatedTitle: Boolean = true,
    @SerialName("section_label")
    val sectionLabel: Boolean = true,
    @SerialName("trailing_links")
    val trailingLinks: Boolean = true,
    @SerialName("date_lines")
    val dateLines: Boolean = true,
    @SerialName("legal_footer")
    val legalFooter: Boolean = true
)

/** Is this a real article? */
@Serializable
data class Quality(
    @SerialName("min_chars")
    val minChars: Int = RecipeDefaults.QUALITY_MIN_CHARS,
    @SerialName("min_chars_selected")
    val minCharsSelected: Int = RecipeDefaults.QUALITY_MIN_CHARS_SELECTED,
    @SerialName("max_link_share")
    val maxLinkShare: Double = RecipeDefaults.QUALITY_MAX_LINK_SHARE,
    @SerialName("needs_sentence")
    val needsSentence: Boolean = RecipeDefaults.QUALITY_NEEDS_SENTENCE,
    @SerialName("image_credit")
    val imageCredit: Int = RecipeDefaults.QUALITY_IMAGE_CREDIT,
    @SerialName("embed_credit")
    val embedCredit: Int = RecipeDefaults.QUALITY_EMBED_CREDIT,
    @SerialName("max_phrases")
    val maxPhrases: MaxPhrases = MaxPhrases()
)

/** Fail when the text holds more than `max` different phrases from a word list. */
@Serializable
data class MaxPhrases(
    val list: String = RecipeDefaults.QUALITY_PHRASE_LIST,
    val max: Int = RecipeDefaults.QUALITY_PHRASE_MAX
)

object ImageSourceSerializer : KSerializer<ImageSource> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ImageSource")

    override fun serialize(encoder: Encoder, value: ImageSource) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("An image source can only be written as JSON")
        val element = when (value) {
            ImageSource.Card -> JsonPrimitive("card")

            ImageSource.Body -> JsonPrimitive("body")

            is ImageSource.Given ->
                jsonEncoder.json.encodeToJsonElement(Extractor.serializer(), value.extractor)
        }
        jsonEncoder.encodeJsonElement(element)
    }

    override fun deserialize(decoder: Decoder): ImageSource {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("An image source can only be read as JSON")
        val element = jsonDecoder.decodeJsonElement()
        if (element is JsonPrimitive && element.isString) {
            return when (element.content) {
                "card" -> ImageSource.Card
                "body" -> ImageSource.Body
                else -> throw SerializationException("Unknown image source ${element.content}")
            }
        }
        if (element !is JsonObject) {
            throw SerializationException("An image source must be card, body or an extractor")
        }
        return ImageSource.Given(
            jsonDecoder.json.decodeFromJsonElement(Extractor.serializer(), element)
        )
    }
}

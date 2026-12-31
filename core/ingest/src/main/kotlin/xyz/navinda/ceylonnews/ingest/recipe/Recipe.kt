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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One pipeline as the app receives it: eight parts, each merged over the shared files
 * and with every placeholder filled in except the list variables and the pager values.
 */
@Serializable
data class Recipe(
    val site: Site,
    val dates: Dates,
    val words: String,
    val browser: Browser,
    val latest: Listing,
    val history: History,
    val card: Card,
    val article: Article
)

/** The publisher's hosts, time zone, headers and robots rules. */
@Serializable
data class Site(
    val domains: List<String>,
    val hosts: List<String>? = null,
    val timezone: String = RecipeDefaults.TIMEZONE,
    val charset: String? = null,
    val headers: HeaderValues? = null,
    @SerialName("host_aliases")
    val hostAliases: Map<String, String>? = null,
    val identity: List<RecipePattern>? = null,
    val robots: Robots? = null
)

/**
 * Request headers. A `null` value removes the app's own header of that name; an absent
 * name keeps it.
 */
@Serializable(with = HeaderValuesSerializer::class)
data class HeaderValues(val values: Map<String, String?>)

object HeaderValuesSerializer : KSerializer<HeaderValues> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("HeaderValues")

    override fun serialize(encoder: Encoder, value: HeaderValues) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("Headers can only be written as JSON")
        val element = JsonObject(
            value.values.mapValues { (_, text) ->
                if (text == null) JsonNull else JsonPrimitive(text)
            }
        )
        jsonEncoder.encodeJsonElement(element)
    }

    override fun deserialize(decoder: Decoder): HeaderValues {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("Headers can only be read as JSON")
        val element = jsonDecoder.decodeJsonElement() as? JsonObject
            ?: throw SerializationException("Headers must be a JSON object")
        val values = element.entries.associate { (name, value) ->
            name to when (value) {
                is JsonNull -> null
                is JsonPrimitive -> value.content
                else -> throw SerializationException("Header $name must be text or null")
            }
        }
        return HeaderValues(values)
    }
}

/** `robots` overrides. Ignoring robots needs a written reason. */
@Serializable
data class Robots(
    val ignore: Boolean? = null,
    val reason: String? = null,
    @SerialName("delay_ms")
    val delayMs: Int? = null
)

/** Extra date formats, short zone names and day-month order. */
@Serializable
data class Dates(
    val formats: List<String> = emptyList(),
    val zones: Map<String, String> = emptyMap(),
    val order: DateOrder = DateOrder.DAY_MONTH_YEAR
)

@Serializable
enum class DateOrder {
    @SerialName("dmy")
    DAY_MONTH_YEAR,

    @SerialName("mdy")
    MONTH_DAY_YEAR
}

/**
 * Browser settings for pages that only work in a real browser. Every field here is
 * filled by the build, so the app never invents one.
 */
@Serializable
data class Browser(
    @SerialName("wait_for")
    val waitFor: String? = null,
    @SerialName("quiet_ms")
    val quietMs: Int = RecipeDefaults.BROWSER_QUIET_MS,
    @SerialName("max_ms")
    val maxMs: Int = RecipeDefaults.BROWSER_MAX_MS,
    val scroll: Boolean = false,
    val images: Boolean = false,
    /** Whether the publisher's style sheets load. */
    val styles: Boolean = false,
    /** Whether the publisher's script files load. Scripts written in the page always run. */
    val scripts: Boolean = true,
    @SerialName("allow_scripts")
    val allowScripts: List<String> = emptyList(),
    @SerialName("allow_xhr")
    val allowXhr: List<String> = emptyList(),
    val dismiss: List<String> = emptyList(),
    val capture: BrowserCapture = BrowserCapture.DOM
)

@Serializable
enum class BrowserCapture {
    @SerialName("dom")
    DOM,

    @SerialName("text")
    TEXT
}

/** Steps for the list's and the article's titles and excerpts. HTML is plain text first. */
@Serializable
data class Card(
    val title: List<TextOp> = RecipeDefaults.CARD_TITLE,
    val excerpt: List<TextOp> = RecipeDefaults.CARD_EXCERPT
)

/** One text operation; exactly one field is set. */
@Serializable
data class TextOp(
    val cut: RecipePattern? = null,
    @SerialName("cut_start")
    val cutStart: RecipePattern? = null,
    @SerialName("cut_end")
    val cutEnd: RecipePattern? = null,
    @SerialName("cut_from")
    val cutFrom: RecipePattern? = null,
    val replace: List<Replacement>? = null
)

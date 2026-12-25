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
import kotlinx.serialization.json.contentOrNull

/** How older stories are listed, or why that is impossible. */
@Serializable(with = HistorySerializer::class)
sealed interface History {
    @Serializable
    data class Missing(val none: String) : History

    @Serializable
    data class Pages(
        val fetch: Fetch,
        val parse: HistoryParse,
        val lists: List<HistoryList>,
        val pager: Pager,
        val time: ListingTime = ListingTime.EXACT,
        @SerialName("order_slack_minutes")
        val orderSlackMinutes: Int = RecipeDefaults.HISTORY_ORDER_SLACK_MINUTES,
        @SerialName("joins_home")
        val joinsHome: Boolean = RecipeDefaults.HISTORY_JOINS_HOME,
        @SerialName("max_age_days")
        val maxAgeDays: Int = RecipeDefaults.HISTORY_MAX_AGE_DAYS,
        @SerialName("recheck_days")
        val recheckDays: Int = RecipeDefaults.HISTORY_RECHECK_DAYS,
        val links: List<LinkOp>? = null,
        val checks: List<Check>? = null,
        val fill: List<Fill>? = null
    ) : History
}

/**
 * The least exact time a list gives: `exact`, `hour`, `day`, or `modified` when a date
 * may be the time of an edit.
 */
@Serializable
enum class ListingTime {
    @SerialName("exact")
    EXACT,

    @SerialName("hour")
    HOUR,

    @SerialName("day")
    DAY,

    @SerialName("modified")
    MODIFIED
}

/** One older-story list. Every list shares the history `fetch` and `parse`. */
@Serializable
data class HistoryList(val id: String, val vars: Map<String, String>? = null)

object HistorySerializer : KSerializer<History> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("History")

    override fun serialize(encoder: Encoder, value: History) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("History can only be written as JSON")
        val element = when (value) {
            is History.Missing -> jsonEncoder.json.encodeToJsonElement(
                History.Missing.serializer(),
                value
            )

            is History.Pages -> jsonEncoder.json.encodeToJsonElement(
                History.Pages.serializer(),
                value
            )
        }
        jsonEncoder.encodeJsonElement(element)
    }

    override fun deserialize(decoder: Decoder): History {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("History can only be read as JSON")
        val element = jsonDecoder.decodeJsonElement() as? JsonObject
            ?: throw SerializationException("History must be a JSON object")
        return if (element.containsKey("none")) {
            jsonDecoder.json.decodeFromJsonElement(History.Missing.serializer(), element)
        } else {
            jsonDecoder.json.decodeFromJsonElement(History.Pages.serializer(), element)
        }
    }
}

/** How a list moves to older pages. */
@Serializable(with = PagerSerializer::class)
sealed interface Pager {
    @Serializable
    data class None(val by: PagerBy = PagerBy.NONE) : Pager

    @Serializable
    data class Time(
        val by: PagerBy = PagerBy.TIME,
        val format: PagerTimeFormat = PagerTimeFormat.ISO_UTC,
        @SerialName("overlap_ms")
        val overlapMs: Int = RecipeDefaults.PAGER_TIME_OVERLAP_MS,
        val ties: String? = null
    ) : Pager

    @Serializable
    data class Page(
        val by: PagerBy = PagerBy.PAGE,
        val first: Int = RecipeDefaults.PAGER_PAGE_FIRST
    ) : Pager

    @Serializable
    data class Offset(
        val by: PagerBy = PagerBy.OFFSET,
        val step: Int,
        val first: Int = RecipeDefaults.PAGER_OFFSET_FIRST
    ) : Pager

    @Serializable
    data class Next(val by: PagerBy = PagerBy.NEXT, val take: Value, val first: String? = null) :
        Pager

    @Serializable
    data class Date(
        val by: PagerBy = PagerBy.DATE,
        val step: DateStep,
        val weekday: Weekday? = null
    ) : Pager

    @Serializable
    data class Segments(val by: PagerBy = PagerBy.SEGMENTS, val match: RecipePattern? = null) :
        Pager
}

@Serializable
enum class PagerBy {
    @SerialName("none")
    NONE,

    @SerialName("time")
    TIME,

    @SerialName("page")
    PAGE,

    @SerialName("offset")
    OFFSET,

    @SerialName("next")
    NEXT,

    @SerialName("date")
    DATE,

    @SerialName("segments")
    SEGMENTS
}

@Serializable
enum class PagerTimeFormat {
    @SerialName("iso_utc")
    ISO_UTC,

    @SerialName("iso_local")
    ISO_LOCAL,

    @SerialName("epoch_s")
    EPOCH_S,

    @SerialName("epoch_ms")
    EPOCH_MS
}

@Serializable
enum class DateStep {
    @SerialName("day")
    DAY,

    @SerialName("week")
    WEEK
}

@Serializable
enum class Weekday {
    @SerialName("monday")
    MONDAY,

    @SerialName("tuesday")
    TUESDAY,

    @SerialName("wednesday")
    WEDNESDAY,

    @SerialName("thursday")
    THURSDAY,

    @SerialName("friday")
    FRIDAY,

    @SerialName("saturday")
    SATURDAY,

    @SerialName("sunday")
    SUNDAY
}

object PagerSerializer : KSerializer<Pager> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("Pager")

    override fun serialize(encoder: Encoder, value: Pager) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("A pager can only be written as JSON")
        val element = when (value) {
            is Pager.None -> jsonEncoder.json.encodeToJsonElement(Pager.None.serializer(), value)

            is Pager.Time -> jsonEncoder.json.encodeToJsonElement(Pager.Time.serializer(), value)

            is Pager.Page -> jsonEncoder.json.encodeToJsonElement(Pager.Page.serializer(), value)

            is Pager.Offset -> jsonEncoder.json.encodeToJsonElement(
                Pager.Offset.serializer(),
                value
            )

            is Pager.Next -> jsonEncoder.json.encodeToJsonElement(Pager.Next.serializer(), value)

            is Pager.Date -> jsonEncoder.json.encodeToJsonElement(Pager.Date.serializer(), value)

            is Pager.Segments -> jsonEncoder.json.encodeToJsonElement(
                Pager.Segments.serializer(),
                value
            )
        }
        jsonEncoder.encodeJsonElement(element)
    }

    override fun deserialize(decoder: Decoder): Pager {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("A pager can only be read as JSON")
        val element = jsonDecoder.decodeJsonElement() as? JsonObject
            ?: throw SerializationException("A pager must be a JSON object")
        val by = (element["by"] as? JsonPrimitive)?.contentOrNull
        return when (by) {
            "none" -> jsonDecoder.json.decodeFromJsonElement(Pager.None.serializer(), element)

            "time" -> jsonDecoder.json.decodeFromJsonElement(Pager.Time.serializer(), element)

            "page" -> jsonDecoder.json.decodeFromJsonElement(Pager.Page.serializer(), element)

            "offset" -> jsonDecoder.json.decodeFromJsonElement(Pager.Offset.serializer(), element)

            "next" -> jsonDecoder.json.decodeFromJsonElement(Pager.Next.serializer(), element)

            "date" -> jsonDecoder.json.decodeFromJsonElement(Pager.Date.serializer(), element)

            "segments" -> jsonDecoder.json.decodeFromJsonElement(
                Pager.Segments.serializer(),
                element
            )

            else -> throw SerializationException("A pager needs a known by, not $by")
        }
    }
}

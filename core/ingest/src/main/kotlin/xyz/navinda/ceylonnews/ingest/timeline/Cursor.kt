package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * How to continue from where a list stopped. There is one shape for each pager in the
 * recipe format, so a saved position always says how it was made.
 */
@Serializable
sealed interface Cursor {
    /** One request holds everything, so there is nothing to continue. */
    @Serializable
    @SerialName("none")
    data object None : Cursor

    /** The oldest time reached, plus the same-second page when ties are paged. */
    @Serializable
    @SerialName("time")
    data class Time(
        @Serializable(with = IsoInstantSerializer::class)
        val before: Instant,
        @SerialName("ties_page")
        val tiesPage: Int? = null,
        /** The ids on the page that saved this ties place, which prove it has not shifted. */
        @SerialName("mark_keys")
        val markKeys: List<String> = emptyList()
    ) : Cursor

    /** A page number with the ids of its stories and when it was used. */
    @Serializable
    @SerialName("page")
    data class Page(
        val page: Int,
        @SerialName("mark_keys")
        val markKeys: List<String> = emptyList(),
        @SerialName("used_at")
        @Serializable(with = IsoInstantSerializer::class)
        val usedAt: Instant? = null
    ) : Cursor

    /** An offset with the ids of its stories and when it was used. */
    @Serializable
    @SerialName("offset")
    data class Offset(
        val offset: Int,
        @SerialName("mark_keys")
        val markKeys: List<String> = emptyList(),
        @SerialName("used_at")
        @Serializable(with = IsoInstantSerializer::class)
        val usedAt: Instant? = null
    ) : Cursor

    /**
     * A token or address from the last answer, with when it was used. A null token asks
     * the runner for the pager's first address.
     */
    @Serializable
    @SerialName("next")
    data class Next(
        val token: String? = null,
        @SerialName("used_at")
        @Serializable(with = IsoInstantSerializer::class)
        val usedAt: Instant? = null
    ) : Cursor

    /** The day or week just read, and how many empty periods came before it. */
    @Serializable
    @SerialName("date")
    data class Date(
        @Serializable(with = IsoLocalDateSerializer::class)
        val day: LocalDate,
        @SerialName("empty_run")
        val emptyRun: Int = 0
    ) : Cursor

    /** The sitemap segment just read and how much of it was used. */
    @Serializable
    @SerialName("segments")
    data class Segments(val segment: String? = null, val consumed: Int = 0) : Cursor
}

object IsoInstantSerializer : KSerializer<Instant> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("Instant", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Instant) {
        encoder.encodeString(DateTimeFormatter.ISO_INSTANT.format(value))
    }

    override fun deserialize(decoder: Decoder): Instant =
        try {
            Instant.parse(decoder.decodeString())
        } catch (error: java.time.format.DateTimeParseException) {
            throw SerializationException("Not an instant", error)
        }
}

object IsoLocalDateSerializer : KSerializer<LocalDate> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("LocalDate", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: LocalDate) {
        encoder.encodeString(value.toString())
    }

    override fun deserialize(decoder: Decoder): LocalDate =
        try {
            LocalDate.parse(decoder.decodeString())
        } catch (error: java.time.format.DateTimeParseException) {
            throw SerializationException("Not a date", error)
        }
}

package xyz.navinda.ceylonnews.ingest.time

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.config.DateStyle

class TimestampParserTest {
    private val parser = TimestampParser()
    private val colombo = ZoneId.of("Asia/Colombo")
    private val now = Instant.parse("2026-12-04T12:00:00Z")

    @Test
    fun `parses the rfc dates the feeds actually emit`() {
        val cases = listOf(
            Triple("Fri, 04 Dec 2026 05:24:06 +0000", "2026-12-04T05:24:06Z", TimeConfidence.High),
            Triple("Fri, 04 Dec 2026 06:01:36 GMT", "2026-12-04T06:01:36Z", TimeConfidence.High),
            Triple("04 Dec 2026 05:24:06 +0530", "2026-12-03T23:54:06Z", TimeConfidence.High),
            Triple("Fri, 04 Dec 26 05:24:06 +0000", "2026-12-04T05:24:06Z", TimeConfidence.High),
            Triple("Mon, 04 Dec 2026 05:24:06 +0000", "2026-12-04T05:24:06Z", TimeConfidence.High),
            Triple("Fri, 04 Dec 2026 05:24:06", "2026-12-03T23:54:06Z", TimeConfidence.Medium),
            Triple(
                "Fri, 04 Dec 2026 05:24:06 +0000 (UTC)",
                "2026-12-04T05:24:06Z",
                TimeConfidence.High
            )
        )
        cases.forEach { (raw, expected, confidence) ->
            val parsed = parser.parse(raw, context(), TimeSource.FeedPublished, TimeKind.Published)
            assertNotNull("$raw should parse", parsed)
            assertEquals(raw, Instant.parse(expected), parsed?.instant)
            assertEquals(raw, confidence, parsed?.confidence)
        }
    }

    @Test
    fun `parses iso dates with and without an offset`() {
        val cases = listOf(
            Triple("2026-12-04T11:21:00+05:30", "2026-12-04T05:51:00Z", TimePrecision.Instant),
            Triple("2026-12-04T05:24:06+0530", "2026-12-03T23:54:06Z", TimePrecision.Instant),
            Triple("2026-12-03T20:11:57.045Z", "2026-12-03T20:11:57.045Z", TimePrecision.Instant),
            Triple(
                "2026-12-03T10:15:00+00:00Z",
                "2026-12-03T10:15:00Z",
                TimePrecision.Instant
            ),
            Triple(
                "2026-12-03T00:00:00+00:00Z",
                "2026-12-03T00:00:00Z",
                TimePrecision.Day
            ),
            Triple(
                "2026-12-03T20:11:57.123456Z",
                "2026-12-03T20:11:57.123456Z",
                TimePrecision.Instant
            ),
            Triple("2026-12-03 16:00:00", "2026-12-03T10:30:00Z", TimePrecision.Instant),
            Triple("2026-12-03 16:00", "2026-12-03T10:30:00Z", TimePrecision.Minute),
            Triple("2026/12/03 16:00:00", "2026-12-03T10:30:00Z", TimePrecision.Instant)
        )
        cases.forEach { (raw, expected, precision) ->
            val parsed = parser.parse(raw, context(), TimeSource.PageMeta, TimeKind.Published)
            assertNotNull("$raw should parse", parsed)
            assertEquals(raw, Instant.parse(expected), parsed?.instant)
            assertEquals(raw, precision, parsed?.precision)
        }
    }

    @Test
    fun `a trailing region zone resolves in that zone`() {
        val parsed = parser.parse(
            "2026-12-02 03:31:14Asia/Colombo",
            context(),
            TimeSource.PageUpdated,
            TimeKind.Updated
        )

        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-12-01T22:01:14Z"), parsed?.instant)
        assertEquals(TimePrecision.Instant, parsed?.precision)
        assertEquals(ZoneId.of("Asia/Colombo"), parsed?.zone)
    }

    @Test
    fun `source date formats accept lowercase periods and named zones`() {
        val formats = listOf(
            "h:mm a,EEEE MMMM d, yyyy",
            "yyyy-MM-dd'T'h:mm aZ"
        )
        val published = parser.parse(
            "5:34 pm,Saturday November 28, 2026",
            context(extraFormats = formats),
            TimeSource.PageMeta,
            TimeKind.Published
        )
        val updated = parser.parse(
            "2026-12-03T5:34 pm+00:00",
            context(extraFormats = formats),
            TimeSource.PageUpdated,
            TimeKind.Updated
        )

        assertEquals(Instant.parse("2026-11-28T12:04:00Z"), published?.instant)
        assertEquals(Instant.parse("2026-12-03T17:34:00Z"), updated?.instant)
    }

    @Test
    fun `localized month names follow the source language`() {
        val parsed = parser.parse(
            "3 දෙසැම්බර් 2026",
            context(extraFormats = listOf("d MMMM yyyy"), locale = Locale.forLanguageTag("si")),
            TimeSource.ListingPublished,
            TimeKind.Published
        )

        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-12-02T18:30:00Z"), parsed?.instant)
        assertEquals(TimePrecision.Day, parsed?.precision)
    }

    @Test
    fun `localized day periods become a 24-hour clock`() {
        val parsed = parser.parse(
            "12 நவம்பர் 2026 8:15 பி.ப.",
            context(locale = Locale.forLanguageTag("ta")),
            TimeSource.ListingPublished,
            TimeKind.Published
        )

        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-11-12T14:45:00Z"), parsed?.instant)
        assertEquals(TimePrecision.Minute, parsed?.precision)
    }

    @Test
    fun `day-first full month names parse in every locale`() {
        val english = parser.parse(
            "12 November 2026",
            context(),
            TimeSource.ListingPublished,
            TimeKind.Published
        )
        val tamil = parser.parse(
            "12 நவம்பர் 2026 20:15",
            context(locale = Locale.forLanguageTag("ta")),
            TimeSource.ListingPublished,
            TimeKind.Published
        )

        assertEquals(Instant.parse("2026-11-11T18:30:00Z"), english?.instant)
        assertEquals(Instant.parse("2026-11-12T14:45:00Z"), tamil?.instant)
    }

    @Test
    fun `an ambiguous abbreviation is rejected without a source mapping`() {
        assertNull(
            parser.parse(
                "Fri, 04 Dec 2026 05:24:06 IST",
                context(),
                TimeSource.FeedPublished,
                TimeKind.Published
            )
        )
    }

    @Test
    fun `a declared abbreviation uses the source mapping`() {
        val parsed = parser.parse(
            "Fri, 04 Dec 2026 05:24:06 IST",
            context(zoneAbbreviations = mapOf("IST" to "+05:30")),
            TimeSource.FeedPublished,
            TimeKind.Published
        )
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-12-03T23:54:06Z"), parsed?.instant)
        assertEquals(TimeConfidence.High, parsed?.confidence)
    }

    @Test
    fun `a date without a zone uses the source zone`() {
        val parsed = parser.parse(
            "2026-12-03 16:00:00",
            context(),
            TimeSource.PageMeta,
            TimeKind.Published
        )
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-12-03T10:30:00Z"), parsed?.instant)
        assertEquals(colombo, parsed?.zone)
        assertEquals(false, parsed?.zoneExplicit)
        assertEquals(TimeConfidence.Medium, parsed?.confidence)
    }

    @Test
    fun `a date only value is a day at the source zone`() {
        val parsed = parser.parse("2026-12-03", context(), TimeSource.PageMeta, TimeKind.Published)
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-12-02T18:30:00Z"), parsed?.instant)
        assertEquals(TimePrecision.Day, parsed?.precision)
        assertEquals(TimeConfidence.Medium, parsed?.confidence)
    }

    @Test
    fun `a url path date is a low confidence day`() {
        val parsed = parser.parseUrlDate(
            "https://www.sundaytimes.lk/261129/news/story-665402.html",
            context()
        )
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-11-28T18:30:00Z"), parsed?.instant)
        assertEquals(TimePrecision.Day, parsed?.precision)
        assertEquals(TimeConfidence.Low, parsed?.confidence)
        assertEquals(TimeSource.UrlPattern, parsed?.source)
    }

    @Test
    fun `a url year month day date is a day at the source zone`() {
        val parsed = parser.parseUrlDate("https://example.com/2026/12/03/story", context())
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-12-02T18:30:00Z"), parsed?.instant)
        assertEquals(TimePrecision.Day, parsed?.precision)
        assertEquals(TimeSource.UrlPattern, parsed?.source)
    }

    @Test
    fun `a url number that is years old is not an article date`() {
        assertNull(parser.parseUrlDate("https://example.com/2020/01/01/story", context()))
        assertNull(parser.parseUrlDate("https://example.com/123456/story", context()))
    }

    @Test
    fun `a dst gap resolves forward deterministically`() {
        val newYork = ZoneId.of("America/New_York")
        val parsed = parser.parse(
            "2026-03-08T02:30:00",
            TimeContext(sourceZone = newYork, now = Instant.parse("2026-03-09T00:00:00Z")),
            TimeSource.PageMeta,
            TimeKind.Published
        )
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-03-08T07:30:00Z"), parsed?.instant)
    }

    @Test
    fun `a dst overlap uses the earlier offset`() {
        val newYork = ZoneId.of("America/New_York")
        val parsed = parser.parse(
            "2026-11-01T01:30:00",
            TimeContext(sourceZone = newYork, now = Instant.parse("2026-11-02T00:00:00Z")),
            TimeSource.PageMeta,
            TimeKind.Published
        )
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-11-01T05:30:00Z"), parsed?.instant)
    }

    @Test
    fun `extra source formats can be configured`() {
        val parsed = parser.parse(
            "03/12/2026 16:00:00",
            context(extraFormats = listOf("dd/MM/yyyy HH:mm:ss")),
            TimeSource.PageMeta,
            TimeKind.Published
        )
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-12-03T10:30:00Z"), parsed?.instant)
    }

    @Test
    fun `english month names parse`() {
        val parsed = parser.parse(
            "December 3, 2026 4:00 PM",
            context(),
            TimeSource.PageMeta,
            TimeKind.Published
        )
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-12-03T10:30:00Z"), parsed?.instant)
        assertEquals(TimePrecision.Minute, parsed?.precision)
    }

    @Test
    fun `a far future date is rejected rather than faked`() {
        assertNull(
            parser.parse(
                "2026-12-06T12:00:00Z",
                context(),
                TimeSource.FeedPublished,
                TimeKind.Published
            )
        )
    }

    @Test
    fun `a near future date is kept low and sorts as now`() {
        val parsed = parser.parse(
            "2026-12-04T14:00:00Z",
            context(),
            TimeSource.FeedPublished,
            TimeKind.Published
        )
        assertNotNull(parsed)
        assertEquals(TimeConfidence.Low, parsed?.confidence)
        val resolved = TimeResolver.resolve(listOf(parsed!!), now, now)
        assertEquals(TimeStatus.Future, resolved.status)
        assertEquals(now, resolved.sortAt)
        assertFalse(resolved.trusted)
    }

    @Test
    fun `a body dateline is a low confidence last resort`() {
        val parsed = parser.parseBodyDate(
            "- 20 09 2026 - 12:34 - {{hitsCtrl.values.hits}} views - .. මහවැලි ගංගාවේ ඉහළ ධාරා",
            context(),
            DateStyle.Dmy
        )
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-09-20T07:04:00Z"), parsed?.instant)
        assertEquals(TimePrecision.Minute, parsed?.precision)
        assertEquals(TimeConfidence.Low, parsed?.confidence)
        assertEquals(TimeSource.BodyDateline, parsed?.source)
    }

    @Test
    fun `a body dateline respects the declared date style`() {
        val parsed = parser.parseBodyDate(
            "09/20/2026 16:05",
            context(),
            DateStyle.Mdy
        )
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-09-20T10:35:00Z"), parsed?.instant)
    }

    @Test
    fun `a body without a date does not invent one`() {
        assertNull(parser.parseBodyDate("no date here", context(), DateStyle.Dmy))
        assertNull(parser.parseBodyDate("12345678", context(), DateStyle.Dmy))
    }

    @Test
    fun `body dates are not parsed by the normal ladder`() {
        assertNull(
            parser.parse(
                "- 20 09 2026 - 12:34 - මහවැලි ගංගාවේ",
                context(),
                TimeSource.PageMeta,
                TimeKind.Published
            )
        )
    }

    @Test
    fun `an ambiguous slash date requires a declared format`() {
        assertNull(
            parser.parse("03/12/2026", context(), TimeSource.PageMeta, TimeKind.Published)
        )
        assertNotNull(
            parser.parse(
                "03/12/2026",
                context(extraFormats = listOf("dd/MM/yyyy")),
                TimeSource.PageMeta,
                TimeKind.Published
            )
        )
    }

    @Test
    fun `an updated only value never claims to be published`() {
        val updated = parser.parse(
            "2026-12-04T09:00:00+05:30",
            context(),
            TimeSource.PageUpdated,
            TimeKind.Updated
        )!!
        val resolved = TimeResolver.resolve(listOf(updated), now, now)
        assertEquals(TimeKind.Updated, resolved.kind)
        assertEquals(TimeStatus.Updated, resolved.status)
        assertEquals(Instant.parse("2026-12-04T03:30:00Z"), resolved.publishedAt)
        assertTrue(resolved.trusted)
    }

    @Test
    fun `a feed that stamps every item with one date is downgraded`() {
        val feedDate = "2026-12-03T16:00:00+05:30"
        val feed = (1..3).map {
            parser.parse(feedDate, context(), TimeSource.FeedPublished, TimeKind.Published)!!
        }
        val page = parser.parse(
            "2026-12-03T17:00:00+05:30",
            context(),
            TimeSource.PageJsonLd,
            TimeKind.Published
        )!!
        val resolved = TimeResolver.resolve(feed + page, now, now)
        assertEquals(TimeSource.PageJsonLd, resolved.source)
        assertEquals(TimeConfidence.High, resolved.confidence)
        assertEquals(Instant.parse("2026-12-03T11:30:00Z"), resolved.publishedAt)
    }

    @Test
    fun `relative english labels resolve against the refresh instant`() {
        val parsed = parser.parse(
            "5 hours ago",
            context(),
            TimeSource.ListingPublished,
            TimeKind.Published
        )
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-12-04T07:00:00Z"), parsed?.instant)
        assertEquals(TimePrecision.Minute, parsed?.precision)
        assertEquals(TimeConfidence.Medium, parsed?.confidence)
        assertEquals(TimeSource.ListingPublished, parsed?.source)

        val minutes = parser.parse(
            "53 mins ago",
            context(),
            TimeSource.ListingPublished,
            TimeKind.Published
        )
        assertEquals(Instant.parse("2026-12-04T11:07:00Z"), minutes?.instant)
    }

    @Test
    fun `relative sinhala labels resolve against the refresh instant`() {
        val hours = parser.parse(
            "පැය 2 කට පෙර",
            context(),
            TimeSource.ListingPublished,
            TimeKind.Published
        )
        assertEquals(Instant.parse("2026-12-04T10:00:00Z"), hours?.instant)
        assertEquals(TimePrecision.Minute, hours?.precision)

        val minutes = parser.parse(
            "මිනිත්තු 30 කට පෙර",
            context(),
            TimeSource.ListingPublished,
            TimeKind.Published
        )
        assertEquals(Instant.parse("2026-12-04T11:30:00Z"), minutes?.instant)
    }

    @Test
    fun `relative tamil labels resolve against the refresh instant`() {
        val hours = parser.parse(
            "2 மணி நேரத்திற்கு முன்",
            context(),
            TimeSource.ListingPublished,
            TimeKind.Published
        )
        assertEquals(Instant.parse("2026-12-04T10:00:00Z"), hours?.instant)

        val minutes = parser.parse(
            "5 நிமிடங்களுக்கு முன்",
            context(),
            TimeSource.ListingPublished,
            TimeKind.Published
        )
        assertEquals(Instant.parse("2026-12-04T11:55:00Z"), minutes?.instant)
    }

    @Test
    fun `listing date formats parse day month and twelve hour clocks`() {
        val context = TimeContext(
            sourceZone = colombo,
            now = Instant.parse("2026-12-08T00:00:00Z"),
            extraFormats = listOf(
                "d MMMM yyyy h:mm a",
                "d MMMM yyyy",
                "EEEE, d MMMM yyyy HH:mm"
            )
        )
        val exact = parser.parse(
            "07 December 2026 2:16 PM",
            context,
            TimeSource.ListingPublished,
            TimeKind.Published
        )
        assertEquals(Instant.parse("2026-12-07T08:46:00Z"), exact?.instant)
        assertEquals(TimePrecision.Minute, exact?.precision)

        val day = parser.parse(
            "07 December 2026",
            context,
            TimeSource.ListingPublished,
            TimeKind.Published
        )
        assertEquals(Instant.parse("2026-12-06T18:30:00Z"), day?.instant)
        assertEquals(TimePrecision.Day, day?.precision)

        val weekday = parser.parse(
            "Monday, 7 December 2026 05:19",
            context,
            TimeSource.ListingPublished,
            TimeKind.Published
        )
        assertEquals(Instant.parse("2026-12-06T23:49:00Z"), weekday?.instant)
    }

    @Test
    fun `ancient and malformed values are rejected`() {
        assertNull(parser.parse("1999-01-01", context(), TimeSource.PageMeta, TimeKind.Published))
        assertNull(parser.parse("not a date", context(), TimeSource.PageMeta, TimeKind.Published))
        assertNull(parser.parse("", context(), TimeSource.PageMeta, TimeKind.Published))
    }

    @Test
    fun `source provenance changes confidence`() {
        val body = parser.parse(
            "2026-12-03 16:00:00",
            context(),
            TimeSource.BodyDateline,
            TimeKind.Published
        )
        assertEquals(TimeConfidence.Low, body?.confidence)

        val feed = parser.parse(
            "2026-12-03 16:00:00",
            context(),
            TimeSource.FeedPublished,
            TimeKind.Published
        )
        assertEquals(TimeConfidence.Medium, feed?.confidence)

        val page = parser.parse(
            "2026-12-03T16:00:00+05:30",
            context(),
            TimeSource.PageJsonLd,
            TimeKind.Published
        )
        assertEquals(TimeConfidence.High, page?.confidence)
    }

    @Test
    fun `updated values stay separate from published values`() {
        val feed = parser.parse(
            "2026-12-03T16:00:00+05:30",
            context(),
            TimeSource.FeedPublished,
            TimeKind.Published
        )
        val updated = parser.parse(
            "2026-12-04T09:00:00+05:30",
            context(),
            TimeSource.PageUpdated,
            TimeKind.Updated
        )
        assertNotNull(feed)
        assertNotNull(updated)
        val resolved = TimeResolver.resolve(listOf(feed!!, updated!!), now, now)
        assertEquals(Instant.parse("2026-12-03T10:30:00Z"), resolved.publishedAt)
        assertEquals(Instant.parse("2026-12-04T03:30:00Z"), resolved.updatedAt)
        assertEquals(TimeKind.Published, resolved.kind)
    }

    @Test
    fun `a higher confidence page date beats a feed date`() {
        val feed = parser.parse(
            "2026-12-03 16:00:00",
            context(),
            TimeSource.FeedPublished,
            TimeKind.Published
        )
        val page = parser.parse(
            "2026-12-03T16:00:00+05:30",
            context(),
            TimeSource.PageJsonLd,
            TimeKind.Published
        )
        val resolved = TimeResolver.resolve(listOf(feed!!, page!!), now, now)
        assertEquals(Instant.parse("2026-12-03T10:30:00Z"), resolved.publishedAt)
        assertEquals(TimeConfidence.High, resolved.confidence)
        assertEquals(TimeSource.PageJsonLd, resolved.source)
    }

    @Test
    fun `missing dates fall back to the first seen time`() {
        val resolved = TimeResolver.resolve(emptyList(), now, now)
        assertEquals(TimeKind.Added, resolved.kind)
        assertEquals(TimeConfidence.None, resolved.confidence)
        assertNull(resolved.publishedAt)
        assertEquals(now, resolved.sortAt)
        assertFalse(resolved.trusted)
    }

    @Test
    fun `a dateless batch keeps the feed order through the position offset`() {
        val first = TimeResolver.resolve(emptyList(), now, now, feedPosition = 0)
        val third = TimeResolver.resolve(emptyList(), now, now, feedPosition = 2)
        assertEquals(now, first.sortAt)
        assertEquals(now.minusSeconds(2), third.sortAt)
        assertTrue(first.sortAt.isAfter(third.sortAt))
    }

    @Test
    fun `a generated feed date keeps the feed order rather than a fake instant`() {
        val raw = "2026-12-03T16:00:00+05:30"
        val batch = (1..3).map {
            parser.parse(raw, context(), TimeSource.FeedPublished, TimeKind.Published)!!
        }
        val penalized = TimeResolver.penalizeFeedBatch(batch)
        val first = TimeResolver.resolve(listOf(penalized[0]), now, now, feedPosition = 0)
        val third = TimeResolver.resolve(listOf(penalized[2]), now, now, feedPosition = 2)
        assertEquals(TimeConfidence.Low, first.confidence)
        assertEquals(now, first.sortAt)
        assertEquals(now.minusSeconds(2), third.sortAt)
    }

    private fun context(
        extraFormats: List<String> = emptyList(),
        zoneAbbreviations: Map<String, String> = emptyMap(),
        locale: Locale = Locale.ENGLISH
    ): TimeContext = TimeContext(
        sourceZone = colombo,
        now = now,
        extraFormats = extraFormats,
        zoneAbbreviations = zoneAbbreviations,
        locale = locale
    )
}

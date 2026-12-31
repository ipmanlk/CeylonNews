package xyz.navinda.ceylonnews.ingest.engine.time

import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.system.measureTimeMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.recipe.DateOrder
import xyz.navinda.ceylonnews.ingest.recipe.Dates
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage
import xyz.navinda.ceylonnews.ingest.timeline.TimedStory

class DateReaderTest {
    private val colombo = ZoneId.of("Asia/Colombo")
    private val now = Instant.parse("2026-12-04T12:00:00Z")
    private val wordsDirectory = findWordsDirectory()
    private val english = load("en")
    private val sinhala = load("si")
    private val tamil = load("ta")
    private val englishReader = DateReader(english, english)
    private val sinhalaReader = DateReader(sinhala, english)
    private val tamilReader = DateReader(tamil, english)

    @Test
    fun `rfc and email dates parse`() {
        val cases = listOf(
            Triple("Fri, 04 Dec 2026 05:24:06 +0000", "2026-12-04T05:24:06Z", 3),
            Triple("Fri, 04 Dec 2026 06:01:36 GMT", "2026-12-04T06:01:36Z", 3),
            Triple("04 Dec 2026 05:24:06 +0530", "2026-12-03T23:54:06Z", 3),
            Triple("Fri, 04 Dec 26 05:24:06 +0000", "2026-12-04T05:24:06Z", 3),
            Triple("Mon, 04 Dec 2026 05:24:06 +0000", "2026-12-04T05:24:06Z", 3),
            Triple("Fri, 04 Dec 2026 05:24:06", "2026-12-03T23:54:06Z", 2),
            Triple("Fri, 04 Dec 2026 05:24:06 +0000 (UTC)", "2026-12-04T05:24:06Z", 3),
            Triple("Fri, 25 Dec 2026 12:00:00 +0530", "2026-12-25T06:30:00Z", 3)
        )
        cases.forEach { (raw, expected, confidence) ->
            assertParsed(
                raw,
                expected,
                TimePrecision.EXACT,
                confidence = confidence,
                reader = englishReader,
                context = context(source = TimeSource.META)
            )
        }
    }

    @Test
    fun `iso dates parse with and without zones`() {
        val cases = listOf(
            Case("2026-12-04T11:21:00+05:30", "2026-12-04T05:51:00Z", TimePrecision.EXACT, 3),
            Case("2026-12-04T05:24:06+0530", "2026-12-03T23:54:06Z", TimePrecision.EXACT, 3),
            Case("2026-12-03T20:11:57.045Z", "2026-12-03T20:11:57.045Z", TimePrecision.EXACT, 3),
            Case("2026-12-03T10:15:00+00:00Z", "2026-12-03T10:15:00Z", TimePrecision.EXACT, 3),
            Case("2026-12-03T00:00:00+00:00Z", "2026-12-03T00:00:00Z", TimePrecision.DAY, 2),
            Case(
                "2026-12-03T20:11:57.123456Z",
                "2026-12-03T20:11:57.123456Z",
                TimePrecision.EXACT,
                3
            ),
            Case("2026-12-03 16:00:00", "2026-12-03T10:30:00Z", TimePrecision.EXACT, 2),
            Case("2026-12-03 16:00", "2026-12-03T10:30:00Z", TimePrecision.EXACT, 2),
            Case("2026/12/03 16:00:00", "2026-12-03T10:30:00Z", TimePrecision.EXACT, 2),
            Case("2026-12-03", "2026-12-02T18:30:00Z", TimePrecision.DAY, 2)
        )
        cases.forEach { case ->
            assertParsed(
                case.raw,
                case.at,
                case.precision,
                confidence = case.confidence,
                reader = englishReader,
                context = context(source = TimeSource.META)
            )
        }
    }

    @Test
    fun `a trailing region zone and dst rules resolve`() {
        assertParsed(
            "2026-12-02 03:31:14Asia/Colombo",
            "2026-12-01T22:01:14Z",
            TimePrecision.EXACT,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = englishReader,
            context = context(source = TimeSource.UPDATED)
        )
        val newYork = ZoneId.of("America/New_York")
        assertParsed(
            "2026-03-08T02:30:00",
            "2026-03-08T07:30:00Z",
            TimePrecision.EXACT,
            zone = "America/New_York",
            reader = englishReader,
            context = context(zone = newYork, now = Instant.parse("2026-03-09T00:00:00Z"))
        )
        assertParsed(
            "2026-11-01T01:30:00",
            "2026-11-01T05:30:00Z",
            TimePrecision.EXACT,
            zone = "America/New_York",
            reader = englishReader,
            context = context(zone = newYork, now = Instant.parse("2026-11-02T00:00:00Z"))
        )
    }

    @Test
    fun `declared formats accept letters quotes and lowercase periods`() {
        val formats = Dates(
            formats = listOf(
                "h:mm a,EEEE MMMM d, yyyy",
                "yyyy-MM-dd'T'h:mm aZ"
            )
        )
        assertParsed(
            "5:34 pm,Saturday November 28, 2026",
            "2026-11-28T12:04:00Z",
            TimePrecision.EXACT,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = englishReader,
            context = context(source = TimeSource.UPDATED, dates = formats)
        )
        assertParsed(
            "2026-12-03T5:34 pm+00:00",
            "2026-12-03T17:34:00Z",
            TimePrecision.EXACT,
            zone = "Z",
            confidence = 3,
            reader = englishReader,
            context = context(source = TimeSource.PAGE, dates = formats)
        )
        assertParsed(
            "03-12-26 16:00",
            "2026-12-03T10:30:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = englishReader,
            context = context(format = "dd-MM-yy HH:mm")
        )
        assertParsed(
            "03/12/2026 16:05",
            "2026-12-03T10:35:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = englishReader,
            context = context(format = "d/M/yyyy H:mm")
        )
        assertParsed(
            "3/2/2026 9:05",
            "2026-02-03T03:35:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = englishReader,
            context = context(format = "d/M/yyyy H:mm")
        )
        assertParsed(
            "2026-12-03 at 16:00",
            "2026-12-03T10:30:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = englishReader,
            context = context(format = "yyyy-MM-dd 'at' HH:mm")
        )
        assertParsed(
            "03 December 2026",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader,
            context = context(format = "d MMM yyyy")
        )
        assertParsed(
            "03 December 2026",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader,
            context = context(format = "d MMMM yyyy")
        )
        assertParsed(
            "2026-12-03 16",
            "2026-12-03T10:30:00Z",
            TimePrecision.HOUR,
            confidence = 2,
            reader = englishReader,
            context = context(format = "yyyy-MM-dd HH")
        )
    }

    @Test
    fun `listing date formats parse day month and twelve hour clocks`() {
        val formats = Dates(
            formats = listOf(
                "d MMMM yyyy h:mm a",
                "d MMMM yyyy",
                "EEEE, d MMMM yyyy HH:mm"
            )
        )
        assertParsed(
            "07 December 2026 2:16 PM",
            "2026-12-07T08:46:00Z",
            TimePrecision.EXACT,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = englishReader,
            context = context(
                now = Instant.parse("2026-12-08T00:00:00Z"),
                dates = formats
            )
        )
        assertParsed(
            "07 December 2026",
            "2026-12-06T18:30:00Z",
            TimePrecision.DAY,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = englishReader,
            context = context(now = Instant.parse("2026-12-08T00:00:00Z"), dates = formats)
        )
        assertParsed(
            "Monday, 7 December 2026 05:19",
            "2026-12-06T23:49:00Z",
            TimePrecision.EXACT,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = englishReader,
            context = context(now = Instant.parse("2026-12-08T00:00:00Z"), dates = formats)
        )
    }

    @Test
    fun `every recipe format reads its sample shape to the expected instant`() {
        val cases = listOf(
            RecipeCase(
                "EEEE, d MMMM yyyy HH:mm",
                "Monday, 7 December 2026 05:19",
                "2026-12-06T23:49:00Z",
                TimePrecision.EXACT,
                "Asia/Colombo",
                2
            ),
            RecipeCase(
                "MMM d, yyyy h:mm a",
                "Dec 7, 2026 2:16 PM",
                "2026-12-07T08:46:00Z",
                TimePrecision.EXACT,
                "Asia/Colombo",
                2
            ),
            RecipeCase(
                "d M yyyy HH:mm:ss",
                "7 12 2026 05:19:45",
                "2026-12-06T23:49:45Z",
                TimePrecision.EXACT,
                "Asia/Colombo",
                2
            ),
            RecipeCase(
                "d MMM, yyyy | hh:mm a",
                "7 Dec, 2026 | 02:16 PM",
                "2026-12-07T08:46:00Z",
                TimePrecision.EXACT,
                "Asia/Colombo",
                2
            ),
            RecipeCase(
                "yyMMdd",
                "261207",
                "2026-12-06T18:30:00Z",
                TimePrecision.DAY,
                "Asia/Colombo",
                2
            ),
            RecipeCase(
                "epoch_s",
                "1796313600",
                "2026-12-03T16:00:00Z",
                TimePrecision.EXACT,
                "Z",
                3
            ),
            RecipeCase(
                "iso_utc",
                "2026-12-03T16:00:00",
                "2026-12-03T16:00:00Z",
                TimePrecision.EXACT,
                "Z",
                3
            )
        )
        cases.forEach { case ->
            assertParsed(
                case.raw,
                case.at,
                case.precision,
                zone = case.zone,
                confidence = case.confidence,
                reader = englishReader,
                context = context(
                    dates = Dates(formats = listOf(case.format)),
                    source = TimeSource.META
                )
            )
        }
    }

    @Test
    fun `space separated dateline values parse through an extractor format`() {
        assertParsed(
            "20 09 2026 12:34",
            "2026-09-20T07:04:00Z",
            TimePrecision.EXACT,
            zone = "Asia/Colombo",
            confidence = 1,
            reader = englishReader,
            context = context(
                source = TimeSource.URL,
                format = "dd MM yyyy HH:mm"
            )
        )
        assertParsed(
            "09/20/2026 16:05",
            "2026-09-20T10:35:00Z",
            TimePrecision.EXACT,
            zone = "Asia/Colombo",
            confidence = 1,
            reader = englishReader,
            context = context(
                source = TimeSource.URL,
                dates = Dates(order = DateOrder.MONTH_DAY_YEAR)
            )
        )
    }

    @Test
    fun `extractor format runs before dates formats`() {
        val formats = Dates(formats = listOf("MM/dd/yyyy", "dd/MM/yyyy"))
        assertParsed(
            "03/12/2026",
            "2026-03-11T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader,
            context = context(dates = formats)
        )
        assertParsed(
            "03/12/2026",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader,
            context = context(format = "dd/MM/yyyy", dates = formats)
        )
        val reversed = Dates(formats = listOf("dd/MM/yyyy", "MM/dd/yyyy"))
        assertParsed(
            "03/12/2026",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader,
            context = context(dates = reversed)
        )
    }

    @Test
    fun `localized dates use the word table`() {
        assertParsed(
            "3 \u0daf\u0dd9\u0dc3\u0dd0\u0db8\u0dca\u0db6\u0dbb\u0dca 2026",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = sinhalaReader,
            context = context(
                source = TimeSource.LIST,
                format = "d MMMM yyyy"
            )
        )
        assertParsed(
            "\u0dc3\u0db3\u0dd4\u0daf\u0dcf, 3 \u0daf\u0dd9\u0dc3\u0dd0\u0db8\u0dca\u0db6\u0dbb\u0dca 2026",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = sinhalaReader,
            context = context(
                source = TimeSource.LIST,
                format = "d MMMM yyyy"
            )
        )
        assertParsed(
            "12 \u0ba8\u0bb5\u0bae\u0bcd\u0baa\u0bb0\u0bcd 2026 8:15 \u0baa\u0bbf.\u0baa.",
            "2026-11-12T14:45:00Z",
            TimePrecision.EXACT,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = tamilReader,
            context = context(source = TimeSource.LIST)
        )
        assertParsed(
            "12 \u0ba8\u0bb5\u0bae\u0bcd\u0baa\u0bb0\u0bcd 2026 20:15",
            "2026-11-12T14:45:00Z",
            TimePrecision.EXACT,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = tamilReader,
            context = context(source = TimeSource.LIST)
        )
        assertParsed(
            "12 November 2026",
            "2026-11-11T18:30:00Z",
            TimePrecision.DAY,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = englishReader,
            context = context(source = TimeSource.LIST)
        )
        assertParsed(
            "December 3, 2026 4:00 PM",
            "2026-12-03T10:30:00Z",
            TimePrecision.EXACT,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = englishReader,
            context = context(source = TimeSource.META)
        )
        assertParsed(
            "\u0b9a\u0bc6\u0bb5\u0bcd\u0bb5\u0bbe\u0baf\u0bcd, 12 \u0ba8\u0bb5\u0bae\u0bcd\u0baa\u0bb0\u0bcd 2026 8:15 \u0baa\u0bbf.\u0baa.",
            "2026-11-12T14:45:00Z",
            TimePrecision.EXACT,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = tamilReader,
            context = context(source = TimeSource.LIST)
        )
    }

    @Test
    fun `am pm markers come before or after the time in every language`() {
        val builtIn = listOf(
            Triple(
                sinhalaReader,
                "2026 \u0daf\u0dd9\u0dc3\u0dd0\u0db8\u0dca\u0db6\u0dbb\u0dca 25 " +
                    "\u0db4\u0dd9.\u0dc0. 10:30",
                "2026-12-25T05:00:00Z"
            ),
            Triple(
                sinhalaReader,
                "2026 \u0daf\u0dd9\u0dc3\u0dd0\u0db8\u0dca\u0db6\u0dbb\u0dca 25 " +
                    "\u0db4.\u0dc0. 02:15",
                "2026-12-25T08:45:00Z"
            ),
            Triple(
                sinhalaReader,
                "25 \u0daf\u0dd9\u0dc3\u0dd0\u0db8\u0dca\u0db6\u0dbb\u0dca 2026 " +
                    "10:30 \u0db4\u0dd9.\u0dc0.",
                "2026-12-25T05:00:00Z"
            ),
            Triple(
                sinhalaReader,
                "25 \u0daf\u0dd9\u0dc3\u0dd0\u0db8\u0dca\u0db6\u0dbb\u0dca 2026 " +
                    "02:15 \u0db4.\u0dc0.",
                "2026-12-25T08:45:00Z"
            ),
            Triple(
                tamilReader,
                "2026 \u0b9f\u0bbf\u0b9a\u0bae\u0bcd\u0baa\u0bb0\u0bcd 25 " +
                    "\u0bae\u0bc1.\u0baa. 10:30",
                "2026-12-25T05:00:00Z"
            ),
            Triple(
                tamilReader,
                "2026 \u0b9f\u0bbf\u0b9a\u0bae\u0bcd\u0baa\u0bb0\u0bcd 25 " +
                    "\u0baa\u0bbf.\u0baa. 02:15",
                "2026-12-25T08:45:00Z"
            ),
            Triple(
                tamilReader,
                "25 \u0b9f\u0bbf\u0b9a\u0bae\u0bcd\u0baa\u0bb0\u0bcd 2026 " +
                    "10:30 \u0bae\u0bc1.\u0baa.",
                "2026-12-25T05:00:00Z"
            ),
            Triple(
                tamilReader,
                "25 \u0b9f\u0bbf\u0b9a\u0bae\u0bcd\u0baa\u0bb0\u0bcd 2026 " +
                    "02:15 \u0baa\u0bbf.\u0baa.",
                "2026-12-25T08:45:00Z"
            )
        )
        builtIn.forEach { (reader, raw, at) ->
            assertParsed(
                raw,
                at,
                TimePrecision.EXACT,
                zone = "Asia/Colombo",
                confidence = 2,
                reader = reader
            )
        }
        val custom = Dates(formats = listOf("h:mm a, MMMM d yyyy"))
        val customCases = listOf(
            Triple(
                sinhalaReader,
                "\u0db4\u0dd9.\u0dc0. 10:30, " +
                    "\u0daf\u0dd9\u0dc3\u0dd0\u0db8\u0dca\u0db6\u0dbb\u0dca 25 2026",
                "2026-12-25T05:00:00Z"
            ),
            Triple(
                sinhalaReader,
                "02:15 \u0db4.\u0dc0., " +
                    "\u0daf\u0dd9\u0dc3\u0dd0\u0db8\u0dca\u0db6\u0dbb\u0dca 25 2026",
                "2026-12-25T08:45:00Z"
            ),
            Triple(
                tamilReader,
                "\u0baa\u0bbf.\u0baa. 02:15, " +
                    "\u0b9f\u0bbf\u0b9a\u0bae\u0bcd\u0baa\u0bb0\u0bcd 25 2026",
                "2026-12-25T08:45:00Z"
            ),
            Triple(
                tamilReader,
                "10:30 \u0bae\u0bc1.\u0baa., " +
                    "\u0b9f\u0bbf\u0b9a\u0bae\u0bcd\u0baa\u0bb0\u0bcd 25 2026",
                "2026-12-25T05:00:00Z"
            )
        )
        customCases.forEach { (reader, raw, at) ->
            assertParsed(
                raw,
                at,
                TimePrecision.EXACT,
                zone = "Asia/Colombo",
                confidence = 2,
                reader = reader,
                context = context(dates = custom)
            )
        }
    }

    @Test
    fun `date and time separators accept usual punctuation words and zones`() {
        val cases = listOf(
            "25 December 2026, 10:30 AM" to "2026-12-25T05:00:00Z",
            "25/12/2026 | 14:05" to "2026-12-25T08:35:00Z",
            "25 December 2026 - 10:30 AM" to "2026-12-25T05:00:00Z",
            "25 December 2026 \u2013 10:30 AM" to "2026-12-25T05:00:00Z",
            "25/12/2026 @ 14:05" to "2026-12-25T08:35:00Z",
            "25/12/2026@14:05" to "2026-12-25T08:35:00Z",
            "December 25, 2026 at 10:30 am" to "2026-12-25T05:00:00Z",
            "25 December 2026 at 10:30 AM" to "2026-12-25T05:00:00Z",
            "2026-12-25 | 14:05" to "2026-12-25T08:35:00Z"
        )
        cases.forEach { (raw, at) ->
            assertParsed(
                raw,
                at,
                TimePrecision.EXACT,
                zone = "Asia/Colombo",
                confidence = 2,
                reader = englishReader,
                context = context(source = TimeSource.META)
            )
        }
        val zones = listOf(
            "25 December 2026, 10:30 AM GMT" to "2026-12-25T10:30:00Z",
            "25/12/2026 | 14:05 GMT" to "2026-12-25T14:05:00Z",
            "25 December 2026 - 10:30 AM GMT" to "2026-12-25T10:30:00Z",
            "25 December 2026 \u2013 10:30 AM GMT" to "2026-12-25T10:30:00Z",
            "25/12/2026 @ 14:05 GMT" to "2026-12-25T14:05:00Z",
            "December 25, 2026 at 10:30 am GMT" to "2026-12-25T10:30:00Z",
            "25/12/2026 | 14:05 +0530" to "2026-12-25T08:35:00Z"
        )
        zones.forEach { (raw, at) ->
            assertParsed(
                raw,
                at,
                TimePrecision.EXACT,
                zone = if (raw.endsWith("+0530")) "+05:30" else "Z",
                confidence = 3,
                reader = englishReader,
                context = context(source = TimeSource.META)
            )
        }
    }

    @Test
    fun `zones come from the recipe and context`() {
        assertNull(
            englishReader.read(
                "Fri, 04 Dec 2026 05:24:06 IST",
                context(source = TimeSource.LIST)
            )
        )
        assertParsed(
            "Fri, 04 Dec 2026 05:24:06 IST",
            "2026-12-03T23:54:06Z",
            TimePrecision.EXACT,
            zone = "+05:30",
            confidence = 3,
            reader = englishReader,
            context = context(
                source = TimeSource.LIST,
                dates = Dates(zones = mapOf("IST" to "+05:30"))
            )
        )
        assertParsed(
            "2026-12-03 16:00:00",
            "2026-12-03T10:30:00Z",
            TimePrecision.EXACT,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = englishReader,
            context = context(source = TimeSource.META)
        )
        assertParsed(
            "2026-12-03 16:00:00",
            "2026-12-03T16:00:00Z",
            TimePrecision.EXACT,
            zone = "UTC",
            confidence = 2,
            reader = englishReader,
            context = context(source = TimeSource.META, zoneOverride = "UTC")
        )
        assertParsed(
            "2026-12-03T16:00:00",
            "2026-12-03T21:00:00Z",
            TimePrecision.EXACT,
            zone = "America/New_York",
            confidence = 2,
            reader = englishReader,
            context = context(
                source = TimeSource.META,
                zoneOverride = "America/New_York"
            )
        )
        assertParsed(
            "2026-12-03 16:00:00",
            "2026-12-03T10:30:00Z",
            TimePrecision.EXACT,
            zone = "+05:30",
            confidence = 2,
            reader = englishReader,
            context = context(source = TimeSource.META, zoneOverride = "+05:30")
        )
    }

    @Test
    fun `day month order reads slash dates`() {
        assertParsed(
            "03/12/2026",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "03/12/2026",
            "2026-03-11T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader,
            context = context(dates = Dates(order = DateOrder.MONTH_DAY_YEAR))
        )
        assertParsed(
            "03/12/2026 16:00",
            "2026-12-03T10:30:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "03/12/2026 16:00",
            "2026-03-12T10:30:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = englishReader,
            context = context(dates = Dates(order = DateOrder.MONTH_DAY_YEAR))
        )
        assertParsed(
            "03-12-2026",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "03.12.2026",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader
        )
    }

    @Test
    fun `relative times in english`() {
        assertParsed(
            "5 hours ago",
            "2026-12-04T06:30:00Z",
            TimePrecision.HOUR,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "53 mins ago",
            "2026-12-04T11:07:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "30 seconds ago",
            "2026-12-04T11:59:30Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "16h ago",
            "2026-12-03T19:30:00Z",
            TimePrecision.HOUR,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "a day ago",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "an hour ago",
            "2026-12-04T10:30:00Z",
            TimePrecision.HOUR,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "one minute ago",
            "2026-12-04T11:59:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "2 days ago",
            "2026-12-01T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "3 weeks ago",
            "2026-11-12T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "2 months ago",
            "2026-10-04T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "1 year ago",
            "2025-12-03T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "5 hours ago.",
            "2026-12-04T06:30:00Z",
            TimePrecision.HOUR,
            confidence = 2,
            reader = englishReader
        )
    }

    @Test
    fun `relative times in sinhala in both word orders`() {
        assertParsed(
            "5 \u0db4\u0dd0\u0dba \u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            "2026-12-04T06:30:00Z",
            TimePrecision.HOUR,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = sinhalaReader
        )
        assertParsed(
            "\u0db4\u0dd0\u0dba 5 \u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            "2026-12-04T06:30:00Z",
            TimePrecision.HOUR,
            confidence = 2,
            reader = sinhalaReader
        )
        assertParsed(
            "\u0db4\u0dd0\u0dba 2 \u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            "2026-12-04T09:30:00Z",
            TimePrecision.HOUR,
            confidence = 2,
            reader = sinhalaReader
        )
        assertParsed(
            "\u0db8\u0dd2\u0db1\u0dd2\u0dad\u0dca\u0dad\u0dd4 30 \u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            "2026-12-04T11:30:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = sinhalaReader
        )
        assertParsed(
            "\u0dc0\u0dd2\u0db1\u0dcf\u0da9\u0dd2 2 \u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            "2026-12-04T11:58:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = sinhalaReader
        )
        assertParsed(
            "\u0dad\u0dad\u0dca\u0db4\u0dbb 5 \u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            "2026-12-04T11:59:55Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = sinhalaReader
        )
        assertParsed(
            "\u0daf\u0dd2\u0db1 2 \u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            "2026-12-01T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = sinhalaReader
        )
        assertParsed(
            "\u0daf\u0dc0\u0dc3\u0dca 2 \u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            "2026-12-01T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = sinhalaReader
        )
        assertParsed(
            "\u0dc3\u0dad\u0dd2 1 \u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            "2026-11-26T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = sinhalaReader
        )
        assertParsed(
            "\u0db8\u0dcf\u0dc3 1 \u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            "2026-11-03T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = sinhalaReader
        )
        assertParsed(
            "\u0dc0\u0dc3\u0dbb 1 \u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            "2025-12-03T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = sinhalaReader
        )
    }

    @Test
    fun `relative times in tamil with singular and plural forms`() {
        assertParsed(
            "1 \u0ba8\u0bbe\u0bb3\u0bcd \u0bae\u0bc1\u0ba9\u0bcd",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "1 \u0ba8\u0bbe\u0bb3\u0bcd \u0bae\u0bc1\u0ba9\u0bcd\u0baa\u0bc1",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "\u0b92\u0bb0\u0bc1 \u0ba8\u0bbe\u0bb3\u0bcd \u0bae\u0bc1\u0ba9\u0bcd",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "3 \u0ba8\u0bbe\u0b9f\u0bcd\u0b95\u0bb3\u0bc1\u0b95\u0bcd\u0b95\u0bc1 \u0bae\u0bc1\u0ba9\u0bcd",
            "2026-11-30T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "2 \u0bae\u0ba3\u0bbf \u0ba8\u0bc7\u0bb0\u0ba4\u0bcd\u0ba4\u0bbf\u0bb1\u0bcd\u0b95\u0bc1 \u0bae\u0bc1\u0ba9\u0bcd",
            "2026-12-04T09:30:00Z",
            TimePrecision.HOUR,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "\u0bae\u0ba3\u0bbf \u0ba8\u0bc7\u0bb0\u0bae\u0bcd 2 \u0bae\u0bc1\u0ba9\u0bcd",
            "2026-12-04T09:30:00Z",
            TimePrecision.HOUR,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "5 \u0ba8\u0bbf\u0bae\u0bbf\u0b9f\u0b99\u0bcd\u0b95\u0bb3\u0bc1\u0b95\u0bcd\u0b95\u0bc1 \u0bae\u0bc1\u0ba9\u0bcd",
            "2026-12-04T11:55:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "\u0ba8\u0bbf\u0bae\u0bbf\u0b9f\u0b99\u0bcd\u0b95\u0bb3\u0bc1\u0b95\u0bcd\u0b95\u0bc1 5 \u0bae\u0bc1\u0ba9\u0bcd",
            "2026-12-04T11:55:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "1 \u0bb5\u0bbf\u0ba9\u0bbe\u0b9f\u0bbf \u0bae\u0bc1\u0ba9\u0bcd",
            "2026-12-04T11:59:59Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "2 \u0bb5\u0bbf\u0ba9\u0bbe\u0b9f\u0bbf\u0b95\u0bb3\u0bcd \u0bae\u0bc1\u0ba9\u0bcd",
            "2026-12-04T11:59:58Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "3 \u0bb5\u0bbe\u0bb0\u0b99\u0bcd\u0b95\u0bb3\u0bcd \u0bae\u0bc1\u0ba9\u0bcd",
            "2026-11-12T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "1 \u0bae\u0bbe\u0ba4\u0bae\u0bcd \u0bae\u0bc1\u0ba9\u0bcd",
            "2026-11-03T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "1 \u0b86\u0ba3\u0bcd\u0b9f\u0bc1 \u0bae\u0bc1\u0ba9\u0bcd",
            "2025-12-03T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = tamilReader
        )
    }

    @Test
    fun `numberless now phrases in every language`() {
        val englishPhrases = listOf(
            "now",
            "just now",
            "a moment ago",
            "moments ago",
            "a few seconds ago"
        )
        englishPhrases.forEach { raw ->
            assertParsed(
                raw,
                "2026-12-04T12:00:00Z",
                TimePrecision.EXACT,
                confidence = 2,
                reader = englishReader
            )
        }
        val sinhalaPhrases = listOf(
            "\u0daf\u0dd0\u0db1\u0dca",
            "\u0db8\u0dda \u0db8\u0ddc\u0dc4\u0ddc\u0dad\u0dda",
            "\u0db8\u0ddc\u0dc4\u0ddc\u0dad\u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            "\u0dad\u0dad\u0dca\u0db4\u0dbb \u0d9a\u0dd2\u0dc4\u0dd2\u0db4\u0dba\u0d9a\u0da7 \u0db4\u0dd9\u0dbb"
        )
        sinhalaPhrases.forEach { raw ->
            assertParsed(
                raw,
                "2026-12-04T12:00:00Z",
                TimePrecision.EXACT,
                confidence = 2,
                reader = sinhalaReader
            )
        }
        val tamilPhrases = listOf(
            "\u0b87\u0baa\u0bcd\u0baa\u0bcb\u0ba4\u0bc1",
            "\u0b9a\u0bb1\u0bcd\u0bb1\u0bc1 \u0bae\u0bc1\u0ba9\u0bcd\u0ba9\u0bb0\u0bcd",
            "\u0b9a\u0bbf\u0bb2 \u0bb5\u0bbf\u0ba9\u0bbe\u0b9f\u0bbf\u0b95\u0bb3\u0bc1\u0b95\u0bcd\u0b95\u0bc1 \u0bae\u0bc1\u0ba9\u0bcd\u0baa\u0bc1"
        )
        tamilPhrases.forEach { raw ->
            assertParsed(
                raw,
                "2026-12-04T12:00:00Z",
                TimePrecision.EXACT,
                confidence = 2,
                reader = tamilReader
            )
        }
    }

    @Test
    fun `today and yesterday use the day precision`() {
        listOf("today", "yesterday").forEach { raw ->
            assertParsed(
                raw,
                if (raw == "today") "2026-12-03T18:30:00Z" else "2026-12-02T18:30:00Z",
                TimePrecision.DAY,
                confidence = 2,
                reader = englishReader
            )
        }
        assertParsed(
            "\u0d85\u0daf",
            "2026-12-03T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = sinhalaReader
        )
        assertParsed(
            "\u0d8a\u0dba\u0dda",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = sinhalaReader
        )
        assertParsed(
            "\u0b87\u0ba9\u0bcd\u0bb1\u0bc1",
            "2026-12-03T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "\u0ba8\u0bc7\u0bb1\u0bcd\u0bb1\u0bc1",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = tamilReader
        )
    }

    @Test
    fun `rough relative time coverage edge is never older than the true time`() {
        val cases = listOf(
            Triple("5 hours ago", TimePrecision.HOUR, now.minus(Duration.ofHours(5))),
            Triple("2 days ago", TimePrecision.DAY, now.minus(Duration.ofDays(2))),
            Triple("today", TimePrecision.DAY, now),
            Triple("yesterday", TimePrecision.DAY, now.minus(Duration.ofDays(1)))
        )
        cases.forEach { (raw, precision, trueAt) ->
            val parsed = requireNotNull(englishReader.read(raw, context()))
            assertEquals(precision, parsed.precision)
            val coverage = ListCoverage("main").recordLatest(
                startedAt = now,
                page = listOf(TimedStory(parsed.at, parsed.precision)),
                slack = Duration.ZERO
            )
            val edge = requireNotNull(coverage.top?.oldestAt)
            assertTrue("$raw edge $edge is older than $trueAt", !edge.isBefore(trueAt))
        }
    }

    @Test
    fun `epoch and iso special formats`() {
        assertParsed(
            "1796313600",
            "2026-12-03T16:00:00Z",
            TimePrecision.EXACT,
            zone = "Z",
            confidence = 3,
            reader = englishReader,
            context = context(format = "epoch_s", source = TimeSource.META)
        )
        assertParsed(
            "1796313600.5",
            "2026-12-03T16:00:00.5Z",
            TimePrecision.EXACT,
            zone = "Z",
            confidence = 3,
            reader = englishReader,
            context = context(format = "epoch_s", source = TimeSource.META)
        )
        assertParsed(
            "1796313600123",
            "2026-12-03T16:00:00.123Z",
            TimePrecision.EXACT,
            zone = "Z",
            confidence = 3,
            reader = englishReader,
            context = context(format = "epoch_ms", source = TimeSource.META)
        )
        assertParsed(
            "2026-12-03T16:00:00",
            "2026-12-03T10:30:00Z",
            TimePrecision.EXACT,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = englishReader,
            context = context(format = "iso_local", source = TimeSource.META)
        )
        assertParsed(
            "2026-12-03T16:00:00",
            "2026-12-03T16:00:00Z",
            TimePrecision.EXACT,
            zone = "Z",
            confidence = 3,
            reader = englishReader,
            context = context(format = "iso_utc", source = TimeSource.META)
        )
        assertParsed(
            "2026-12-03",
            "2026-12-03T00:00:00Z",
            TimePrecision.DAY,
            zone = "Z",
            confidence = 2,
            reader = englishReader,
            context = context(format = "iso_utc", source = TimeSource.META)
        )
    }

    @Test
    fun `confidence follows the source and zone`() {
        assertParsed(
            "2026-12-03T16:00:00+05:30",
            "2026-12-03T10:30:00Z",
            TimePrecision.EXACT,
            confidence = 3,
            reader = englishReader,
            context = context(source = TimeSource.PAGE)
        )
        assertParsed(
            "2026-12-03T16:00:00+05:30",
            "2026-12-03T10:30:00Z",
            TimePrecision.EXACT,
            confidence = 3,
            reader = englishReader,
            context = context(source = TimeSource.META)
        )
        assertParsed(
            "2026-12-03T16:00:00+05:30",
            "2026-12-03T10:30:00Z",
            TimePrecision.EXACT,
            confidence = 3,
            reader = englishReader,
            context = context(source = TimeSource.LIST)
        )
        assertParsed(
            "2026-12-03T16:00:00+05:30",
            "2026-12-03T10:30:00Z",
            TimePrecision.EXACT,
            confidence = 2,
            reader = englishReader,
            context = context(source = TimeSource.UPDATED)
        )
        assertParsed(
            "2026-12-03T16:00:00+05:30",
            "2026-12-03T10:30:00Z",
            TimePrecision.EXACT,
            confidence = 1,
            reader = englishReader,
            context = context(source = TimeSource.URL)
        )
        assertParsed(
            "2026-12-03T00:00:00+05:30",
            "2026-12-02T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader,
            context = context(source = TimeSource.PAGE)
        )
    }

    @Test
    fun `cleaning normalizes entities digits and spaces`() {
        assertParsed(
            "&#50;5&#32;December&#32;2026",
            "2026-12-24T18:30:00Z",
            TimePrecision.DAY,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            "\uFF12\uFF15 December 2026",
            "2026-12-24T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader
        )
        assertParsed(
            " 25\tDecember\n 2026 ",
            "2026-12-24T18:30:00Z",
            TimePrecision.DAY,
            confidence = 2,
            reader = englishReader
        )
    }

    @Test
    fun `english is always used beside the pipeline table`() {
        assertParsed(
            "5 hours ago",
            "2026-12-04T06:30:00Z",
            TimePrecision.HOUR,
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "25 December 2026",
            "2026-12-24T18:30:00Z",
            TimePrecision.DAY,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = tamilReader
        )
        assertParsed(
            "25 December 2026",
            "2026-12-24T18:30:00Z",
            TimePrecision.DAY,
            zone = "Asia/Colombo",
            confidence = 2,
            reader = sinhalaReader
        )
    }

    @Test
    fun `reading time grows with the number of dates rather than its square`() {
        val localDates = Dates(
            formats = listOf("MMM d, yyyy h:mm a", "d MMMM yyyy h:mm a")
        )
        val readContext = context(dates = localDates)
        val samples = listOf(
            englishReader to "Fri, 04 Dec 2026 05:24:06 +0000",
            englishReader to "25 December 2026, 10:30 AM",
            englishReader to "2026-12-04T11:21:00+05:30",
            englishReader to "25/12/2026 | 14:05",
            englishReader to "Dec 7, 2026 2:16 PM",
            englishReader to "5 hours ago",
            sinhalaReader to (
                "2026 \u0daf\u0dd9\u0dc3\u0dd0\u0db8\u0dca\u0db6\u0dbb\u0dca 25 " +
                    "\u0db4\u0dd9.\u0dc0. 10:30"
                ),
            sinhalaReader to "5 \u0db4\u0dd0\u0dba \u0d9a\u0da7 \u0db4\u0dd9\u0dbb",
            tamilReader to (
                "12 \u0ba8\u0bb5\u0bae\u0bcd\u0baa\u0bb0\u0bcd 2026 " +
                    "8:15 \u0baa\u0bbf.\u0baa."
                ),
            tamilReader to "1 \u0ba8\u0bbe\u0bb3\u0bcd \u0bae\u0bc1\u0ba9\u0bcd"
        )

        fun readMany(repeats: Int): Int {
            var parsed = 0
            repeat(repeats) {
                samples.forEach { (reader, raw) ->
                    requireNotNull(reader.read(raw, readContext)) { "$raw should parse" }
                    parsed++
                }
            }
            return parsed
        }

        readMany(SMALL_REPEATS)
        readMany(LARGE_REPEATS)
        readMany(LARGE_REPEATS)

        val smallCount = SMALL_REPEATS * samples.size
        val largeCount = LARGE_REPEATS * samples.size
        val smallMs = bestOf(TRIES) { assertEquals(smallCount, readMany(SMALL_REPEATS)) }
        val largeMs = bestOf(TRIES) { assertEquals(largeCount, readMany(LARGE_REPEATS)) }

        println("date read: $smallCount dates in $smallMs ms, $largeCount in $largeMs ms")
        assertPerItemDoesNotGrow("date read", smallCount, smallMs, largeCount, largeMs)
        assertTrue("Reading $largeCount dates took $largeMs ms", largeMs < 10_000)
    }

    private fun bestOf(tries: Int, block: () -> Unit): Long =
        (1..tries).minOf { measureTimeMillis(block) }

    /**
     * Compares the time per value at two sizes. Linear work keeps the cost
     * nearly flat, while square work multiplies it by [SIZE_RATIO], so a factor
     * of [GROWTH_LIMIT] still fails only a square or worse. The fastest try
     * ignores stalls caused by other work on the machine.
     */
    private fun assertPerItemDoesNotGrow(
        label: String,
        smallCount: Int,
        smallMs: Long,
        largeCount: Int,
        largeMs: Long
    ) {
        val smallPerItem = smallMs.coerceAtLeast(1).toDouble() / smallCount
        val largePerItem = largeMs.toDouble() / largeCount
        assertTrue(
            "$label: $smallCount values in $smallMs ms, $largeCount in $largeMs ms",
            largePerItem <= smallPerItem * GROWTH_LIMIT
        )
    }

    @Test
    fun `malformed values are rejected`() {
        val rawValues = listOf(
            "",
            "   ",
            "not a date",
            "12345678",
            "31/02/2026",
            "29/02/2025",
            "2026-13-01",
            "25 Foo 2026",
            "2026-12-03T25:00:00Z",
            "04 Dec 2026 05:24:06 XYZ"
        )
        rawValues.forEach { raw ->
            assertNull(raw, englishReader.read(raw, context()))
            assertNull(raw, sinhalaReader.read(raw, context()))
            assertNull(raw, tamilReader.read(raw, context()))
        }
    }

    @Test
    fun `raw reading leaves plausibility to the resolver`() {
        assertParsed(
            "1999-01-01",
            "1999-01-01T00:00:00Z",
            TimePrecision.DAY,
            zone = "UTC",
            confidence = 2,
            reader = englishReader,
            context = context(zone = ZoneId.of("UTC"))
        )
        assertParsed(
            "2026-12-06T12:00:00Z",
            "2026-12-06T12:00:00Z",
            TimePrecision.EXACT,
            zone = "Z",
            confidence = 3,
            reader = englishReader,
            context = context(source = TimeSource.LIST)
        )
    }

    private data class Case(
        val raw: String,
        val at: String,
        val precision: TimePrecision,
        val confidence: Int
    )

    private data class RecipeCase(
        val format: String,
        val raw: String,
        val at: String,
        val precision: TimePrecision,
        val zone: String,
        val confidence: Int
    )

    private fun assertParsed(
        raw: String,
        at: String,
        precision: TimePrecision,
        zone: String? = null,
        confidence: Int? = null,
        reader: DateReader,
        context: DateReadContext = context()
    ): ParsedTime {
        val parsed = requireNotNull(reader.read(raw, context)) { "$raw should parse" }
        assertEquals("$raw instant", Instant.parse(at), parsed.at)
        assertEquals("$raw precision", precision, parsed.precision)
        assertEquals("$raw source", context.source, parsed.source)
        if (zone != null) assertEquals("$raw zone", zone, parsed.zone)
        if (confidence != null) assertEquals("$raw confidence", confidence, parsed.confidence)
        assertEquals("$raw text", raw.trim().take(160), parsed.text)
        return parsed
    }

    private fun context(
        zone: ZoneId = colombo,
        now: Instant = this.now,
        dates: Dates = Dates(),
        source: TimeSource = TimeSource.LIST,
        format: String? = null,
        zoneOverride: String? = null
    ): DateReadContext = DateReadContext(
        now = now,
        zone = zone,
        dates = dates,
        source = source,
        format = format,
        zoneOverride = zoneOverride
    )

    private fun load(language: String): WordTable =
        WordTable.fromJson(File(wordsDirectory, "$language.json").readText())

    private fun findWordsDirectory(): File {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val candidate = File(directory, "sources/shared/words")
            if (File(candidate, "en.json").isFile) return candidate
            directory = directory.parentFile
        }
        error("The word tables were not found")
    }

    private companion object {
        const val SMALL_REPEATS = 100
        const val LARGE_REPEATS = 400
        const val TRIES = 3
        const val SIZE_RATIO = LARGE_REPEATS / SMALL_REPEATS
        const val GROWTH_LIMIT = SIZE_RATIO - 1.0
    }
}

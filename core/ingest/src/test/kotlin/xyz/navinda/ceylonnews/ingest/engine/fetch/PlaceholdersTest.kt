package xyz.navinda.ceylonnews.ingest.engine.fetch

import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.FetchBody
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.PagerTimeFormat
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

class PlaceholdersTest {
    private val zone = ZoneId.of("Asia/Colombo")

    @Test
    fun `an offset number placeholder alone becomes a JSON number`() {
        val body = buildJsonObject {
            put("limit", JsonPrimitive(10))
            put("offset", JsonPrimitive("{offset:number}"))
        }
        val fetch = Fetch(
            url = "https://example.test/list",
            method = xyz.navinda.ceylonnews.ingest.recipe.HttpMethod.POST,
            body = FetchBody.Json(body)
        )

        val expanded = Placeholders.expand(fetch, mapOf("offset" to "30"))
        val json = (expanded.body as FetchBody.Json).json.jsonObject

        assertEquals(JsonPrimitive(30), json["offset"])
        assertEquals(JsonPrimitive(10), json["limit"])
    }

    @Test
    fun `a cursor time is sent exactly and only the first page adds overlap`() {
        val now = Instant.parse("2026-12-04T12:00:00Z")
        val pager = Pager.Time(overlapMs = 1_000)
        val cursor = Cursor.Time(before = Instant.parse("2026-12-04T11:59:59Z"))

        assertEquals(
            "2026-12-04T12:00:01Z",
            Placeholders.firstPage(pager, now, zone)["before"]
        )
        assertEquals(
            "2026-12-04T11:59:59Z",
            Placeholders.fromCursor(pager, cursor, now, zone)["before"]
        )
    }

    @Test
    fun `a time is written in whole seconds or in milliseconds`() {
        val pager = Pager.Time(overlapMs = 0)
        val whole = Placeholders.firstPage(
            pager,
            Instant.parse("2026-12-04T12:00:00Z"),
            zone
        )["before"]
        val millis = Placeholders.firstPage(
            pager,
            Instant.parse("2026-12-04T12:00:00.123456789Z"),
            zone
        )["before"]

        assertEquals("2026-12-04T12:00:00Z", whole)
        assertEquals("2026-12-04T12:00:00.123Z", millis)
    }

    @Test
    fun `a local time carries no offset`() {
        val pager = Pager.Time(format = PagerTimeFormat.ISO_LOCAL, overlapMs = 0)

        assertEquals(
            "2026-12-04T15:30:00",
            Placeholders.firstPage(pager, Instant.parse("2026-12-04T10:00:00Z"), zone)["before"]
        )
        assertEquals(
            "2026-12-04T15:30:00.500",
            Placeholders.firstPage(
                pager,
                Instant.parse("2026-12-04T10:00:00.500Z"),
                zone
            )["before"]
        )
    }
}

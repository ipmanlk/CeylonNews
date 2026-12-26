package xyz.navinda.ceylonnews.data.catalog

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogWordTablesTest {
    @Test
    fun `bot-check and ad-host tables are kept for the browser renderer`() {
        val botChecks = JsonObject(mapOf("markers" to JsonPrimitive("challenge")))
        val adHosts = JsonObject(mapOf("hosts" to JsonPrimitive("ads.example.lk")))
        val tables = CatalogWordTables.from(
            mapOf(
                "bot-checks" to botChecks,
                "ad-hosts" to adHosts,
                "unknown" to JsonObject(emptyMap())
            )
        )

        assertEquals(mapOf("bot-checks" to botChecks, "ad-hosts" to adHosts), tables.browserTables)
        assertNull(tables.english)
    }

    @Test
    fun `the bundle's bot-check markers are what the fetcher looks for`() {
        val table = Json.parseToJsonElement(BOT_CHECKS)
        val tables = CatalogWordTables.from(mapOf("bot-checks" to table.jsonObject))

        assertTrue(tables.botChecks.matches("<title>Checking</title><p>Are you human?</p>"))
        assertFalse(tables.botChecks.matches("<title>News</title><p>An ordinary page</p>"))
    }

    @Test
    fun `an empty catalog has no browser tables`() {
        assertTrue(CatalogWordTables.Empty.browserTables.isEmpty())
    }

    private companion object {
        const val BOT_CHECKS =
            """{"note": "n", "title": ["(?i)^checking$"], "text": ["(?i)are you human"], "script": ["(?i)cf-chl-"]}"""
    }
}

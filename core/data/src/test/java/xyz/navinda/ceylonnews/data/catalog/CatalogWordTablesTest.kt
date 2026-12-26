package xyz.navinda.ceylonnews.data.catalog

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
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
    fun `an empty catalog has no browser tables`() {
        assertTrue(CatalogWordTables.Empty.browserTables.isEmpty())
    }
}

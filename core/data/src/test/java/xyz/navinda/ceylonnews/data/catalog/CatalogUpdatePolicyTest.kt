package xyz.navinda.ceylonnews.data.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogUpdatePolicyTest {
    @Test
    fun `only public https addresses are allowed outside debug local testing`() {
        assertEquals(
            "https://updates.example.lk/catalog",
            normalizedCatalogAddress("https://updates.example.lk/catalog/", allowLocalHttp = false)
        )
        assertNull(normalizedCatalogAddress("http://updates.example.lk/catalog", false))
        assertNull(normalizedCatalogAddress("http://updates.example.lk/catalog", true))
        assertNull(normalizedCatalogAddress("http://localhost:8080/catalog", false))
        assertNull(normalizedCatalogAddress("https://192.168.1.4/catalog", false))
        assertNull(normalizedCatalogAddress("https://10.0.0.8/catalog", true))
        assertNull(normalizedCatalogAddress("https://127.0.0.1/catalog", true))
        assertNull(normalizedCatalogAddress("https://user:pass@updates.example.lk/catalog", false))
        assertNull(normalizedCatalogAddress("https://updates.example.lk/catalog?token=1", false))
        assertNull(normalizedCatalogAddress("https://updates.example.lk/catalog#top", false))
    }

    @Test
    fun `debug local addresses accept the loopback and emulator hosts only`() {
        for (raw in listOf(
            "http://localhost:8080/catalog",
            "http://127.0.0.1:8080/",
            "http://10.0.2.2:9000/catalog",
            "http://[::1]:8080/catalog"
        )) {
            assertEquals(
                raw.trimEnd('/'),
                normalizedCatalogAddress(raw, allowLocalHttp = true)
            )
        }
    }

    @Test
    fun `automatic triggers respect their spacing and on demand always runs`() {
        val hour = 60 * 60 * 1000L
        val now = 10 * hour
        assertTrue(CatalogUpdateTiming.isDue(CatalogUpdateTrigger.APP_OPEN, now, null))
        assertFalse(
            CatalogUpdateTiming.isDue(
                CatalogUpdateTrigger.APP_OPEN,
                now,
                lastCheckedAt = now - 3 * hour + 1,
                lastSuccessAt = now - 3 * hour + 1
            )
        )
        assertTrue(
            CatalogUpdateTiming.isDue(
                CatalogUpdateTrigger.APP_OPEN,
                now,
                lastCheckedAt = now - 3 * hour,
                lastSuccessAt = now - 3 * hour
            )
        )
        assertFalse(
            CatalogUpdateTiming.isDue(
                CatalogUpdateTrigger.BACKGROUND,
                now,
                now - 12 * hour + 1
            )
        )
        assertTrue(CatalogUpdateTiming.isDue(CatalogUpdateTrigger.BACKGROUND, now, now - 12 * hour))
        assertFalse(
            CatalogUpdateTiming.isDue(
                CatalogUpdateTrigger.RECIPE_FAILURE,
                now,
                now - 6 * hour + 1
            )
        )
        assertTrue(
            CatalogUpdateTiming.isDue(
                CatalogUpdateTrigger.RECIPE_FAILURE,
                now,
                now - 6 * hour
            )
        )
        assertTrue(CatalogUpdateTiming.isDue(CatalogUpdateTrigger.ON_DEMAND, now, now))
    }

    @Test
    fun `a check time in the future counts as due after the clock moves back`() {
        val now = 10 * 60 * 60 * 1000L
        assertTrue(
            CatalogUpdateTiming.isDue(
                CatalogUpdateTrigger.APP_OPEN,
                now,
                lastCheckedAt = now + 3 * 60 * 60 * 1000L
            )
        )
        assertTrue(
            CatalogUpdateTiming.isDue(
                CatalogUpdateTrigger.BACKGROUND,
                now,
                lastCheckedAt = now + 12 * 60 * 60 * 1000L
            )
        )
        assertTrue(
            CatalogUpdateTiming.isDue(
                CatalogUpdateTrigger.RECIPE_FAILURE,
                now,
                lastCheckedAt = now + 6 * 60 * 60 * 1000L
            )
        )
    }

    @Test
    fun `app open uses the last success and allows a retry fifteen minutes after failure`() {
        val now = 10 * 60 * 60 * 1000L
        val minute = 60 * 1000L
        assertFalse(
            CatalogUpdateTiming.isDue(
                CatalogUpdateTrigger.APP_OPEN,
                now,
                lastCheckedAt = now - 20 * minute,
                lastSuccessAt = now - 3 * 60 * minute + 1
            )
        )
        assertFalse(
            CatalogUpdateTiming.isDue(
                CatalogUpdateTrigger.APP_OPEN,
                now,
                lastCheckedAt = now - 14 * minute,
                lastSuccessAt = now - 4 * 60 * minute
            )
        )
        assertTrue(
            CatalogUpdateTiming.isDue(
                CatalogUpdateTrigger.APP_OPEN,
                now,
                lastCheckedAt = now - 15 * minute,
                lastSuccessAt = now - 4 * 60 * minute
            )
        )
    }

    @Test
    fun `bookkeeping accepts a plain address map and keeps refused bundles`() {
        val legacy = CatalogUpdateBookkeepingCodec.decode(
            """{"https://one.example":"\"a\"","https://two.example":"\"b\""}"""
        )
        assertEquals("\"a\"", legacy.etags["https://one.example"])
        assertEquals("\"b\"", legacy.etags["https://two.example"])
        assertTrue(legacy.refused.isEmpty())

        val stored = CatalogUpdateBookkeeping(
            etags = mapOf("https://one.example" to "\"a\""),
            refused = listOf(RefusedCatalogBundle(7, "abc")),
            lastSuccessAt = 10L,
            lastFailureAt = 20L,
            lastAttemptAt = 30L,
            engineLevel = 1
        )
        val decoded = CatalogUpdateBookkeepingCodec.decode(
            CatalogUpdateBookkeepingCodec.encode(stored)
        )
        assertEquals(stored, decoded)
    }
}

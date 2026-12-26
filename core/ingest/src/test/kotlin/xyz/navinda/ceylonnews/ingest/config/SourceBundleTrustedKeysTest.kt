package xyz.navinda.ceylonnews.ingest.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceBundleTrustedKeysTest {
    @Test
    fun `blank spare settings keep only the production key`() {
        assertEquals(
            SourceBundleSignature.productionKeys,
            SourceBundleTrustedKeys.keys("  ", null)
        )
        assertEquals(
            SourceBundleSignature.productionKeys,
            SourceBundleTrustedKeys.keys("spare-id", "  ")
        )
    }

    @Test
    fun `a spare key with its own id joins the trusted set`() {
        val keys = SourceBundleTrustedKeys.keys(" spare-id ", " spare-public-key ")

        assertEquals(2, keys.size)
        assertEquals("spare-public-key", keys["spare-id"])
        assertTrue(
            SourceBundleSignature.PRODUCTION_KEY_ID in keys
        )
    }

    @Test
    fun `a spare cannot replace the production key id`() {
        val keys = SourceBundleTrustedKeys.keys(
            SourceBundleSignature.PRODUCTION_KEY_ID,
            "different-key"
        )

        assertEquals(SourceBundleSignature.productionKeys, keys)
    }
}

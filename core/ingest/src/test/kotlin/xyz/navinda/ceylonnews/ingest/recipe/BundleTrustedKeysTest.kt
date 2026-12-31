package xyz.navinda.ceylonnews.ingest.recipe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BundleTrustedKeysTest {
    @Test
    fun `blank spare settings keep only the production key`() {
        assertEquals(
            BundleSignatureKeys.productionKeys,
            BundleTrustedKeys.keys("  ", null)
        )
        assertEquals(
            BundleSignatureKeys.productionKeys,
            BundleTrustedKeys.keys("spare-id", "  ")
        )
    }

    @Test
    fun `a spare key with its own id joins the trusted set`() {
        val keys = BundleTrustedKeys.keys(" spare-id ", " spare-public-key ")

        assertEquals(2, keys.size)
        assertEquals("spare-public-key", keys["spare-id"])
        assertTrue(
            BundleSignatureKeys.PRODUCTION_KEY_ID in keys
        )
    }

    @Test
    fun `a spare cannot replace the production key id`() {
        val keys = BundleTrustedKeys.keys(
            BundleSignatureKeys.PRODUCTION_KEY_ID,
            "different-key"
        )

        assertEquals(BundleSignatureKeys.productionKeys, keys)
    }
}

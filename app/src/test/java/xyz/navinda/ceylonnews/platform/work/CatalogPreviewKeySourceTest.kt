package xyz.navinda.ceylonnews.platform.work

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.config.SourceBundleSignature

class CatalogPreviewKeySourceTest {
    @Test
    fun `the release provider trusts only the production and spare keys`() {
        val source = ReleaseCatalogPreviewKeySource
        assertNull(source.read())

        val configuration = CatalogUpdateConfiguration.fromBuild(
            urlsText = "https://updates.example/bundles",
            allowLocalHttp = false,
            spareKeyId = "spare-ml-dsa-v1",
            sparePublicKey = "spare-public-key",
            previewKey = source.read()
        )

        assertEquals(
            setOf(SourceBundleSignature.PRODUCTION_KEY_ID, "spare-ml-dsa-v1"),
            configuration.trustedKeys.keys
        )
        assertTrue(
            configuration.trustedKeys.containsKey(SourceBundleSignature.PRODUCTION_KEY_ID)
        )
    }
}

package xyz.navinda.ceylonnews.platform.work

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdateResult
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdateTrigger
import xyz.navinda.ceylonnews.ingest.config.SourceBundleSignature

class CatalogUpdateConfigurationTest {
    @Test
    fun `addresses are trimmed, split and deduplicated`() {
        assertEquals(
            listOf("https://one.example/bundle", "https://two.example"),
            CatalogUpdateConfiguration.parseAddresses(
                " https://one.example/bundle \nhttps://two.example, https://one.example/bundle , ,"
            )
        )
    }

    @Test
    fun `blank urls leave the address list empty`() {
        assertTrue(CatalogUpdateConfiguration.parseAddresses(" \n , ").isEmpty())
    }

    @Test
    fun `debug build settings compile their own addresses and local http allowance`() {
        val configuration = CatalogUpdateConfiguration.fromBuild(
            urlsText = "http://127.0.0.1:8080/updates\nhttps://two.example",
            allowLocalHttp = true,
            spareKeyId = "",
            sparePublicKey = ""
        )

        assertEquals(
            listOf("http://127.0.0.1:8080/updates", "https://two.example"),
            configuration.addresses
        )
        assertTrue(configuration.allowLocalHttp)
        assertEquals(SourceBundleSignature.productionKeys, configuration.trustedKeys)
    }

    @Test
    fun `a debug preview key is trusted only when its provider supplies one`() {
        val preview = CatalogPreviewKey("debug-preview-key", "debug-preview-public-key")
        val debug = CatalogUpdateConfiguration.fromBuild(
            urlsText = "",
            allowLocalHttp = true,
            spareKeyId = "",
            sparePublicKey = "",
            previewKey = preview
        )
        assertEquals("debug-preview-public-key", debug.trustedKeys["debug-preview-key"])
        assertTrue(debug.trustedKeys.keys.contains(SourceBundleSignature.PRODUCTION_KEY_ID))

        val overridden = CatalogUpdateConfiguration.fromBuild(
            urlsText = "",
            allowLocalHttp = false,
            spareKeyId = "",
            sparePublicKey = "",
            previewKey = CatalogPreviewKey(SourceBundleSignature.PRODUCTION_KEY_ID, "not-prod")
        )
        assertEquals(SourceBundleSignature.productionKeys, overridden.trustedKeys)
    }

    @Test
    fun `release build settings refuse local http and include a configured spare key`() {
        val configuration = CatalogUpdateConfiguration.fromBuild(
            urlsText = "https://updates.example/bundles",
            allowLocalHttp = false,
            spareKeyId = "spare-ml-dsa-v1",
            sparePublicKey = "spare-public-key"
        )

        assertFalse(configuration.allowLocalHttp)
        assertEquals(
            setOf(SourceBundleSignature.PRODUCTION_KEY_ID, "spare-ml-dsa-v1"),
            configuration.trustedKeys.keys
        )
        assertEquals("spare-public-key", configuration.trustedKeys["spare-ml-dsa-v1"])
    }

    @Test
    fun `retryable failures ask WorkManager for another attempt and the rest finish`() {
        assertTrue(
            catalogRetryNeeded(CatalogUpdateResult.Failed(retryable = true))
        )
        assertFalse(
            catalogRetryNeeded(CatalogUpdateResult.Failed(retryable = false))
        )
        assertFalse(catalogRetryNeeded(CatalogUpdateResult.Updated(3)))
        assertFalse(catalogRetryNeeded(CatalogUpdateResult.UpToDate(3)))
        assertFalse(catalogRetryNeeded(CatalogUpdateResult.OlderIgnored(2, 3)))
        assertFalse(catalogRetryNeeded(CatalogUpdateResult.Skipped))
        assertEquals(CatalogUpdateTrigger.BACKGROUND, CatalogUpdateTrigger.parse("BACKGROUND"))
    }
}

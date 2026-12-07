package xyz.navinda.ceylonnews.ingest.config

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourceBundleSignatureDeviceTest {
    @Test
    fun bundledMlDsaSignatureVerifiesOnDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val classLoader = checkNotNull(context.classLoader)
        val payload = classLoader.getResourceAsStream(BUNDLE_PATH)
            ?.use { it.readBytes() }
            ?: error("Missing bundled source catalog")
        val detachedSignature = classLoader.getResourceAsStream(SIGNATURE_PATH)
            ?.use { it.readBytes() }
            ?: error("Missing bundled source signature")

        val bundle = SourceBundleSignature(SourceBundleSignature.productionKeys).verify(
            payload,
            detachedSignature
        )

        assertEquals(SourceBundleSignature.PRODUCTION_KEY_ID, bundle.keyId)
        assertTrue(bundle.sources.isNotEmpty())
    }

    private companion object {
        const val BUNDLE_PATH = "sources/bundle.json"
        const val SIGNATURE_PATH = "sources/bundle.sig"
    }
}

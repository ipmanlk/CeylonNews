package xyz.navinda.ceylonnews.platform.work

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DebugCatalogPreviewKeySourceTest {
    @Test
    fun `the debug provider reads the preview public key asset`() {
        val body = "ZGVidWctcHVibGljLWtleQ=="
        var openedName: String? = null
        val source = DebugCatalogPreviewKeySource { name ->
            openedName = name
            ByteArrayInputStream(
                "-----BEGIN PUBLIC KEY-----\n$body\n-----END PUBLIC KEY-----\n"
                    .toByteArray(Charsets.UTF_8)
            )
        }

        val key = source.read()

        assertEquals("catalog/preview-key.pub", openedName)
        assertEquals("ceylonnews-debug-preview-ml-dsa-65-v1", key?.keyId)
        assertEquals(body, key?.publicKey)
        assertNull(DebugCatalogPreviewKeySource { null }.read())
    }
}

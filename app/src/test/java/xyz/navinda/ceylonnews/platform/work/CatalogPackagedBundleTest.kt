package xyz.navinda.ceylonnews.platform.work

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.BundleSignatureKeys

class CatalogPackagedBundleTest {
    @Test
    fun `reads the catalog bundle and signature from assets`() {
        val assets = mapOf(
            "catalog/bundle.json" to byteArrayOf(1, 2, 3),
            "catalog/bundle.sig" to byteArrayOf(4, 5)
        )
        val bundle = CatalogPackagedBundle { path ->
            assets[path]?.let(::ByteArrayInputStream)
        }

        val signed = bundle.read()

        assertNotNull(signed)
        assertEquals(listOf(1, 2, 3), signed?.bytes?.map { it.toInt() })
        assertEquals(listOf(4, 5), signed?.signature?.map { it.toInt() })
    }

    @Test
    fun `a missing bundle or signature reads as no packaged bundle`() {
        assertNull(
            CatalogPackagedBundle { null }.read()
        )
        assertNull(
            CatalogPackagedBundle { path ->
                if (path == "catalog/bundle.json") {
                    ByteArrayInputStream(byteArrayOf(1))
                } else {
                    null
                }
            }.read()
        )
    }

    @Test
    fun `an oversized signature or bundle is refused before it is used`() {
        val oversizedSignature = ByteArray(BundleSignatureKeys.MAX_SIGNATURE_BYTES + 1)
        assertNull(
            CatalogPackagedBundle { path ->
                if (path == "catalog/bundle.json") {
                    ByteArrayInputStream(byteArrayOf(1))
                } else {
                    ByteArrayInputStream(oversizedSignature)
                }
            }.read()
        )
        val oversizedBundle = ByteArray(2 * 1024 * 1024 + 1)
        assertNull(
            CatalogPackagedBundle { path ->
                if (path == "catalog/bundle.json") {
                    ByteArrayInputStream(oversizedBundle)
                } else {
                    ByteArrayInputStream(byteArrayOf(1))
                }
            }.read()
        )
    }

    @Test
    fun `an interrupted asset read leaves no packaged bundle`() {
        val failing = object : InputStream() {
            private var read = 0

            override fun read(): Int {
                if (read++ == 0) return 1
                throw IOException("interrupted")
            }
        }
        assertNull(
            CatalogPackagedBundle { path ->
                if (path == "catalog/bundle.json") {
                    failing
                } else {
                    ByteArrayInputStream(byteArrayOf(1))
                }
            }.read()
        )
    }
}

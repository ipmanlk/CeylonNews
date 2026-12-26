package xyz.navinda.ceylonnews.platform.work

import android.content.res.AssetManager
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import xyz.navinda.ceylonnews.data.catalog.PackagedBundle
import xyz.navinda.ceylonnews.data.catalog.SignedBundle
import xyz.navinda.ceylonnews.ingest.config.SourceBundleSignature
import xyz.navinda.ceylonnews.ingest.recipe.BundleRules

/** Reads the signed bundle packaged under `catalog/` in the app assets. */
class CatalogPackagedBundle(private val openAsset: (String) -> InputStream?) : PackagedBundle {
    constructor(assets: AssetManager) : this({ path ->
        try {
            assets.open(path)
        } catch (error: IOException) {
            null
        }
    })

    override fun read(): SignedBundle? {
        val bytes = readBounded(BUNDLE_PATH, BundleRules.MAX_BYTES) ?: return null
        val signature = readBounded(SIGNATURE_PATH, SourceBundleSignature.MAX_SIGNATURE_BYTES)
            ?: return null
        return SignedBundle(bytes, signature)
    }

    private fun readBounded(path: String, limit: Int): ByteArray? {
        val input = try {
            openAsset(path)
        } catch (error: IOException) {
            null
        } ?: return null
        return try {
            input.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > limit) return null
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } catch (error: IOException) {
            null
        }
    }

    private companion object {
        const val BUNDLE_PATH = "catalog/bundle.json"
        const val SIGNATURE_PATH = "catalog/bundle.sig"
    }
}

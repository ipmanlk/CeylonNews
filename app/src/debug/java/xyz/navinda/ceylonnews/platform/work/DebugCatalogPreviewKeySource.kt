package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import android.content.res.AssetManager
import java.io.IOException
import java.io.InputStream
import java.util.Base64

/** Reads the debug-only asset beside the preview bundle and pins its public key. */
internal class DebugCatalogPreviewKeySource(private val openAsset: (String) -> InputStream?) :
    CatalogPreviewKeySource {
    constructor(assets: AssetManager) : this({ name ->
        try {
            assets.open(name)
        } catch (error: IOException) {
            null
        }
    })

    override fun read(): CatalogPreviewKey? {
        val text = try {
            openAsset(ASSET_NAME)?.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (error: IOException) {
            null
        } ?: return null
        val body = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("-----") }
            .joinToString("")
        if (body.isEmpty()) return null
        return try {
            Base64.getDecoder().decode(body)
            CatalogPreviewKey(PREVIEW_KEY_ID, body)
        } catch (error: IllegalArgumentException) {
            null
        }
    }

    internal companion object {
        const val ASSET_NAME = "catalog/preview-key.pub"
        const val PREVIEW_KEY_ID = "ceylonnews-debug-preview-ml-dsa-65-v1"
    }
}

/** The debug variant supplies the asset-backed preview key source. */
internal object PlatformCatalogPreviewKeySource {
    fun create(context: Context): CatalogPreviewKeySource =
        DebugCatalogPreviewKeySource(context.assets)
}

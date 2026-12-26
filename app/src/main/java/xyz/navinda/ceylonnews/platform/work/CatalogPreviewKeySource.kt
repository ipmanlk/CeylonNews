package xyz.navinda.ceylonnews.platform.work

/** The id and public key of a throwaway preview signing key, when a debug build has one. */
internal data class CatalogPreviewKey(val keyId: String, val publicKey: String)

/** Reads the build-only preview public key a debug package may carry. */
internal interface CatalogPreviewKeySource {
    fun read(): CatalogPreviewKey?
}

/** The release fallback: no preview key asset is read or trusted. */
internal object ReleaseCatalogPreviewKeySource : CatalogPreviewKeySource {
    override fun read(): CatalogPreviewKey? = null
}

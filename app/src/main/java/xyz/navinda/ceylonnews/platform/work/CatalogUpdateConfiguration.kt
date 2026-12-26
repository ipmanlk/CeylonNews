package xyz.navinda.ceylonnews.platform.work

import xyz.navinda.ceylonnews.BuildConfig
import xyz.navinda.ceylonnews.ingest.config.SourceBundleTrustedKeys

/** Build settings for signed catalog bundle updates. */
data class CatalogUpdateConfiguration(
    val addresses: List<String>,
    val allowLocalHttp: Boolean,
    val trustedKeys: Map<String, String>
) {
    companion object {
        internal fun fromBuild(
            urlsText: String = BuildConfig.CATALOG_UPDATE_URLS,
            allowLocalHttp: Boolean = BuildConfig.CATALOG_ALLOW_LOCAL_HTTP,
            spareKeyId: String = BuildConfig.CATALOG_SPARE_KEY_ID,
            sparePublicKey: String = BuildConfig.CATALOG_SPARE_PUBLIC_KEY,
            previewKey: CatalogPreviewKey? = null
        ): CatalogUpdateConfiguration = CatalogUpdateConfiguration(
            addresses = parseAddresses(urlsText),
            allowLocalHttp = allowLocalHttp,
            trustedKeys = trustedKeys(spareKeyId, sparePublicKey, previewKey)
        )

        private fun trustedKeys(
            spareKeyId: String,
            sparePublicKey: String,
            previewKey: CatalogPreviewKey?
        ): Map<String, String> {
            val keys = SourceBundleTrustedKeys.keys(spareKeyId, sparePublicKey)
            if (previewKey == null) return keys
            val id = previewKey.keyId.trim()
            val publicKey = previewKey.publicKey.trim()
            if (id.isEmpty() || publicKey.isEmpty() || id in keys) return keys
            return keys + (id to publicKey)
        }

        fun parseAddresses(text: String): List<String> =
            text.split('\n', ',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
    }
}

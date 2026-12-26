package xyz.navinda.ceylonnews.ingest.config

/**
 * Builds the set of pinned bundle keys: the production key plus an optional spare
 * public key whose id must differ from the production one.
 */
object SourceBundleTrustedKeys {
    fun keys(spareKeyId: String?, sparePublicKey: String?): Map<String, String> {
        val production = SourceBundleSignature.productionKeys
        val id = spareKeyId?.trim().orEmpty()
        val publicKey = sparePublicKey?.trim().orEmpty()
        if (id.isEmpty() || publicKey.isEmpty() || id in production) return production
        return production + (id to publicKey)
    }
}

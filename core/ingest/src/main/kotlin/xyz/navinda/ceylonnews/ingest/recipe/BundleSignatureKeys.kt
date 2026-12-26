package xyz.navinda.ceylonnews.ingest.recipe

/** The production signing key pinned for source bundles and the largest signature read. */
object BundleSignatureKeys {
    const val MAX_SIGNATURE_BYTES = 8 * 1024
    const val PRODUCTION_KEY_ID = "ceylonnews-sources-prod-ml-dsa-65-v1"

    private val productionPublicKey = listOf(
        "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"
    ).joinToString("")

    val productionKeys = mapOf(PRODUCTION_KEY_ID to productionPublicKey)
}

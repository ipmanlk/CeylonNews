package xyz.navinda.ceylonnews.ingest.recipe

/** The production signing key pinned for source bundles and the largest signature read. */
object BundleSignatureKeys {
    const val MAX_SIGNATURE_BYTES = 1024
    const val PRODUCTION_KEY_ID = "ceylonnews-sources-prod-ed25519-v1"

    private const val PRODUCTION_PUBLIC_KEY =
        "MCowBQYDK2VwAyEAbsyQuk6MMNlSAKhi2HcOBEVm9XCu1r57xRLjRGuOxjY="

    val productionKeys = mapOf(PRODUCTION_KEY_ID to PRODUCTION_PUBLIC_KEY)
}

package xyz.navinda.ceylonnews.ingest.recipe

/** The shared tables in a signed bundle that are not language word tables. */
object BundleTables {
    const val BOT_CHECKS = "bot-checks"
    const val AD_HOSTS = "ad-hosts"

    /** Publisher ids each language starts with: `{"si": ["lankadeepa"], "en": []}`. */
    const val RECOMMENDED = "recommended"

    val SPECIAL: Set<String> = setOf(BOT_CHECKS, AD_HOSTS, RECOMMENDED)
}

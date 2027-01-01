package xyz.navinda.ceylonnews.data.settings

/**
 * The short list of popular publishers each language starts with. The list lives in the
 * app so a released binary never depends on a newer source bundle to name them.
 */
object RecommendedSources {
    private val byLanguage: Map<String, Set<String>> = mapOf(
        "si" to linkedSetOf(
            "lankadeepa",
            "derana",
            "hiru-news",
            "newsfirst",
            "divaina",
            "bbc"
        ),
        "en" to linkedSetOf(
            "derana",
            "daily-mirror",
            "newswire",
            "newsfirst",
            "economynext",
            "daily-ft",
            "sunday-times"
        ),
        "ta" to linkedSetOf(
            "tamilwin",
            "virakesari",
            "tamil-mirror",
            "athavan-news",
            "newsfirst",
            "bbc"
        )
    )

    /** The recommended publisher ids for a language, falling back to English. */
    fun idsFor(language: String): Set<String> =
        byLanguage[language] ?: byLanguage.getValue("en")

    /** The languages that carry an explicit recommended list. */
    fun languages(): Set<String> = byLanguage.keys
}

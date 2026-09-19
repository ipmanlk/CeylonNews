package xyz.navinda.ceylonnews.data.paging

import java.security.MessageDigest

/**
 * Builds the key that keeps one list's cursor bookkeeping separate from every
 * other list's, so two filter sets can never resume from each other's page.
 */
object ListKey {
    fun feed(language: String, sourceIds: Collection<String>): String =
        "feed:$language:${fingerprint(sourceIds.sorted().joinToString(","))}"

    fun search(language: String?, query: String, sourceIds: Collection<String>): String =
        "search:${language ?: "all"}:${fingerprint(query.trim().lowercase())}:" +
            fingerprint(sourceIds.sorted().joinToString(","))

    private fun fingerprint(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}

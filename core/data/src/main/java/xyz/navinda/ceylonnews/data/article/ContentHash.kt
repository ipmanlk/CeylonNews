package xyz.navinda.ceylonnews.data.article

import java.security.MessageDigest

/** The SHA-256 hex digest of stored block JSON, used to tell whether an article changed. */
internal fun contentHash(json: String): String = MessageDigest.getInstance("SHA-256")
    .digest(json.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it) }

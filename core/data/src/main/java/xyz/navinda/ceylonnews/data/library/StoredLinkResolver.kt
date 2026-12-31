package xyz.navinda.ceylonnews.data.library

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.article.ArticleReader
import xyz.navinda.ceylonnews.ingest.net.UrlCanonicalizer

private const val HTTP_PREFIX = "http://"
private const val HTTPS_PREFIX = "https://"

/** Where a publisher web link opens: a stored story or the publisher's page. */
sealed interface StoredLinkTarget {
    data class Story(val articleId: String) : StoredLinkTarget

    data class Browser(val url: String) : StoredLinkTarget
}

/** Canonicalizes a publisher address and keeps only http and https links. */
fun canonicalPublisherUrl(rawUrl: String?): String? {
    val raw = rawUrl?.trim().orEmpty()
    if (raw.isEmpty()) return null
    val canonical = runCatching { UrlCanonicalizer.canonicalize(raw) }.getOrNull() ?: return null
    return canonical.takeIf { url ->
        url.startsWith(HTTP_PREFIX) || url.startsWith(HTTPS_PREFIX)
    }
}

/**
 * Resolves links into the app against the new store. A publisher address opens
 * its saved story when the URL key exists and otherwise opens in the browser;
 * malformed or unsupported addresses resolve to nothing.
 */
@Singleton
class StoredLinkResolver @Inject constructor(private val reader: ArticleReader) {
    suspend fun resolveWebLink(rawUrl: String): StoredLinkTarget? {
        val url = canonicalPublisherUrl(rawUrl) ?: return null
        val articleId = try {
            withContext(Dispatchers.IO) { reader.resolveId("", url) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        return articleId?.takeIf { it.isNotBlank() }?.let(StoredLinkTarget::Story)
            ?: StoredLinkTarget.Browser(url)
    }
}

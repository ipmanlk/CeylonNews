package xyz.navinda.ceylonnews.ingest.discovery

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.extraction.ArticleExtractionException
import xyz.navinda.ceylonnews.ingest.http.NetworkHttpException
import xyz.navinda.ceylonnews.ingest.http.PublisherHostException
import xyz.navinda.ceylonnews.ingest.http.ResponseTooLargeException

/** The publisher's registrable host for one language pipeline. */
internal fun publisherHost(language: SourceLanguage): String? {
    val siteHost = language.siteHost
    val url = if (siteHost != null) {
        "https://$siteHost".toHttpUrlOrNull()
    } else {
        language.discovery.url.toHttpUrlOrNull()
    }
    val host = url?.host ?: return null
    // The public-suffix table is a resource; a stripped-down JVM test may not
    // ship it, so fall back to the exact host rather than failing.
    return runCatching { url.topPrivateDomain() }.getOrNull() ?: host
}

/** Restricts an article URL to the publisher's own host and upgrades it to https. */
internal fun securePublisherUrl(url: String, publisherHost: String): String? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    val host = parsed.host
    if (host != publisherHost && !host.endsWith(".$publisherHost")) return null
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
    return parsed.newBuilder().scheme("https").build().toString()
}

/** Parses a `robots.txt` crawl delay such as `2s`, `500ms` or `1m`. */
internal fun parseCrawlDelay(value: String?): Long = runCatching {
    val amount = value?.dropLastWhile(Char::isLetter)?.toLongOrNull() ?: return 0L
    when (value.takeLastWhile(Char::isLetter)) {
        "ms" -> amount
        "s" -> TimeUnit.SECONDS.toMillis(amount)
        "m" -> TimeUnit.MINUTES.toMillis(amount)
        "h" -> TimeUnit.HOURS.toMillis(amount)
        else -> 0L
    }
}.getOrDefault(0L)

/** Maps transport failures onto the ingest failure categories. */
internal fun classify(error: Exception, url: String): SourceIngestException {
    val kind = when {
        error is ResponseTooLargeException -> IngestFailureKind.TooLarge

        error is NetworkHttpException && error.cause is SocketTimeoutException ->
            IngestFailureKind.Timeout

        error is NetworkHttpException && error.cause is java.io.InterruptedIOException ->
            IngestFailureKind.Timeout

        error is NetworkHttpException -> IngestFailureKind.Network

        error is PublisherHostException -> IngestFailureKind.Blocked

        error is ArticleExtractionException -> IngestFailureKind.Parse

        error is IOException -> IngestFailureKind.Network

        else -> IngestFailureKind.Network
    }
    return SourceIngestException(IngestFailure(kind, url, detail = error.message))
}

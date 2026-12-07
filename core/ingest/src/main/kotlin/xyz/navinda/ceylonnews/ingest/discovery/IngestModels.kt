package xyz.navinda.ceylonnews.ingest.discovery

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.time.TimeSource

data class SourceValidators(val etag: String? = null, val lastModified: String? = null)

data class SourceArticleCandidate(
    val url: String,
    val title: String?,
    val excerpt: String?,
    val contentHtml: String?,
    val feedPublishedRaw: String?,
    val feedUpdatedRaw: String?,
    val imageUrl: String?,
    val feedPosition: Int,
    val listingPublishedRaw: String? = null,
    val pagePublishedRaw: String? = null,
    val pagePublishedSource: TimeSource? = null,
    val pageUpdatedRaw: String? = null,
    val pageUpdatedSource: TimeSource? = null
)

data class DiscoveryBatch(
    val sourceId: String,
    val language: String,
    val candidates: List<SourceArticleCandidate>,
    val validators: SourceValidators,
    val notModified: Boolean = false,
    val browserDeferred: Boolean = false
)

enum class BrowserRenderMode {
    RawBody,
    Dom
}

data class BrowserRenderRequest(
    val url: String,
    val mode: BrowserRenderMode,
    val allowImages: Boolean,
    val allowScripts: List<String>,
    val allowXhr: List<String>,
    val siteHost: String = url.toHttpUrlOrNull()?.host.orEmpty(),
    val dismissSelectors: List<String> = emptyList(),
    val sourceId: String = siteHost,
    val language: String = ""
)

fun interface SourceBrowserRenderer {
    suspend fun render(request: BrowserRenderRequest): String
}

enum class IngestFailureKind {
    Network,
    Http,
    Robots,
    Timeout,
    Parse,
    TooLarge,
    BrowserUnavailable,
    Blocked
}

data class IngestFailure(
    val kind: IngestFailureKind,
    val url: String,
    val status: Int? = null,
    val detail: String? = null
)

class SourceIngestException(val failure: IngestFailure) :
    IOException(
        "${failure.kind.name.lowercase()} while ingesting ${failure.url}"
    )

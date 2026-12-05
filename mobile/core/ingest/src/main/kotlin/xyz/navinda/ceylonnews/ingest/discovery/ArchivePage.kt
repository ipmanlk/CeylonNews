package xyz.navinda.ceylonnews.ingest.discovery

/** Where the next archive request resumes. The token is mechanism-specific. */
data class ArchiveCursor(val token: String?, val oldestSortAt: Long)

/** One page of older articles, parsed from a publisher archive surface. */
data class ArchivePage(
    val sourceId: String,
    val language: String,
    val candidates: List<SourceArticleCandidate>,
    val nextToken: String?,
    val pageUrl: String,
    val bytes: Int,
    val newCandidates: Int,
    val reachedAgeLimit: Boolean
)

package xyz.navinda.ceylonnews.data.repository

/** Discovery and archive operations used by foreground feed screens. */
interface FeedRefreshOperations {
    suspend fun refresh(
        language: String?,
        sourceIds: Set<String>? = null,
        foreground: Boolean = false,
        force: Boolean = false,
        includeBodies: Boolean = true,
        browserDiscovery: BrowserDiscovery = BrowserDiscovery.Include,
        onSourceFinished: ((done: Int, total: Int) -> Unit)? = null
    ): Result<RefreshReport>

    suspend fun archive(
        language: String?,
        sourceIds: Set<String>? = null,
        reason: ArchiveReason,
        foreground: Boolean,
        maxPages: Int = 2,
        maxSources: Int = 2
    ): Result<ArchiveReport>
}

package xyz.navinda.ceylonnews.data.article

import xyz.navinda.ceylonnews.data.catalog.CatalogState
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.feed.FeedOrder
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedSources
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.list.StoredUrlKeys
import xyz.navinda.ceylonnews.ingest.net.UrlCanonicalizer
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen

/** The feed scope one stored story is read in while no feed session is attached. */
internal data class FeedWindow(
    val language: String,
    val pipelines: List<String>,
    val allPipelines: Int,
    val snapshotRow: Long,
    val held: List<Long>,
    val horizon: Long,
    val hideRead: Int,
    val readBefore: Long
)

/** The same scope expressed by an open feed session. */
internal fun FeedOrder.toWindow(): FeedWindow = FeedWindow(
    language = language,
    pipelines = pipelines,
    allPipelines = allPipelines,
    snapshotRow = snapshotRow,
    held = held,
    horizon = horizon,
    hideRead = hideRead,
    readBefore = readBefore
)

/** The stored story id named by an opaque id, a URL or a publisher address. */
internal suspend fun resolveStoredArticleId(
    database: NewsDatabase,
    catalog: CatalogStore,
    articleId: String,
    articleUrl: String?
): String? {
    val dao = database.articleDao()
    val rawId = articleId.trim()
    if (rawId.isNotEmpty()) {
        dao.byId(rawId)?.let { return it.articleId }
    }
    val raw = (articleUrl ?: articleId).trim()
    if (raw.isEmpty()) return null
    val state = catalog.state.value ?: catalog.load()
    val aliases = hostAliases(state)
    val queue = ArrayDeque<String>()
    val seen = mutableSetOf<String>()
    fun add(value: String?) {
        val text = value?.trim().orEmpty()
        if (text.isNotEmpty() && seen.add(text)) queue.addLast(text)
    }
    add(raw)
    var steps = 0
    while (queue.isNotEmpty() && steps < MAX_RESOLVE_STEPS) {
        val candidate = queue.removeFirst()
        steps++
        dao.byKey(candidate)?.let { return it.articleId }
        val withoutSlash = candidate.removeSuffix("/")
        if (withoutSlash != candidate) add(withoutSlash)
        if (candidate.startsWith("//")) add("https:$candidate")
        add("$candidate/")
        val scheme = when {
            candidate.startsWith("http://") || candidate.startsWith("https://") -> candidate
            else -> "https://$candidate"
        }
        val canonical = UrlCanonicalizer.canonicalize(scheme)
        add(canonical)
        val keys = listOfNotNull(
            StoredUrlKeys.key(candidate),
            StoredUrlKeys.key(scheme),
            canonical?.let(StoredUrlKeys::key)
        ).distinct()
        for (key in keys) {
            add(key)
            add("$key/")
            val moved = StoredUrlKeys.rewrite(key, aliases)
            if (moved != null) {
                add(moved)
                add("https://$moved")
            }
        }
        listOfNotNull(candidate, scheme, canonical).distinct().forEach { url ->
            val moved = StoredUrlKeys.urlMove(url, aliases)?.new ?: return@forEach
            add(moved)
            add(UrlCanonicalizer.canonicalize(moved))
            add(StoredUrlKeys.key(moved))
        }
    }
    return null
}

private fun hostAliases(state: CatalogState): Map<String, String> = buildMap {
    state.pipelines.forEach { pipeline ->
        pipeline.recipe?.site?.hostAliases.orEmpty().forEach { (old, next) ->
            put(old, next)
        }
    }
}

private const val MAX_RESOLVE_STEPS = 96

/** The feed scope for a stored story, from the reader's language and source choices. */
internal suspend fun defaultFeedWindow(
    database: NewsDatabase,
    state: CatalogState,
    settings: UserSettings,
    nowMillis: Long,
    row: StoredArticleEntity
): FeedWindow {
    val sources = FeedSources(database, Clock { nowMillis })
    val resolved = sources.resolve(
        state,
        settings,
        FeedRequest(
            slot = FeedRequest.DEFAULT_SLOT,
            screen = FeedScreen.HOME,
            language = row.language
        )
    )
    return FeedWindow(
        language = resolved.identity.language,
        pipelines = resolved.queryPipelines,
        allPipelines = if (resolved.allPipelines) 1 else 0,
        snapshotRow = database.articleDao().maxRowId() ?: 0L,
        held = listOf(-1L),
        horizon = Long.MIN_VALUE,
        hideRead = if (resolved.identity.hideRead) 1 else 0,
        readBefore = nowMillis
    )
}

/** Turns related or next story rows into cards with one catalog lookup per call. */
internal fun summariesForRows(
    rows: List<StoredArticleEntity>,
    state: CatalogState
): List<ArticleSummary> {
    if (rows.isEmpty()) return emptyList()
    val recipes = state.pipelines.associate { it.id to it.recipe }
    return rows.map { row -> summaryOf(row, recipes[row.pipelineId]) }
}

/** The saved copy of a stored story card. */
internal fun savedArticleFor(
    row: StoredArticleEntity,
    imageReferer: String?,
    savedAt: Long
): SavedArticleEntity = SavedArticleEntity(
    articleId = row.articleId,
    savedAt = savedAt,
    title = row.title,
    sourceName = row.sourceName,
    imageUrl = row.imageUrl,
    ingestedAt = row.firstSeenAt,
    imageReferer = imageReferer,
    publishedAt = row.publishedAt,
    timePrecision = row.timePrecision ?: "day",
    timeConfidence = row.timeConfidence ?: 0,
    timeSource = row.timeSource,
    timeKind = "added",
    timeStatus = row.timeStatus ?: "missing",
    publishedRaw = row.timeRaw,
    publishedZone = row.timeZone,
    updatedAt = row.updatedAt
)

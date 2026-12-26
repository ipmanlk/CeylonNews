package xyz.navinda.ceylonnews.data.feed

import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import xyz.navinda.ceylonnews.data.store.ArticleWriter
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.RejectedEntity
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.data.store.StoredKeys
import xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.engine.time.DateResolver
import xyz.navinda.ceylonnews.ingest.engine.time.Placement
import xyz.navinda.ceylonnews.ingest.engine.time.PlacementItem
import xyz.navinda.ceylonnews.ingest.engine.time.Positioner
import xyz.navinda.ceylonnews.ingest.engine.time.ResolvedTime
import xyz.navinda.ceylonnews.ingest.engine.time.StoredPosition
import xyz.navinda.ceylonnews.ingest.engine.time.StoryOrigin
import xyz.navinda.ceylonnews.ingest.engine.time.StoryPositions
import xyz.navinda.ceylonnews.ingest.engine.time.TimeStatus
import xyz.navinda.ceylonnews.ingest.recipe.ImageReferer
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

/** The rejection reason a link rule leaves; it never becomes a stored rejection. */
private const val LINK_RULE_REASON = "link_rule"

/** How long a stored rejection gives the story another chance. */
private const val REJECTION_TTL_MILLIS = 35L * 24 * 60 * 60 * 1000

/** One list answer as the story writer reads it: its items and the answer's own time. */
internal data class PageItems(val items: List<Item>, val answerNow: Instant)

/** The facts a story needs about the pipeline it joins. */
internal data class PipelineStoryInfo(
    val pipelineId: String,
    val sourceId: String,
    val sourceName: String,
    val language: String,
    val articleHash: String? = null
)

/** What writing one batch of stories did. */
internal data class StorySaveStats(
    val stories: Int = 0,
    val rejected: Int = 0,
    val announced: Int = 0,
    val bodies: Int = 0
) {
    operator fun plus(other: StorySaveStats): StorySaveStats = StorySaveStats(
        stories = stories + other.stories,
        rejected = rejected + other.rejected,
        announced = announced + other.announced,
        bodies = bodies + other.bodies
    )
}

/** What the story writer stored, and the rows that carried inline text or a raw copy. */
internal data class StorySaveOutcome(
    val stats: StorySaveStats = StorySaveStats(),
    val inlineRows: List<SavedInlineStory> = emptyList(),
    val savedRows: List<SavedInlineStory> = emptyList()
)

/**
 * Writes list items as stored stories, their keys and search rows. One story keeps one
 * row: an existing row found by any of the item's keys is updated, never duplicated.
 * A re-seen story follows [StoryPositions] so its place does not move under an open feed,
 * and its alert mark is never removed.
 *
 * Call this inside the transaction that also saves coverage and pipeline health, so a
 * failed write leaves neither behind.
 */
internal class StorySaver(private val database: NewsDatabase, private val nowMillis: () -> Long) {
    private val articles = database.articleDao()
    private val rejected = database.rejectedDao()
    private val writer = ArticleWriter(database)

    suspend fun save(
        info: PipelineStoryInfo,
        pages: List<PageItems>,
        origin: StoryOrigin,
        now: Instant,
        recipe: Recipe? = null,
        /** Null when the pipeline is not allowed to announce anything yet. */
        announceBefore: Long? = null,
        announceCutoff: Instant? = null
    ): StorySaveOutcome {
        var stats = StorySaveStats()
        val inlineRows = mutableListOf<SavedInlineStory>()
        val savedRows = mutableListOf<SavedInlineStory>()
        for (page in pages) {
            stats += savePage(
                info, page, origin, now, recipe, announceBefore, announceCutoff,
                inlineRows, savedRows
            )
        }
        return StorySaveOutcome(stats, inlineRows, savedRows)
    }

    private suspend fun savePage(
        info: PipelineStoryInfo,
        page: PageItems,
        origin: StoryOrigin,
        now: Instant,
        recipe: Recipe?,
        announceBefore: Long?,
        announceCutoff: Instant?,
        inlineRows: MutableList<SavedInlineStory>,
        savedRows: MutableList<SavedInlineStory>
    ): StorySaveStats {
        val resolved = DateResolver.resolveBatch(
            page.items.map { item -> item.time?.let { listOf(it) }.orEmpty() },
            page.answerNow
        )
        val placed = Positioner.place(
            page.items.mapIndexed { index, item ->
                PlacementItem(resolved[index], now, index)
            },
            origin,
            page.answerNow
        )
        val nowValue = now.toEpochMilli()
        var stories = 0
        var rejectedCount = 0
        var announced = 0
        page.items.forEachIndexed { index, item ->
            val reason = item.rejected
            if (reason != null) {
                if (reason != LINK_RULE_REASON) {
                    saveRejection(info, item, reason, nowValue)
                    rejectedCount++
                }
                return@forEachIndexed
            }
            if (!item.filled) return@forEachIndexed
            val position = placed[index]
            val sortAt = position.sortAt ?: return@forEachIndexed
            val placement = position.placement ?: return@forEachIndexed
            val keys = keysOf(item, info.pipelineId)
            if (keys.isEmpty()) return@forEachIndexed
            val plainId = sha256(item.url)
            val scopedId = sha256("${info.pipelineId}\u0000${item.url}")
            val existing = existingRow(info.pipelineId, keys, plainId, scopedId)
            val incomingOrigin = origin
            val firstSeen = existing?.firstSeenAt ?: nowValue
            val chosen = if (existing != null) {
                StoryPositions.seenAgain(
                    storedPosition(existing),
                    resolved[index],
                    incomingOrigin,
                    Instant.ofEpochMilli(firstSeen),
                    index,
                    page.answerNow
                )
            } else {
                StoredPosition(
                    sortAt = sortAt,
                    pendingSortAt = null,
                    placement = placement,
                    time = resolved[index],
                    origin = origin
                )
            }
            val newAnnounce = mayAnnounce(
                origin,
                chosen.sortAt,
                announceBefore,
                announceCutoff
            )
            val articleId = existing?.articleId ?: uniqueIdFor(item.url, info.pipelineId)
            val story = buildStory(
                info = info,
                item = item,
                recipe = recipe,
                articleId = articleId,
                existing = existing,
                chosen = chosen,
                nowValue = nowValue,
                announce = (existing?.announce ?: false) || newAnnounce
            )
            val saved = writer.saveStory(story, keys)
            if (newAnnounce && !(existing?.announce ?: false)) announced++
            stories++
            savedRows += SavedInlineStory(saved.rowId, item.url)
            if (origin == StoryOrigin.LATEST && item.inlineBody != null) {
                inlineRows += SavedInlineStory(saved.rowId, item.url)
            }
        }
        return StorySaveStats(stories, rejectedCount, announced)
    }

    private suspend fun saveRejection(
        info: PipelineStoryInfo,
        item: Item,
        reason: String,
        nowMillis: Long
    ) {
        val key = itemKey(item, info.pipelineId) ?: return
        rejected.save(
            RejectedEntity(
                key = key,
                pipelineId = info.pipelineId,
                reason = reason,
                ruleHash = null,
                sortAt = item.time?.at?.toEpochMilli(),
                expiresAt = nowMillis + REJECTION_TTL_MILLIS
            )
        )
    }

    private suspend fun existingRow(
        pipelineId: String,
        keys: List<String>,
        plainId: String,
        scopedId: String
    ): StoredArticleEntity? {
        val owners = keys.mapNotNull { articles.rowIdForKey(it) }
            .distinct()
            .mapNotNull { articles.byRowId(it) }
            .filter { it.pipelineId == pipelineId }
        val keeper = owners.minWithOrNull(
            compareBy<StoredArticleEntity> { it.firstSeenAt }.thenBy { it.rowId }
        )
        if (keeper != null) {
            val merger = xyz.navinda.ceylonnews.data.catalog.StoryMerger(database)
            owners.filter { it.rowId != keeper.rowId }.forEach { other ->
                merger.merge(keepRowId = keeper.rowId, dropRowId = other.rowId)
            }
            return articles.byRowId(keeper.rowId)
        }
        val plain = articles.byId(plainId)?.takeIf { it.pipelineId == pipelineId }
        return plain ?: articles.byId(scopedId)?.takeIf { it.pipelineId == pipelineId }
    }

    private fun buildStory(
        info: PipelineStoryInfo,
        item: Item,
        recipe: Recipe?,
        articleId: String,
        existing: StoredArticleEntity?,
        chosen: StoredPosition,
        nowValue: Long,
        announce: Boolean
    ): StoredArticleEntity {
        val time = chosen.time
        return StoredArticleEntity(
            rowId = existing?.rowId ?: 0,
            articleId = articleId,
            pipelineId = info.pipelineId,
            sourceId = info.sourceId,
            sourceName = info.sourceName,
            language = info.language,
            textLanguage = existing?.textLanguage,
            url = item.url,
            ref = item.ref,
            title = item.title.ifBlank { existing?.title ?: item.titleRaw },
            titleRaw = item.titleRaw,
            excerpt = item.excerpt ?: existing?.excerpt,
            excerptRaw = item.excerptRaw,
            imageUrl = item.image?.url ?: existing?.imageUrl,
            imageReferer = if (item.image != null) {
                imageReferer(item.url, recipe)
            } else {
                existing?.imageReferer
            },
            imageWidth = item.image?.width ?: existing?.imageWidth,
            imageHeight = item.image?.height ?: existing?.imageHeight,
            publishedAt = time.publishedAt?.toEpochMilli(),
            updatedAt = time.updatedAt?.toEpochMilli(),
            timePrecision = time.precision.name.lowercase(),
            timeConfidence = time.confidence,
            timeSource = time.source?.name?.lowercase(),
            timeStatus = time.status.name.lowercase(),
            timeRaw = time.raw,
            timeZone = time.zone,
            sortAt = chosen.sortAt.toEpochMilli(),
            pendingSortAt = chosen.pendingSortAt?.toEpochMilli(),
            placement = chosen.placement.name.lowercase(),
            origin = if (existing?.origin == StoryOrigin.LATEST.name.lowercase()) {
                StoryOrigin.LATEST.name.lowercase()
            } else {
                chosen.origin.name.lowercase()
            },
            announce = announce,
            firstSeenAt = existing?.firstSeenAt ?: nowValue,
            changedAt = existing?.changedAt ?: nowValue,
            wordCount = existing?.wordCount,
            cardDirty = existing?.cardDirty ?: false
        )
    }

    private fun storedPosition(row: StoredArticleEntity): StoredPosition = StoredPosition(
        sortAt = Instant.ofEpochMilli(row.sortAt),
        pendingSortAt = row.pendingSortAt?.let(Instant::ofEpochMilli),
        placement = placementOf(row.placement),
        time = ResolvedTime(
            publishedAt = row.publishedAt?.let(Instant::ofEpochMilli),
            updatedAt = row.updatedAt?.let(Instant::ofEpochMilli),
            precision = precisionOf(row.timePrecision),
            confidence = row.timeConfidence ?: 0,
            source = sourceOf(row.timeSource),
            status = statusOf(row.timeStatus),
            raw = row.timeRaw,
            zone = row.timeZone
        ),
        origin = if (row.origin == StoryOrigin.LATEST.name.lowercase()) {
            StoryOrigin.LATEST
        } else {
            StoryOrigin.HISTORY
        }
    )

    private fun mayAnnounce(
        origin: StoryOrigin,
        sortAt: Instant,
        announceBefore: Long?,
        announceCutoff: Instant?
    ): Boolean {
        if (origin != StoryOrigin.LATEST) return false
        val before = announceBefore ?: return false
        val cutoff = announceCutoff ?: return false
        return sortAt.toEpochMilli() > before && !sortAt.isBefore(cutoff)
    }

    private fun keysOf(item: Item, pipelineId: String): List<String> {
        val values = item.keys.map { StoredKeys.of(it, pipelineId) }.toMutableList()
        if (item.url.isNotBlank()) values += item.url
        return values.distinct()
    }

    private fun itemKey(item: Item, pipelineId: String): String? =
        (item.keys.firstOrNull { it.kind == ArticleKeyKind.URL } ?: item.keys.firstOrNull())
            ?.let { StoredKeys.of(it, pipelineId) }
            ?: item.url.takeIf { it.isNotBlank() }

    /**
     * The stored id of a new story is the SHA digest of its address, as the app has
     * always used. A different pipeline that already holds that id keeps its row, so this
     * pipeline gets a scoped id instead of writing over another publisher's story.
     */
    private suspend fun uniqueIdFor(url: String, pipelineId: String): String {
        val plain = sha256(url)
        val owner = articles.byId(plain) ?: return plain
        return if (owner.pipelineId == pipelineId) plain else sha256("$pipelineId\u0000$url")
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** The address a lead image is fetched with, chosen by the recipe. */
    private fun imageReferer(url: String, recipe: Recipe?): String? =
        when (recipe?.article?.image?.referer ?: ImageReferer.ARTICLE) {
            ImageReferer.ARTICLE -> url
            ImageReferer.SITE -> originOf(url)
            ImageReferer.NONE -> null
        }

    private fun originOf(url: String): String? = runCatching {
        val uri = URI(url)
        val scheme = uri.scheme ?: return@runCatching null
        val host = uri.host ?: return@runCatching null
        val port = if (uri.port == -1) "" else ":${uri.port}"
        "$scheme://$host$port/"
    }.getOrNull()

    private fun placementOf(value: String?): Placement =
        runCatching {
            Placement.valueOf(value.orEmpty().uppercase())
        }.getOrDefault(Placement.ESTIMATED)

    private fun precisionOf(value: String?): TimePrecision =
        runCatching { TimePrecision.valueOf(value.orEmpty().uppercase()) }
            .getOrDefault(TimePrecision.EXACT)

    private fun sourceOf(value: String?): TimeSource? =
        value?.let { runCatching { TimeSource.valueOf(it.uppercase()) }.getOrNull() }

    private fun statusOf(value: String?): TimeStatus =
        runCatching { TimeStatus.valueOf(value.orEmpty().uppercase()) }
            .getOrDefault(TimeStatus.MISSING)
}

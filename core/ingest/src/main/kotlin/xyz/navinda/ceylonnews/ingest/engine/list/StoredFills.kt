package xyz.navinda.ceylonnews.ingest.engine.list

import java.time.Duration
import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.StoredFill

internal const val MAX_PAGE_ATTEMPTS = 3
internal val PAGE_ATTEMPT_SPACING: Duration = Duration.ofDays(7)

internal data class AttemptState(val attempts: Int = 0, val lastAttemptAt: Instant? = null) {
    fun canOpen(now: Instant?): Boolean {
        if (attempts >= MAX_PAGE_ATTEMPTS) return false
        val last = lastAttemptAt ?: return true
        val current = now ?: return true
        if (last.isAfter(current)) return true
        return !current.isBefore(last.plus(PAGE_ATTEMPT_SPACING))
    }
}

internal fun lookupKeys(item: Item): List<ArticleKey> {
    val keys = item.keys.toMutableList()
    if (item.url.isNotBlank()) {
        val address = ArticleKey(item.url)
        if (address !in keys) keys += address
    }
    return keys.distinct()
}

internal fun StoredFill.hasFields(): Boolean =
    !title.isNullOrBlank() || !titleRaw.isNullOrBlank() || time != null || image != null

internal fun applyStored(
    items: List<Item>,
    storedByKey: Map<ArticleKey, List<StoredFill>>
): List<Item> = items.map { item ->
    if (item.rejected != null) return@map item
    val source = lookupKeys(item).firstNotNullOfOrNull { key ->
        storedByKey[key]?.firstOrNull { it.hasFields() }
    } ?: return@map item
    val storedTitle = source.title?.takeIf { it.isNotBlank() }
        ?: source.titleRaw?.takeIf { it.isNotBlank() }
    val title = if (item.title.isBlank() && storedTitle != null) storedTitle else item.title
    val titleRaw = if (item.title.isBlank() && storedTitle != null) {
        source.titleRaw?.takeIf { it.isNotBlank() } ?: storedTitle
    } else {
        item.titleRaw
    }
    item.copy(
        title = title,
        titleRaw = titleRaw,
        time = item.time ?: source.time,
        image = item.image ?: source.image
    )
}

internal fun attemptState(
    item: Item,
    storedByKey: Map<ArticleKey, List<StoredFill>>
): AttemptState {
    if (item.rejected != null) return AttemptState()
    val entries = lookupKeys(item).flatMap { key ->
        storedByKey[key].orEmpty()
    }
    if (entries.isEmpty()) return AttemptState()
    return AttemptState(
        attempts = entries.maxOf { it.attempts },
        lastAttemptAt = entries.mapNotNull { it.lastAttemptAt }.maxOrNull()
    )
}

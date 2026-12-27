package xyz.navinda.ceylonnews.ingest.engine

import java.time.Duration
import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.list.RawStory

/** How long the unused part of a sitemap is kept before it is downloaded again. */
val SITEMAP_REMAINDER_TTL: Duration = Duration.ofHours(24)

/**
 * The part of a sitemap that is not read yet: the listed children still to open, the
 * segment being read, and only its stories that are still unread. The parsed stories
 * are kept instead of the raw file so a large answer costs one download and one parse,
 * without holding both forms in memory.
 */
data class SitemapRemainder(
    val answerNow: Instant,
    val storedAt: Instant,
    /** Listed children not started yet, newest first. */
    val segments: List<String> = emptyList(),
    /** The child being read now, or null while the next child is still to be chosen. */
    val segment: String? = null,
    /** The stories of [segment] that are still unread, in time order. */
    val stories: List<RawStory>? = null,
    /** Where `stories.first()` sits in the whole segment. */
    val offset: Int = 0,
    val finalUrl: String = "",
    /** The number of stories in the segment that are already seen. */
    val consumed: Int = 0,
    /** Number of times a story has been deferred after a fill attempt. */
    val deferredAttempts: Map<String, Int> = emptyMap(),
    /** The highest listed child and the numbers probing starts from. */
    val probeBase: String? = null,
    val probeStart: Int? = null,
    val probeFrom: Int? = null,
    val probeStep: Int = 1
)

/**
 * The key one list's sitemap remainder is stored under. The readers and the cleanup use
 * this one function so a removed list always names the entry that was written.
 */
fun sitemapRemainderKey(sourceId: String, listId: String): String = "$sourceId::$listId"

/**
 * Temporary storage for sitemap remainders, one entry per pipeline and list. A record
 * older than [SITEMAP_REMAINDER_TTL] is ignored, and cleanup, reset or a changed recipe
 * can remove it by key.
 */
interface SitemapRemainderStore {
    fun read(key: String, now: Instant): SitemapRemainder?

    fun write(key: String, value: SitemapRemainder)

    fun remove(key: String)
}

/** Keeps sitemap remainders in memory, dropping the oldest entries beyond its cap. */
class MemorySitemapRemainderStore : SitemapRemainderStore {
    private val lock = Any()
    private val entries = object : LinkedHashMap<String, SitemapRemainder>() {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, SitemapRemainder>?
        ): Boolean = size > MAX_ENTRIES
    }

    override fun read(key: String, now: Instant): SitemapRemainder? = synchronized(lock) {
        val value = entries[key] ?: return null
        if (now.isAfter(value.storedAt.plus(SITEMAP_REMAINDER_TTL))) {
            entries.remove(key)
            null
        } else {
            value
        }
    }

    override fun write(key: String, value: SitemapRemainder) = synchronized(lock) {
        entries[key] = value
    }

    override fun remove(key: String) {
        synchronized(lock) { entries.remove(key) }
    }

    private companion object {
        const val MAX_ENTRIES = 16
    }
}

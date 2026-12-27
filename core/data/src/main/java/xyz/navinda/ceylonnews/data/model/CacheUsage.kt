package xyz.navinda.ceylonnews.data.model

/** What the app keeps on the phone, split into what clearing the cache can free. */
data class CacheUsage(
    val articleBytes: Long,
    val httpBytes: Long,
    val imageBytes: Long,
    val savedImageBytes: Long
) {
    val totalBytes: Long
        get() = articleBytes + httpBytes + imageBytes + savedImageBytes

    /** The bytes the clear action can actually reclaim. */
    val reclaimableBytes: Long
        get() = articleBytes + httpBytes + imageBytes
}

package xyz.navinda.ceylonnews.data.feed

/** The session order a stored story is read in, for related and next story lookup. */
data class FeedOrder(
    val language: String,
    val pipelines: List<String>,
    val allPipelines: Int,
    val snapshotRow: Long,
    val held: List<Long>,
    val horizon: Long,
    val hideRead: Int,
    val readBefore: Long
)

/** Looks up the open feed order for a screen's feed identifier. */
interface FeedOrderLookup {
    suspend fun orderFor(feedId: String): FeedOrder?
}

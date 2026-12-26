package xyz.navinda.ceylonnews.data.alerts

import xyz.navinda.ceylonnews.data.store.NewsDatabase

/** One story a notification can name, taken from the stories a refresh announced. */
data class AlertStory(
    val articleId: String,
    val title: String,
    val sourceName: String,
    val pipelineId: String,
    val sortAt: Long
)

/**
 * A batch waiting to be posted and the marks that stop it from being offered again.
 * The marks are the newest story each pipeline contributed.
 */
data class AlertBatch(
    val stories: List<AlertStory> = emptyList(),
    val count: Int = 0,
    val marks: Map<String, Long> = emptyMap()
) {
    val isEmpty: Boolean get() = stories.isEmpty() || count == 0
}

/** Reads and claims the stories a notification may carry. */
interface StoryAlerts {
    /**
     * The newest stories still unannounced and no older than [cutoff]. [limit] caps only
     * the stories the notification can show; the count and the per-pipeline marks cover
     * every candidate, so the claim takes exactly what was counted.
     */
    suspend fun pending(
        language: String,
        sourceIds: List<String>?,
        cutoff: Long,
        limit: Int
    ): AlertBatch

    /** Takes [batch] out of the unannounced set in one write, before anything is posted. */
    suspend fun claim(batch: AlertBatch)

    companion object {
        val None: StoryAlerts = object : StoryAlerts {
            override suspend fun pending(
                language: String,
                sourceIds: List<String>?,
                cutoff: Long,
                limit: Int
            ): AlertBatch = AlertBatch()

            override suspend fun claim(batch: AlertBatch) = Unit
        }
    }
}

/** The stored stories that carry `announce = 1` and are newer than `announced_to`. */
class DatabaseStoryAlerts(private val database: NewsDatabase) : StoryAlerts {
    private val alerts = database.alertDao()

    override suspend fun pending(
        language: String,
        sourceIds: List<String>?,
        cutoff: Long,
        limit: Int
    ): AlertBatch {
        val allSources = if (sourceIds.isNullOrEmpty()) 1 else 0
        val selected = sourceIds.orEmpty().ifEmpty { listOf("") }
        val rows = alerts.candidates(language, selected, allSources, cutoff)
        if (rows.isEmpty()) return AlertBatch()
        val stories = rows.take(limit.coerceAtLeast(0)).map { row ->
            AlertStory(
                articleId = row.articleId,
                title = row.title,
                sourceName = row.sourceName,
                pipelineId = row.pipelineId,
                sortAt = row.sortAt
            )
        }
        val marks = rows.groupBy { it.pipelineId }
            .mapValues { (_, pipelineRows) -> pipelineRows.maxOf { it.sortAt } }
        return AlertBatch(stories = stories, count = rows.size, marks = marks)
    }

    override suspend fun claim(batch: AlertBatch) {
        if (batch.marks.isEmpty()) return
        alerts.claim(batch.marks)
    }
}

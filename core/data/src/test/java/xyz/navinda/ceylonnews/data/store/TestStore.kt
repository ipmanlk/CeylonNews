package xyz.navinda.ceylonnews.data.store

import androidx.room3.Room
import androidx.room3.useReaderConnection
import androidx.room3.withWriteTransaction
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import java.io.File

internal fun openTestDatabase(file: File): NewsDatabase {
    file.parentFile?.mkdirs()
    return Room.databaseBuilder(
        ApplicationProvider.getApplicationContext(),
        NewsDatabase::class.java,
        file.absolutePath
    ).setDriver(BundledSQLiteDriver()).build()
}

internal fun deleteTestDatabase(file: File) {
    listOf(file, File("${file.path}-wal"), File("${file.path}-shm")).forEach { it.delete() }
}

internal fun testArticle(
    articleId: String,
    pipelineId: String = "pipe/en",
    language: String = "en",
    title: String = "Headline $articleId",
    excerpt: String = "Excerpt $articleId",
    sortAt: Long = 1_700_000_000_000L,
    firstSeenAt: Long = sortAt,
    sourceId: String = "source",
    announce: Boolean = false
): StoredArticleEntity = StoredArticleEntity(
    articleId = articleId,
    pipelineId = pipelineId,
    sourceId = sourceId,
    sourceName = "Publisher",
    language = language,
    url = "https://publisher.example/$articleId",
    title = title,
    excerpt = excerpt,
    sortAt = sortAt,
    firstSeenAt = firstSeenAt,
    announce = announce
)

/** Explains how SQLite plans to run a query, with all bind parameters written inline. */
internal suspend fun NewsDatabase.queryPlan(sql: String): List<String> =
    useReaderConnection { connection ->
        connection.usePrepared("EXPLAIN QUERY PLAN $sql") { statement ->
            buildList {
                while (statement.step()) add(statement.getText(3))
            }
        }
    }

internal fun literalFeed(
    sql: String,
    allPipelines: Int,
    pipelines: List<String> = emptyList(),
    held: List<Long> = emptyList(),
    hideRead: Int = 0,
    articleId: String = "story"
): String = sql
    .replace(":language", "'en'")
    .replace(":allPipelines", allPipelines.toString())
    .replace(":pipelines", pipelines.joinToString(",") { "'$it'" })
    .replace(":snapshotRow", Long.MAX_VALUE.toString())
    .replace(":held", held.joinToString(","))
    .replace(":horizon", "0")
    .replace(":hideRead", hideRead.toString())
    .replace(":readBefore", "0")
    .replace(":articleId", "'$articleId'")

internal fun literalFeedSql(allPipelines: Int, pipelines: List<String> = emptyList()): String =
    literalFeed(FeedSql.FEED, allPipelines, pipelines)

/** Fills the store with stories spread across pipelines and the three languages. */
internal suspend fun seedStories(
    database: NewsDatabase,
    total: Int,
    pipelines: Int = 24
) {
    val languages = listOf("en", "si", "ta")
    val base = 1_700_000_000_000L
    database.withWriteTransaction {
        for (index in 0 until total) {
            val language = languages[index % languages.size]
            val pipelineId = "pipe-${index % pipelines}/$language"
            database.articleDao().insert(
                StoredArticleEntity(
                    articleId = "story-$index",
                    pipelineId = pipelineId,
                    sourceId = "source-${index % pipelines}",
                    sourceName = "Publisher ${index % pipelines}",
                    language = language,
                    url = "https://publisher.example/story-$index",
                    title = "Headline $index about the economy and public services",
                    excerpt = "Excerpt $index with enough words to fill a feed card",
                    sortAt = base - index * 1_000L,
                    firstSeenAt = base - index * 1_000L
                )
            )
        }
    }
}

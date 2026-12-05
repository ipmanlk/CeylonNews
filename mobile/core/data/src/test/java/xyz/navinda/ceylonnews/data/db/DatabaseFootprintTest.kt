package xyz.navinda.ceylonnews.data.db

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

/**
 * Measures the retained catalogue (300 summaries for each of 28 pipelines and
 * 300 bodies) against the 20 MB cloud-backup ceiling.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class DatabaseFootprintTest {
    private val file = File("build/tmp/footprint/ceylonnews.db")
    private lateinit var database: CnDatabase

    @Before
    fun setUp() {
        listOf(file, File("${file.path}-wal"), File("${file.path}-shm")).forEach { it.delete() }
        file.parentFile?.mkdirs()
        database = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java,
            file.absolutePath
        ).setDriver(BundledSQLiteDriver()).build()
    }

    @After
    fun tearDown() {
        database.close()
        listOf(file, File("${file.path}-wal"), File("${file.path}-shm")).forEach { it.delete() }
    }

    @Test
    fun `the retained archive fits the backup budget`() = runTest {
        val dao = database.articleDao()
        var position = 0
        repeat(SOURCES) { source ->
            val rows = (0 until PER_SOURCE).map { index ->
                position++
                summary(
                    id = "a$position",
                    sourceId = "source-$source",
                    sortAt = 1_700_000_000_000L - position * 60_000L
                )
            }
            dao.upsertAll(rows)
        }
        val bodies = (0 until BODIES).map { index ->
            ArticleContentEntity(
                articleId = "a${index + 1}",
                blocksVersion = 1,
                blocksJson = "",
                contentText = BODY_TEXT.repeat(40),
                fetchedAt = 1_700_000_000_000L,
                blocksGzip = BODY_TEXT.repeat(10).toByteArray(),
                bodyBytes = 4_000,
                extractor = "readability",
                contentHash = "hash-$index"
            )
        }
        bodies.forEach { database.articleContentDao().upsert(it) }

        val bytes = databaseBytes()

        assertTrue(
            "database footprint was $bytes bytes, expected <= $LIMIT_BYTES",
            bytes <= LIMIT_BYTES
        )
    }

    private fun databaseBytes(): Long =
        listOf(file, File("${file.path}-wal"), File("${file.path}-shm"))
            .sumOf { if (it.isFile) it.length() else 0L }

    private fun summary(id: String, sourceId: String, sortAt: Long) = ArticleEntity(
        id = id,
        sourceId = sourceId,
        sourceName = "Publisher",
        title = "A representative Sri Lankan headline about the economy and public services",
        url = "https://publisher.example/news/$id-a-representative-slug-for-the-article",
        language = "en",
        ingestedAt = sortAt,
        excerpt = "A representative excerpt of around two hundred characters that stands in for " +
            "the summary shown on a feed card, including enough words to fill two lines of text.",
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = sortAt,
        sortAt = sortAt,
        discoveredVia = "archive"
    )

    private companion object {
        const val SOURCES = 28
        const val PER_SOURCE = 300
        const val BODIES = 300
        const val LIMIT_BYTES = 20L * 1024 * 1024
        const val BODY_TEXT =
            "Paragraph text representative of a Tamil or Sinhala article body with punctuation. "
    }
}

package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock

/** Measures the database after cleanup at the normal story budget and a full one. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoreSizeTest {
    private val base = 1_700_000_000_000L
    private val directory = File("build/tmp/store/size")
    private val languages = listOf("en", "si", "ta")

    @Before
    fun setUp() {
        directory.deleteRecursively()
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun `twenty four pipelines stay within the limit`() =
        runTest(timeout = 15.minutes) {
            val normal = measure(400)
            val full = measure(1_500)

            println(
                "store size, 24 pipelines x 400 stories: ${normal.bytes} bytes, " +
                    "${normal.stories} stories, aggressive=${normal.aggressive}"
            )
            println(
                "store size, 24 pipelines x 1500 stories: ${full.bytes} bytes, " +
                    "${full.stories} stories, aggressive=${full.aggressive}"
            )
            assertEquals(PIPELINES * 400, normal.stories)
            assertEquals(PIPELINES * 400, full.stories)
            assertTrue(normal.bytes <= TARGET_BYTES)
            assertTrue(full.bytes <= LIMIT_BYTES)
            assertTrue(full.beforeBytes > LIMIT_BYTES)
            assertFalse(full.aggressive)
        }

    private suspend fun measure(perPipeline: Int): SizeResult {
        val file = File(directory, "size-$perPipeline.db")
        deleteTestDatabase(file)
        val database = openTestDatabase(file)
        seed(database, perPipeline)
        val before = file.length() + File("${file.path}-wal").length()
        val report = StoreCleanup(
            database = database,
            screens = OpenScreens.None,
            storage = StorageSpace { Long.MAX_VALUE },
            clock = Clock { base },
            listedPipelines = { database.pipelineDao().all().map { it.id }.toSet() },
            orderSlack = { java.time.Duration.ZERO }
        ).run()
        val stories = database.articleDao().count()
        val bodies = database.tableCount("article_bodies")
        println(
            "before cleanup, 24 pipelines x $perPipeline stories: $before bytes, " +
                "after: stories=$stories bodies=$bodies"
        )
        database.close()
        val bytes = file.length() + File("${file.path}-wal").length()
        deleteTestDatabase(file)
        return SizeResult(bytes, stories, before, report.aggressive)
    }

    private data class SizeResult(
        val bytes: Long,
        val stories: Int,
        val beforeBytes: Long,
        val aggressive: Boolean
    )

    private suspend fun seed(database: NewsDatabase, perPipeline: Int) {
        val pipelines = (0 until PIPELINES).map { index ->
            PipelineEntity(
                id = "pipe-$index/${languages[index % languages.size]}",
                sourceId = "source-$index",
                language = languages[index % languages.size]
            )
        }
        database.withWriteTransaction {
            pipelines.forEach { database.pipelineDao().insert(it) }
            for ((pipelineIndex, pipeline) in pipelines.withIndex()) {
                val language = pipeline.language ?: "en"
                for (index in 0 until perPipeline) {
                    val article = testArticle(
                        articleId = "${pipeline.id}-$index",
                        pipelineId = pipeline.id,
                        language = language,
                        title = "$language headline $index: Sri Lanka today reports on the " +
                            "economy, public services and the week ahead",
                        excerpt = "A summary of the report, with the figures and the people " +
                            "who will be affected by the decision",
                        sortAt = base - index * 1_000L,
                        firstSeenAt = base - index * 1_000L,
                        sourceId = pipeline.sourceId ?: "source"
                    )
                    val row = database.articleDao().insert(article)
                    database.articleDao().insertKey(ArticleKeyEntity(article.url, row))
                    val hasBody = index < BODY_PER_PIPELINE
                    val text = if (hasBody) body(language) else ""
                    database.articleSearchDao().insertRow(
                        row,
                        article.title,
                        article.excerpt.orEmpty(),
                        text
                    )
                    if (hasBody) {
                        database.articleContentDao().saveBody(
                            ArticleBodyEntity(
                                articleRow = row,
                                text = text,
                                fetchedAt = base,
                                bytes = text.length.toLong()
                            )
                        )
                    }
                }
            }
        }
    }

    private fun body(language: String): String {
        val sentence = when (language) {
            "si" -> "ශ්‍රී ලංකාවේ ආර්ථිකය, රජයේ සේවාවන් සහ මහජන ජීවිතය පිළිබඳ වාර්තාවක්. "
            "ta" -> "இலங்கையின் பொருளாதாரம், அரச சேவைகள் மற்றும் மக்கள் வாழ்க்கை பற்றிய செய்தி. "
            else -> "A report on the economy, public services and daily life in Sri Lanka. "
        }
        return sentence.repeat((BODY_CHARS / sentence.length) + 1).take(BODY_CHARS)
    }

    private companion object {
        const val PIPELINES = 24
        const val BODY_PER_PIPELINE = 38
        const val BODY_CHARS = 3_000
        const val TARGET_BYTES = 20L * 1024 * 1024
        const val LIMIT_BYTES = 30L * 1024 * 1024
    }
}

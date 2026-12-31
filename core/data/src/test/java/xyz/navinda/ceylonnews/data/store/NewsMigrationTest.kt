package xyz.navinda.ceylonnews.data.store

import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The new store's migrations against its exported schemas. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class NewsMigrationTest {
    private val databaseFile = File("build/tmp/news-migration/NewsDatabase.db")

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        databaseFile,
        BundledSQLiteDriver(),
        NewsDatabase::class
    )

    @Before
    fun removePreviousDatabase() {
        listOf(databaseFile, File("${databaseFile.path}-wal"), File("${databaseFile.path}-shm"))
            .forEach { it.delete() }
    }

    @Test
    fun `migrating to version 2 adds fill attempts and keeps stories`() = runTest {
        helper.createDatabase(1).apply {
            prepare(
                "INSERT INTO articles " +
                    "(id, pipeline_id, source_id, source_name, language, url, title, " +
                    "sort_at, announce, first_seen_at) " +
                    "VALUES ('story-1', 'pipe/en', 'source', 'Publisher', 'en', " +
                    "'https://ada.example/1', 'Headline', 1000, 0, 1000)"
            ).use { it.step() }
        }.close()

        helper.runMigrationsAndValidate(2, NEWS_MIGRATIONS.toList()).use { connection ->
            connection.prepare("SELECT id, title FROM articles WHERE id = 'story-1'")
                .use { statement ->
                    assertTrue(statement.step())
                    assertEquals("story-1", statement.getText(0))
                    assertEquals("Headline", statement.getText(1))
                }
            connection.prepare(
                "INSERT INTO fill_attempts (pipeline_id, key, attempts, last_attempt_at) " +
                    "VALUES ('pipe/en', 'https://ada.example/1', 2, 2000)"
            ).use { it.step() }
            connection.prepare(
                "SELECT pipeline_id, key, attempts, last_attempt_at FROM fill_attempts"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("pipe/en", statement.getText(0))
                assertEquals("https://ada.example/1", statement.getText(1))
                assertEquals(2, statement.getLong(2))
                assertEquals(2000, statement.getLong(3))
            }
            connection.prepare(
                "INSERT INTO article_raw (article_row, file, failed_hash) " +
                    "VALUES (1, 'raw-1.gz', 'article-old')"
            ).use { it.step() }
            connection.prepare(
                "SELECT failed_hash FROM article_raw WHERE article_row = 1"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("article-old", statement.getText(0))
            }
        }
    }
}

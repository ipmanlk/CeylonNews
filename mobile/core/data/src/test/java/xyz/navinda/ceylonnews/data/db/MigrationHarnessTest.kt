package xyz.navinda.ceylonnews.data.db

import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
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

/**
 * Exercises the Room migrations. Each case seeds the previous schema, runs the
 * migration, and validates the result while the seeded row survives.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class MigrationHarnessTest {
    private val databaseFile = File("build/tmp/migration-harness/CnDatabase.db")

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        databaseFile,
        AndroidSQLiteDriver(),
        CnDatabase::class
    )

    @Before
    fun removePreviousDatabase() {
        listOf(databaseFile, File("${databaseFile.path}-wal"), File("${databaseFile.path}-shm"))
            .forEach { it.delete() }
    }

    @Test
    fun `migrating to version 4 keeps history rows without progress`() = runTest {
        helper.createDatabase(3).apply {
            prepare(
                "INSERT INTO read_history (article_id, read_at) " +
                    "VALUES ('read-1', 1000)"
            ).use { it.step() }
        }.close()

        helper.runMigrationsAndValidate(4, listOf(MIGRATION_3_4)).use { connection ->
            connection.prepare(
                "SELECT article_id, read_at, scroll FROM read_history"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("read-1", statement.getText(0))
                assertEquals(1_000, statement.getLong(1))
                assertTrue(statement.isNull(2))
            }
        }
    }

    @Test
    fun `migrating to version 5 adds a nullable article word count`() = runTest {
        helper.createDatabase(4).apply {
            prepare(
                "INSERT INTO articles " +
                    "(id, source_id, source_name, title, url, language, ingested_at, " +
                    "excerpt, image_url, image_width, image_height, fetched_at, " +
                    "content_fetched_at) " +
                    "VALUES ('article-1', 'source', 'Source', 'Title', " +
                    "'https://example.test/1', 'en', 1000, NULL, NULL, NULL, NULL, 1000, NULL)"
            ).use { it.step() }
        }.close()

        helper.runMigrationsAndValidate(5, listOf(MIGRATION_4_5)).use { connection ->
            connection.prepare("SELECT id, word_count FROM articles").use { statement ->
                assertTrue(statement.step())
                assertEquals("article-1", statement.getText(0))
                assertTrue(statement.isNull(1))
            }
        }
    }

    @Test
    fun `migrating to version 2 keeps search rows with an empty snippet`() = runTest {
        helper.createDatabase(1).use { connection ->
            connection.prepare(
                "INSERT INTO search_results (list_key, article_id, position) " +
                    "VALUES ('cricket', 'article-1', 0)"
            ).use { it.step() }
        }

        helper.runMigrationsAndValidate(2, listOf(MIGRATION_1_2)).use { connection ->
            connection.prepare(
                "SELECT article_id, position, snippet FROM search_results"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("article-1", statement.getText(0))
                assertEquals(0, statement.getLong(1))
                assertTrue(statement.isNull(2))
            }
        }
    }

    @Test
    fun `migrating to version 3 keeps saved rows unfiled with folders working`() = runTest {
        helper.createDatabase(2).apply {
            prepare(
                "INSERT INTO saved_articles " +
                    "(article_id, saved_at, title, source_name, image_url, ingested_at) " +
                    "VALUES ('saved-1', 1000, 'Title', 'Source', NULL, 500)"
            ).use { it.step() }
        }.close()

        helper.runMigrationsAndValidate(3, listOf(MIGRATION_2_3)).use { connection ->
            connection.prepare(
                "SELECT article_id, title, folder_id FROM saved_articles"
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals("saved-1", statement.getText(0))
                assertEquals("Title", statement.getText(1))
                assertTrue(statement.isNull(2))
            }
            connection.prepare(
                "INSERT INTO folders (folder_id, name, created_at) VALUES ('f1', 'Tech', 1)"
            ).use { it.step() }
            connection.prepare("SELECT name FROM folders").use { statement ->
                assertTrue(statement.step())
                assertEquals("Tech", statement.getText(0))
            }
        }
    }
}

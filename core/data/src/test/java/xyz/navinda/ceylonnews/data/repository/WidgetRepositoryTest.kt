package xyz.navinda.ceylonnews.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.settings.SettingsRepository

/** The widget read model follows the stored language on every reload. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class WidgetRepositoryTest {
    private lateinit var database: CnDatabase
    private lateinit var settingsFile: File
    private lateinit var settings: SettingsRepository
    private lateinit var repository: WidgetRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        settingsFile = File.createTempFile("cn-widget-settings", ".preferences_pb")
        settingsFile.delete()
        settings = SettingsRepository(
            PreferenceDataStoreFactory.create(produceFile = { settingsFile })
        )
        repository = WidgetRepository(database, settings)
    }

    @After
    fun tearDown() {
        database.close()
        settingsFile.delete()
    }

    @Test
    fun `latest uses the selected language after a switch`() = runTest {
        database.articleDao().upsertAll(
            listOf(
                article(id = "en", ingestedAt = 1_000, language = "en"),
                article(id = "si", ingestedAt = 2_000, language = "si")
            )
        )

        settings.setLanguage("si")
        assertEquals(listOf("si"), repository.latest(4).map { it.id })

        settings.setLanguage("en")
        assertEquals(listOf("en"), repository.latest(4).map { it.id })
    }

    @Test
    fun `latest falls back to english before a language is chosen`() = runTest {
        database.articleDao().upsertAll(
            listOf(
                article(id = "en", ingestedAt = 1_000, language = "en"),
                article(id = "si", ingestedAt = 2_000, language = "si")
            )
        )

        assertEquals(listOf("en"), repository.latest(4).map { it.id })
    }

    private fun article(id: String, ingestedAt: Long, language: String) = ArticleEntity(
        id = id,
        sourceId = "source",
        sourceName = "Source",
        title = "Title $id",
        url = "https://example.test/$id",
        language = language,
        ingestedAt = ingestedAt,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = ingestedAt,
        contentFetchedAt = null,
        wordCount = null,
        discoveredVia = "feed",
        publishedAt = null
    )
}

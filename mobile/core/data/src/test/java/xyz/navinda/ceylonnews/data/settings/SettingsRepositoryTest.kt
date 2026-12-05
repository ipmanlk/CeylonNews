package xyz.navinda.ceylonnews.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import xyz.navinda.ceylonnews.data.log.CnLogger
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.model.ThemeChoice

class SettingsRepositoryTest {
    private lateinit var file: File
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        file = File.createTempFile("cn-settings", ".preferences_pb")
        file.delete()
        dataStore = PreferenceDataStoreFactory.create(produceFile = { file })
        repository = SettingsRepository(dataStore)
    }

    @After
    fun tearDown() {
        file.delete()
    }

    @Test
    fun `an empty store uses the web app's defaults`() = runTest {
        val settings = repository.current()

        assertEquals(ThemeChoice.System, settings.theme)
        assertNull(settings.language)
        assertFalse(settings.customFont)
        assertEquals(ArticleFontSize.Medium, settings.articleFontSize)
        assertFalse(settings.firstRunCompleted)
        assertTrue(settings.recentSearches.isEmpty())
    }

    @Test
    fun `a language choice leaves the script font off`() = runTest {
        repository.setLanguage("si")

        val settings = repository.current()
        assertEquals("si", settings.language)
        assertFalse(settings.customFont)
    }

    @Test
    fun `a font choice survives a later language change`() = runTest {
        repository.setCustomFont(true)
        repository.setLanguage("en")

        assertEquals(true, repository.current().customFont)
    }

    @Test
    fun `hiding read stories persists across reads`() = runTest {
        assertFalse(repository.current().hideRead)

        repository.setHideRead(true)

        assertTrue(repository.current().hideRead)
    }

    @Test
    fun `the article font size persists`() = runTest {
        assertEquals(ArticleFontSize.Medium, repository.current().articleFontSize)

        repository.setArticleFontSize(ArticleFontSize.Large)

        assertEquals(ArticleFontSize.Large, repository.current().articleFontSize)
    }

    @Test
    fun `the saved sort persists with newest first by default`() = runTest {
        assertEquals(SavedSort.NewestSaved, repository.current().savedSort)

        repository.setSavedSort(SavedSort.OldestSaved)

        assertEquals(SavedSort.OldestSaved, repository.current().savedSort)
    }

    @Test
    fun `the feed density persists as comfortable by default`() = runTest {
        assertEquals(FeedDensity.Comfortable, repository.current().feedDensity)

        repository.setFeedDensity(FeedDensity.Compact)

        assertEquals(FeedDensity.Compact, repository.current().feedDensity)
    }

    @Test
    fun `refresh interval and mobile data preference persist`() = runTest {
        assertEquals(60, repository.current().refreshIntervalMinutes)
        assertTrue(repository.current().allowMobileData)

        repository.setRefreshIntervalMinutes(120)
        repository.setAllowMobileData(false)

        assertEquals(120, repository.current().refreshIntervalMinutes)
        assertFalse(repository.current().allowMobileData)
    }

    @Test
    fun `unsupported refresh intervals are rejected`() = runTest {
        assertTrue(runCatching { repository.setRefreshIntervalMinutes(10) }.isFailure)
        assertEquals(60, repository.current().refreshIntervalMinutes)
    }

    @Test
    fun `recent searches dedupe, cap and drop short queries`() = runTest {
        repository.addRecentSearch("ab")
        repository.addRecentSearch("cricket")
        repository.addRecentSearch("CRICKET")
        repository.addRecentSearch("news")
        repository.addRecentSearch("world")
        repository.addRecentSearch("sport")
        repository.addRecentSearch("business")

        val searches = repository.current().recentSearches
        assertEquals(listOf("business", "sport", "world", "news", "CRICKET"), searches)
    }

    @Test
    fun `a recent search can be removed by name regardless of case`() = runTest {
        repository.addRecentSearch("cricket")
        repository.addRecentSearch("news")

        repository.removeRecentSearch("CRICKET")

        assertEquals(listOf("news"), repository.current().recentSearches)
    }

    @Test
    fun `clear recent searches empties the list`() = runTest {
        repository.addRecentSearch("cricket")
        repository.addRecentSearch("news")

        repository.clearRecentSearches()

        assertTrue(repository.current().recentSearches.isEmpty())
    }

    @Test
    fun `source ids are kept per language`() = runTest {
        repository.setSelectedSourceIds("en", listOf("a", "b"))
        repository.setSelectedSourceIds("si", listOf("c"))

        val settings = repository.current()
        assertEquals(listOf("a", "b"), settings.sourcesFor("en"))
        assertEquals(listOf("c"), settings.sourcesFor("si"))
    }

    @Test
    fun `reset clears everything`() = runTest {
        repository.setLanguage("ta")
        repository.setFirstRunCompleted(true)

        repository.reset()

        val settings = repository.current()
        assertNull(settings.language)
        assertFalse(settings.firstRunCompleted)
    }

    @Test
    fun `a malformed stored list is ignored and logged`() = runTest {
        val warnings = mutableListOf<String>()
        val logged = SettingsRepository(dataStore, CnLogger { message, _ -> warnings += message })
        dataStore.edit { it[stringPreferencesKey("recent_searches")] = "not json" }

        assertTrue(logged.current().recentSearches.isEmpty())
        assertEquals(1, warnings.size)
    }
}

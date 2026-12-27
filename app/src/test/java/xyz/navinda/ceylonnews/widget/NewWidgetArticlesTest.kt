package xyz.navinda.ceylonnews.widget

import android.app.Application
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.ESTIMATED_PLACEMENT
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.nav.DeepLink
import xyz.navinda.ceylonnews.nav.parseDeepLink

/** The new store read the widget uses: estimated positions are skipped and fields map. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class NewWidgetArticlesTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val base = 1_700_000_000_000L
    private lateinit var database: NewsDatabase
    private lateinit var settingsFile: File
    private lateinit var settings: SettingsRepository
    private lateinit var articles: NewWidgetArticles

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, NewsDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .build()
        settingsFile = File.createTempFile("cn-widget", ".preferences_pb").apply { delete() }
        settings = SettingsRepository(
            PreferenceDataStoreFactory.create(produceFile = { settingsFile })
        )
        articles = NewWidgetArticles(database, settings)
    }

    @After
    fun tearDown() {
        database.close()
        settingsFile.delete()
    }

    @Test
    fun `estimated positions and older stories stay out`() = runTest {
        database.articleDao().insert(article("new", sortAt = base + 3))
        database.articleDao().insert(article("older", sortAt = base + 1))
        database.articleDao().insert(
            article("estimated", sortAt = base + 5).copy(placement = ESTIMATED_PLACEMENT)
        )

        val latest = articles.latest(4)

        assertEquals(listOf("new", "older"), latest.map { it.id })
        assertTrue(latest.none { it.id == "estimated" })
    }

    @Test
    fun `the limit keeps only the newest stories`() = runTest {
        database.articleDao().insert(article("older", sortAt = base + 1))
        database.articleDao().insert(article("newest", sortAt = base + 2))

        val latest = articles.latest(1)

        assertEquals(listOf("newest"), latest.map { it.id })
    }

    @Test
    fun `a story maps its time and link fields for the widget`() = runTest {
        database.articleDao().insert(
            article("updated", sortAt = base + 2, status = "updated")
        )
        database.articleDao().insert(
            article("rough", sortAt = base + 1, status = "low_confidence")
        )

        val latest = articles.latest(4).associateBy { it.id }

        val updated = checkNotNull(latest["updated"])
        assertEquals("updated", updated.timeKind)
        assertEquals("updated", updated.timeStatus)
        assertEquals(base + 2, updated.publishedAt)
        assertEquals(base + 2, updated.updatedAt)
        assertEquals(base + 2, updated.ingestedAt)

        val rough = checkNotNull(latest["rough"])
        assertEquals("added", rough.timeKind)
        assertEquals("lowconfidence", rough.timeStatus)
        assertEquals("Publisher", rough.sourceName)
        assertEquals("https://example.test/rough", rough.url)
        assertEquals("minute", rough.timePrecision)
        assertEquals("Asia/Colombo", rough.publishedZone)
        assertEquals(90, rough.timeConfidence)
        assertEquals(
            DeepLink.Article("rough"),
            parseDeepLink(Uri.parse("ceylonnews://article/rough"))
        )
    }

    @Test
    fun `every stored time status maps to what the widget time label expects`() {
        val expected = mapOf(
            "exact" to "exact",
            "updated" to "updated",
            "date_only" to "dateonly",
            "scheduled" to "scheduled",
            "low_confidence" to "lowconfidence",
            "missing" to "missing",
            "skipped" to "missing",
            null to "missing"
        )

        expected.forEach { (stored, mapped) ->
            assertEquals(mapped, widgetTimeStatus(stored))
        }
    }

    @Test
    fun `an empty store has no rows`() = runTest {
        assertTrue(articles.latest(4).isEmpty())
    }

    @Test
    fun `the widget follows the stored language after a switch`() = runTest {
        database.articleDao().insert(article("en", sortAt = base + 1))
        database.articleDao().insert(article("si", sortAt = base + 2, language = "si"))

        settings.setLanguage("si")
        assertEquals(listOf("si"), articles.latest(4).map { it.id })

        settings.setLanguage("en")
        assertEquals(listOf("en"), articles.latest(4).map { it.id })
    }

    @Test
    fun `the widget falls back to english before a language is chosen`() = runTest {
        database.articleDao().insert(article("en", sortAt = base + 1))
        database.articleDao().insert(article("si", sortAt = base + 2, language = "si"))

        assertEquals(listOf("en"), articles.latest(4).map { it.id })
    }

    private fun article(
        id: String,
        sortAt: Long,
        status: String = "exact",
        language: String = "en"
    ) = StoredArticleEntity(
        articleId = id,
        pipelineId = "pipe/en",
        sourceId = "source",
        sourceName = "Publisher",
        language = language,
        url = "https://example.test/$id",
        title = "Title $id",
        publishedAt = sortAt,
        updatedAt = sortAt.takeIf { status == "updated" },
        timePrecision = "minute",
        timeConfidence = 90,
        timeStatus = status,
        timeZone = "Asia/Colombo",
        sortAt = sortAt,
        firstSeenAt = sortAt
    )
}

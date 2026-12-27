package xyz.navinda.ceylonnews

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.hilt.work.HiltWorkerFactory
import androidx.paging.testing.asSnapshot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import xyz.navinda.ceylonnews.data.article.ArticleReader
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.RefreshRequest
import xyz.navinda.ceylonnews.data.library.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.library.StoredSearchRepository
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoreCacheClear
import xyz.navinda.ceylonnews.data.store.StoreReset
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.platform.AppStartup
import xyz.navinda.ceylonnews.platform.di.PublisherModule
import xyz.navinda.ceylonnews.testing.FakePublisher
import xyz.navinda.ceylonnews.testing.FakePublisherArticles
import xyz.navinda.ceylonnews.ui.common.feed.FeedGateway
import xyz.navinda.ceylonnews.ui.common.feed.FeedRefreshGateway

/**
 * Walks a reader's first day through the app's real dependency graph, with only the
 * publishers faked: first start, stories, older stories, an article, saving, search,
 * clearing the cache and a full reset.
 */
@HiltAndroidTest
@UninstallModules(PublisherModule::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = HiltTestApplication::class)
class AppJourneyTest {
    private val hilt = HiltAndroidRule(this)

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(hilt).around(MainDispatcherRule())

    private val publisher = FakePublisher(Instant.now())

    @BindValue
    val lists: ListRunner = publisher

    @BindValue
    val articles: ArticleRunner = FakePublisherArticles()

    @Inject lateinit var workers: HiltWorkerFactory

    @Inject lateinit var startup: AppStartup

    @Inject lateinit var settings: SettingsRepository

    @Inject lateinit var catalog: CatalogStore

    @Inject lateinit var database: NewsDatabase

    @Inject lateinit var feeds: FeedGateway

    @Inject lateinit var refresh: FeedRefreshGateway

    @Inject lateinit var reader: ArticleReader

    @Inject lateinit var library: StoredLibraryRepository

    @Inject lateinit var search: StoredSearchRepository

    @Inject lateinit var cacheClear: StoreCacheClear

    @Inject lateinit var reset: StoreReset

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        hilt.inject()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setWorkerFactory(workers).build()
        )
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val wifi = ShadowNetworkCapabilities.newInstance()
        listOf(
            NetworkCapabilities.NET_CAPABILITY_INTERNET,
            NetworkCapabilities.NET_CAPABILITY_VALIDATED,
            NetworkCapabilities.NET_CAPABILITY_NOT_METERED
        ).forEach { shadowOf(wifi).addCapability(it) }
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, wifi)
    }

    @Test
    fun `a reader's first day works on the real graph`() = runTest {
        startup.run()
        val pipeline = pipelineWithHistory()
        settings.setLanguage(pipeline.language)
        settings.setSelectedSourceIds(pipeline.language, listOf(pipeline.sourceId))

        val feed = feeds.open(
            FeedRequest(
                slot = FeedRequest.DEFAULT_SLOT,
                screen = FeedScreen.HOME,
                language = pipeline.language,
                selectedSources = setOf(pipeline.sourceId)
            )
        )
        val report = refresh.refresh(
            RefreshRequest(
                language = pipeline.language,
                sourceIds = setOf(pipeline.sourceId),
                foreground = true,
                force = true
            )
        )
        assertEquals(emptyList<String>(), report.failures)
        assertEquals("$report", FakePublisher.NEWEST.size, database.articleDao().count())
        feed.syncArrivals()
        val newest = feed.paging.asSnapshot().map { it.title }
        assertEquals(FakePublisher.NEWEST, newest)

        feed.loadOlder()
        val all = feed.paging.asSnapshot().map { it.title }
        assertEquals(FakePublisher.NEWEST + FakePublisher.OLDER, all)

        val first = feed.paging.asSnapshot().first()
        val open = reader.open(first.articleId)
        val body = open.state.first { it.content != null }
        assertTrue(body.text.orEmpty().contains(FakePublisherArticles.BODY))
        assertEquals(
            FakePublisher.NEWEST[1],
            reader.nextStory(first.articleId, FeedRequest.DEFAULT_SLOT)?.title
        )
        open.close()

        library.toggleSaved(first.articleId)
        assertTrue(library.isSaved(first.articleId).first())
        val found = search.search("harbour", language = null, sourceIds = emptySet())
        assertEquals(listOf(FakePublisher.NEWEST[1]), found.map { it.article.title })

        cacheClear.run()
        assertEquals(all.size, database.articleDao().count())
        assertNotNull(database.articleContentDao().bodyFor(first.rowId))

        feed.close()
        reset.run()
        assertEquals(0, database.articleDao().count())
        assertFalse(library.isSaved(first.articleId).first())
        assertNull(settings.current().language)
        assertTrue(catalog.load().pipelines.isNotEmpty())
        assertFalse(context.getDatabasePath("ceylonnews.db").exists())
    }

    private suspend fun pipelineWithHistory(): CatalogPipeline =
        catalog.load().pipelinesIn("en").first { it.recipe?.history is History.Pages }
}

package xyz.navinda.ceylonnews.testing

import android.content.Context
import androidx.hilt.work.HiltWorkerFactory
import androidx.test.core.app.ApplicationProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import java.time.Instant
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import xyz.navinda.ceylonnews.data.alerts.StoryAlerts
import xyz.navinda.ceylonnews.data.article.ArticleReader
import xyz.navinda.ceylonnews.data.article.ArticleService
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedSessions
import xyz.navinda.ceylonnews.data.feed.RefreshService
import xyz.navinda.ceylonnews.data.library.SourceCatalog
import xyz.navinda.ceylonnews.data.library.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.library.StoredSearchRepository
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoreCacheClear
import xyz.navinda.ceylonnews.data.store.StoreCleanup
import xyz.navinda.ceylonnews.data.store.StoreReset
import xyz.navinda.ceylonnews.data.store.StoreRestore
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.platform.AppStartup
import xyz.navinda.ceylonnews.platform.di.CatalogTrustModule
import xyz.navinda.ceylonnews.platform.di.PublisherModule
import xyz.navinda.ceylonnews.platform.work.CatalogUpdateConfiguration
import xyz.navinda.ceylonnews.ui.common.feed.FeedGateway
import xyz.navinda.ceylonnews.ui.common.feed.FeedNetwork
import xyz.navinda.ceylonnews.ui.common.feed.FeedReadLookup
import xyz.navinda.ceylonnews.ui.common.feed.FeedRefreshGateway

/** Only the publishers are faked: list and article reads come from [FakePublisher]. */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [PublisherModule::class])
object FakePublisherModule {
    @Provides
    @Singleton
    fun publisher(): FakePublisher = FakePublisher(Instant.now())

    @Provides
    @Singleton
    fun lists(publisher: FakePublisher): ListRunner = publisher

    @Provides
    @Singleton
    fun articleFake(): FakePublisherArticles = FakePublisherArticles()

    @Provides
    @Singleton
    fun articles(fake: FakePublisherArticles): ArticleRunner = fake
}

/** Replaces only the trust root: the production keys plus a test key, so a newer bundle can be signed. */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [CatalogTrustModule::class])
object TestCatalogTrustModule {
    @Provides
    @Singleton
    fun configuration(@ApplicationContext context: Context): CatalogUpdateConfiguration =
        TestCatalogTrust.configuration(context)
}

/** The real app graph's entry points, read by every graph test. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface TestGraph {
    fun workers(): HiltWorkerFactory
    fun startup(): AppStartup
    fun settings(): SettingsRepository
    fun catalog(): CatalogStore
    fun database(): NewsDatabase
    fun publisher(): FakePublisher
    fun fakeArticles(): FakePublisherArticles
    fun feeds(): FeedGateway
    fun refresh(): FeedRefreshGateway
    fun refreshService(): RefreshService
    fun reader(): ArticleReader
    fun articleService(): ArticleService
    fun feedSessions(): FeedSessions
    fun library(): StoredLibraryRepository
    fun search(): StoredSearchRepository
    fun alerts(): StoryAlerts
    fun cacheClear(): StoreCacheClear
    fun reset(): StoreReset
    fun cleanup(): StoreCleanup
    fun restore(): StoreRestore
    fun sourceCatalog(): SourceCatalog
    fun feedReads(): FeedReadLookup
    fun feedNetwork(): FeedNetwork
    fun appScope(): CoroutineScope
}

/** The graph of the running Hilt test. */
fun testGraph(): TestGraph = EntryPointAccessors.fromApplication(
    ApplicationProvider.getApplicationContext<Context>(),
    TestGraph::class.java
)

/** The language's first pipeline that reads list pages, so older stories can be walked. */
suspend fun TestGraph.pagedPipeline(language: String): CatalogPipeline =
    catalog().load().pipelinesIn(language).first {
        it.recipe?.history is History.Pages
    }

/** The first-open request the home screen sends for one source. */
fun homeRequest(language: String, sourceId: String) = FeedRequest(
    slot = FeedRequest.DEFAULT_SLOT,
    screen = FeedScreen.HOME,
    language = language,
    selectedSources = setOf(sourceId)
)

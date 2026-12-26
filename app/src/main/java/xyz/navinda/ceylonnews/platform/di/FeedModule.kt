package xyz.navinda.ceylonnews.platform.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.time.ZoneId
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.activeWordTables
import xyz.navinda.ceylonnews.data.feed.DatabaseFillLookup
import xyz.navinda.ceylonnews.data.feed.FeedSessions
import xyz.navinda.ceylonnews.data.feed.RefreshService
import xyz.navinda.ceylonnews.data.fetch.dataClock
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListDateFactory
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.engine.ListRunnerImpl
import xyz.navinda.ceylonnews.ingest.engine.MemorySitemapRemainderStore
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.engine.RenderRequest
import xyz.navinda.ceylonnews.ingest.engine.RenderResult
import xyz.navinda.ceylonnews.ingest.engine.SitemapRemainderStore
import xyz.navinda.ceylonnews.ingest.engine.list.ListDates
import xyz.navinda.ceylonnews.ingest.engine.time.DateReadContext
import xyz.navinda.ceylonnews.ingest.engine.time.DateReader
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ui.common.feed.FeedNetwork

/**
 * Wires the stores and services the stored feed uses. The background-work providers are
 * copied here so the feed graph builds before that module lands.
 */
@Module
@InstallIn(SingletonComponent::class)
internal object FeedModule {
    private const val RAW_DIRECTORY = "raw"

    @Provides
    @Singleton
    fun provideBackgroundRenderer(): PageRenderer = object : PageRenderer {
        override suspend fun render(request: RenderRequest): RenderResult =
            RenderResult.Failed(FailureKind.NEEDS_FOREGROUND, detail = "browser_foreground")
    }

    @Provides
    @Singleton
    fun provideListDateFactory(catalog: CatalogStore): ListDateFactory =
        ListDateFactory { recipe, now ->
            val tables = catalog.activeWordTables()
            val english = tables.english ?: EmptyWordTable
            val words = tables.tables[recipe.words] ?: english
            ListDates(
                DateReader(words, english),
                DateReadContext(
                    now = now,
                    zone = runCatching { ZoneId.of(recipe.site.timezone) }
                        .getOrDefault(ZoneId.of("Asia/Colombo")),
                    dates = recipe.dates
                )
            )
        }

    @Provides
    @Singleton
    fun provideSitemapRemainders(): SitemapRemainderStore = MemorySitemapRemainderStore()

    @Provides
    @Singleton
    fun provideListRunner(
        fetcher: HttpFetcher,
        renderer: PageRenderer,
        dates: ListDateFactory,
        database: NewsDatabase,
        clock: Clock,
        remainders: SitemapRemainderStore
    ): ListRunner = ListRunnerImpl(
        http = fetcher,
        renderer = renderer,
        dates = dates,
        clock = dataClock(clock),
        remainders = remainders,
        lookup = DatabaseFillLookup(database)
    )

    @Provides
    @Singleton
    fun provideRawCopyStore(
        database: NewsDatabase,
        clock: Clock,
        storage: StorageSpace,
        @ApplicationContext context: Context
    ): RawCopyStore = RawCopyStore(
        directory = File(context.noBackupFilesDir, RAW_DIRECTORY),
        database = database,
        clock = clock,
        storage = storage
    )

    @Provides
    @Singleton
    fun provideRefreshService(
        lists: ListRunner,
        articles: ArticleRunner,
        database: NewsDatabase,
        catalog: CatalogStore,
        clock: Clock,
        settings: SettingsRepository,
        network: FeedNetwork,
        rawCopies: RawCopyStore
    ): RefreshService = RefreshService(
        lists = lists,
        articles = articles,
        database = database,
        catalog = catalog,
        clock = clock,
        settings = { settings.current() },
        network = { network.current() },
        rawCopies = rawCopies
    )

    /**
     * One feed session owner per process. This provider stays after the copied background
     * providers above are replaced by their own module.
     */
    @Provides
    @Singleton
    fun provideFeedSessions(
        database: NewsDatabase,
        catalog: CatalogStore,
        lists: ListRunner,
        clock: Clock,
        settings: SettingsRepository,
        network: FeedNetwork,
        rawCopies: RawCopyStore
    ): FeedSessions = FeedSessions(
        database = database,
        catalog = catalog,
        lists = lists,
        clock = clock,
        settings = { settings.current() },
        network = { network.current() },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        rawCopies = rawCopies
    )

    private val EmptyWordTable = WordTable(
        language = "en",
        months = List(12) { emptyList() },
        weekdays = List(7) { emptyList() },
        am = emptyList(),
        pm = emptyList(),
        now = emptyList(),
        today = emptyList(),
        yesterday = emptyList(),
        one = emptyList(),
        units = emptyMap(),
        relative = emptyList(),
        dateLabels = emptyList(),
        sentenceEnds = emptyList(),
        phrases = emptyMap()
    )
}

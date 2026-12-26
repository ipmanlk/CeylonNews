package xyz.navinda.ceylonnews.platform.di

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.time.ZoneId
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.alerts.DatabaseStoryAlerts
import xyz.navinda.ceylonnews.data.alerts.StoryAlerts
import xyz.navinda.ceylonnews.data.article.ArticleService
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.cache.HttpCache
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.catalog.CatalogCleanupScope
import xyz.navinda.ceylonnews.data.catalog.CatalogGenerationControl
import xyz.navinda.ceylonnews.data.catalog.CatalogResetAction
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.SettingsResetAction
import xyz.navinda.ceylonnews.data.catalog.activeWordTables
import xyz.navinda.ceylonnews.data.feed.DatabaseFillLookup
import xyz.navinda.ceylonnews.data.feed.RefreshService
import xyz.navinda.ceylonnews.data.fetch.dataClock
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.OpenScreens
import xyz.navinda.ceylonnews.data.store.ResetHooks
import xyz.navinda.ceylonnews.data.store.StoreCacheClear
import xyz.navinda.ceylonnews.data.store.StoreCleanup
import xyz.navinda.ceylonnews.data.store.StoreReset
import xyz.navinda.ceylonnews.data.store.StoreRestore
import xyz.navinda.ceylonnews.data.store.StoreUsage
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
import xyz.navinda.ceylonnews.platform.AppOpenScreens
import xyz.navinda.ceylonnews.platform.AppResetHooks
import xyz.navinda.ceylonnews.platform.PlatformNetworkState

/** Wires the recipe refresh, prefetch, cleanup and reset that background work uses. */
@Module
@InstallIn(SingletonComponent::class)
internal object BackgroundWorkModule {
    private const val RAW_DIRECTORY = "raw"
    private const val STORE_MARKER = "store-on-this-phone"

    /**
     * Background runs have no Activity, so a browser recipe stops before rendering and
     * waits for the app to open. The lane check in the list fetcher already refuses it;
     * this renderer only makes the refusal explicit.
     */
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

    /** One sitemap remainder store shared by the list runner and the cleanup pass. */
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
        networkState: PlatformNetworkState,
        rawCopies: RawCopyStore
    ): RefreshService = RefreshService(
        lists = lists,
        articles = articles,
        database = database,
        catalog = catalog,
        clock = clock,
        settings = { settings.current() },
        network = { networkState.read() },
        rawCopies = rawCopies
    )

    @Provides
    @Singleton
    fun provideStoreCleanup(
        database: NewsDatabase,
        articles: ArticleService,
        catalog: CatalogStore,
        screens: OpenScreens,
        remainders: SitemapRemainderStore,
        storage: StorageSpace,
        clock: Clock
    ): StoreCleanup {
        val scope = CatalogCleanupScope(catalog)
        return StoreCleanup(
            database = database,
            maintenance = articles,
            remainders = remainders,
            screens = screens,
            listedPipelines = scope.listed,
            orderSlack = scope.orderSlack,
            storage = storage,
            clock = clock
        )
    }

    @Provides
    @Singleton
    fun provideStoreReset(
        database: NewsDatabase,
        articles: ArticleService,
        savedImages: SavedImageStore,
        httpCache: HttpCache,
        imageCache: ImageCache,
        catalog: CatalogStore,
        settings: SettingsRepository,
        hooks: ResetHooks,
        storage: StorageSpace,
        clock: Clock
    ): StoreReset = StoreReset(
        database = database,
        maintenance = articles,
        savedImages = savedImages,
        httpCache = httpCache,
        imageCache = imageCache,
        generation = CatalogGenerationControl(catalog),
        settings = SettingsResetAction(settings),
        catalog = CatalogResetAction(catalog),
        hooks = hooks,
        storage = storage,
        clock = clock
    )

    @Provides
    @Singleton
    fun provideStoreCacheClear(
        database: NewsDatabase,
        articles: ArticleService,
        savedImages: SavedImageStore,
        httpCache: HttpCache,
        imageCache: ImageCache,
        catalog: CatalogStore,
        storage: StorageSpace,
        clock: Clock
    ): StoreCacheClear = StoreCacheClear(
        database = database,
        maintenance = articles,
        savedImages = savedImages,
        httpCache = httpCache,
        imageCache = imageCache,
        generation = CatalogGenerationControl(catalog),
        storage = storage,
        clock = clock
    )

    @Provides
    @Singleton
    fun provideStoreRestore(
        database: NewsDatabase,
        articles: ArticleService,
        catalog: CatalogStore,
        storage: StorageSpace,
        clock: Clock,
        @ApplicationContext context: Context
    ): StoreRestore = StoreRestore(
        database = database,
        marker = File(context.noBackupFilesDir, STORE_MARKER),
        listedPipelines = CatalogCleanupScope(catalog).listed,
        maintenance = articles,
        storage = storage,
        clock = clock
    )

    @Provides
    @Singleton
    fun provideStoreUsage(
        database: NewsDatabase,
        httpCache: HttpCache,
        imageCache: ImageCache,
        savedImages: SavedImageStore
    ): StoreUsage = StoreUsage(database, httpCache, imageCache, savedImages)

    @Provides
    @Singleton
    fun provideStoryAlerts(database: NewsDatabase): StoryAlerts =
        DatabaseStoryAlerts(database)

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

/** Binds the app's open-screen check and reset hooks to the store's seams. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class BackgroundWorkBindings {
    @Binds
    @Singleton
    abstract fun bindOpenScreens(screens: AppOpenScreens): OpenScreens

    @Binds
    @Singleton
    abstract fun bindResetHooks(hooks: AppResetHooks): ResetHooks
}

package xyz.navinda.ceylonnews.platform.browser

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.CatalogWordTables
import xyz.navinda.ceylonnews.data.catalog.wordTables
import xyz.navinda.ceylonnews.data.diagnostics.BrowserRenderCounts
import xyz.navinda.ceylonnews.data.diagnostics.BrowserRequestCounts
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer

/** One recipe browser per process, shown to recipes only while the app is on screen. */
@Module
@InstallIn(SingletonComponent::class)
internal object BrowserRendererModule {
    @Provides
    @Singleton
    fun provideWebViewPageRenderer(): WebViewPageRenderer = WebViewPageRenderer()

    @Provides
    @Singleton
    fun providePageRenderer(
        browser: WebViewPageRenderer,
        catalog: CatalogStore
    ): PageRenderer {
        val tables = ChangeTracker<CatalogWordTables> { browser.updateTables(it.browserTables) }
        return ForegroundPageRenderer(
            next = browser,
            foreground = browser::foreground,
            prepare = { tables.offer(catalog.wordTables()) }
        )
    }

    @Provides
    @Singleton
    fun provideBrowserRequestCounts(browser: WebViewPageRenderer): BrowserRequestCounts =
        BrowserRequestCounts { browser.browserCounts() }

    @Provides
    @Singleton
    fun provideBrowserRenderCounts(browser: WebViewPageRenderer): BrowserRenderCounts =
        BrowserRenderCounts { browser.renderCounts() }
}

package xyz.navinda.ceylonnews.testing

import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.feed.RefreshReport
import xyz.navinda.ceylonnews.data.settings.SourceChoice

/** Starts the reader's app with [stories] in the language's first paged pipeline. Nothing is stored yet. */
suspend fun TestGraph.startReader(stories: FakeStories): CatalogPipeline {
    publisher().stories = stories
    fakeArticles().body = stories.body
    startup().run()
    settings().setLanguage(stories.language)
    settings().setSourceChoice(stories.language, SourceChoice.All)
    return pagedPipeline(stories.language)
}

/**
 * Stores the publisher's newest stories through the refresh service. The service is
 * used directly, so no background prefetch starts beside the join under test.
 */
suspend fun TestGraph.storeNewest(pipeline: CatalogPipeline): RefreshReport =
    refreshService().refresh(refreshRequest(pipeline))

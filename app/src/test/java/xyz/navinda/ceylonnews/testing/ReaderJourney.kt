package xyz.navinda.ceylonnews.testing

import android.content.Context
import androidx.paging.testing.asSnapshot
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.RefreshRequest
import xyz.navinda.ceylonnews.data.settings.SourceChoice

/**
 * A reader's first day through the real graph: first start, stories, older stories, an
 * article, saving, search, clearing the cache and a full reset. Only the publishers are
 * fake, and the words are the invented ones in [stories].
 */
suspend fun TestGraph.runFirstDay(stories: FakeStories) {
    publisher().stories = stories
    fakeArticles().body = stories.body
    assertTrue(stories.searchWord.all { it.code in stories.script })
    startup().run()
    val pipeline = pagedPipeline(stories.language)
    settings().setLanguage(pipeline.language)
    settings().setSourceChoice(pipeline.language, SourceChoice.Only(setOf(pipeline.sourceId)))

    val feed = feeds().open(homeRequest(pipeline.language, pipeline.sourceId))
    val report = refresh().refresh(refreshRequest(pipeline))
    assertEquals("$report", emptyList<String>(), report.failures)
    assertEquals(stories.newest.size, database().articleDao().count())
    feed.syncArrivals()
    // A pipeline whose history lists are not yet walked opens on its newest few stories
    // only; the rest arrive when the reader asks for older ones.
    val opening = feed.paging.asSnapshot().map { it.title }
    assertTrue("$opening", opening.isNotEmpty())
    assertEquals(stories.newest.take(opening.size), opening)

    feed.loadOlder()
    val all = feed.paging.asSnapshot().map { it.title }
    assertEquals(stories.newest + stories.older, all)

    val first = feed.paging.asSnapshot().first()
    val open = reader().open(first.articleId)
    val body = open.state.first { it.content != null }
    assertTrue(body.text.orEmpty().contains(stories.body))
    assertEquals(
        stories.newest[1],
        reader().nextStory(first.articleId, FeedRequest.DEFAULT_SLOT)?.title
    )
    open.close()

    library().toggleSaved(first.articleId)
    assertTrue(library().isSaved(first.articleId).first())
    val found = search().search(stories.searchWord, language = null, sourceIds = emptySet())
    assertEquals(listOf(stories.newest[1]), found.map { it.article.title })

    cacheClear().run()
    assertEquals(all.size, database().articleDao().count())
    assertNotNull(database().articleContentDao().bodyFor(first.rowId))

    feed.close()
    reset().run()
    assertEquals(0, database().articleDao().count())
    assertFalse(library().isSaved(first.articleId).first())
    assertNull(settings().current().language)
    assertTrue(catalog().load().pipelines.isNotEmpty())
    assertFalse(
        ApplicationProvider.getApplicationContext<Context>().getDatabasePath(
            "ceylonnews.db"
        ).exists()
    )
}

/** The refresh the first day and the background job both send for one source. */
fun refreshRequest(pipeline: CatalogPipeline) = RefreshRequest(
    language = pipeline.language,
    sourceIds = setOf(pipeline.sourceId),
    foreground = true,
    force = true
)

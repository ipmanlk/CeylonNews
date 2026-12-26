package xyz.navinda.ceylonnews.ingest.extraction

import org.jsoup.nodes.TextNode
import xyz.navinda.ceylonnews.ingest.clean.ArticleCleanup
import xyz.navinda.ceylonnews.ingest.discovery.FeedEntry
import xyz.navinda.ceylonnews.ingest.engine.image.ArticleImage

/** Builds a feed-only article when a publisher page is unavailable. */
object FeedArticleAdapter {
    fun adapt(entry: FeedEntry): ExtractedArticlePage? {
        val title = entry.title.trim()
        if (title.isEmpty()) return null
        val content = entry.contentHtml?.takeIf(String::isNotBlank)
            ?: entry.excerpt?.takeIf(String::isNotBlank)?.let { TextNode(it).outerHtml() }
            ?: return null
        val bodyHtml = "<div id=\"content-body\">$content</div>"
        if (ArticleCleanup.visibleText(bodyHtml).isBlank()) return null
        val image = entry.imageUrl?.let { url ->
            ArticleImage(url, null, null, entry.url, "feed")
        }
        return ExtractedArticlePage(
            title = title,
            canonicalUrl = entry.url,
            excerpt = entry.excerpt,
            publishedRaw = null,
            updatedRaw = null,
            image = image,
            bodyHtml = bodyHtml,
            extractor = "feed"
        )
    }

    fun fromPageExcerpt(page: ExtractedArticlePage): ExtractedArticlePage? {
        val excerpt = page.excerpt?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val content = TextNode(excerpt).outerHtml()
        return page.copy(
            bodyHtml = "<div id=\"content-body\"><p>$content</p></div>",
            extractor = "summary"
        )
    }
}

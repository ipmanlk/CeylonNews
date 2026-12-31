package xyz.navinda.ceylonnews.ui.common.feed

import xyz.navinda.ceylonnews.data.library.MenuArticle
import xyz.navinda.ceylonnews.data.model.FeedItem

/** The long-press menu target for one feed row. */
fun FeedItem.toMenuArticle(): MenuArticle = MenuArticle(
    id = article.id,
    title = article.title,
    url = article.url,
    sourceName = article.sourceName,
    isRead = isRead
)

package xyz.navinda.ceylonnews.ingest.engine.list

import okhttp3.HttpUrl
import xyz.navinda.ceylonnews.ingest.engine.ImageRef
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListPageRequest

/** Turns one parsed card into a story, or drops it when its address or a link rule fails. */
internal object ListItems {
    fun build(story: RawStory, base: HttpUrl, request: ListPageRequest): Item? {
        val recipe = request.recipe
        val resolved = LinkRules.absolute(story.url, base, recipe.site) ?: return null
        val linked = LinkRules.apply(resolved, recipe.site, request.links) ?: return null
        val keys = LinkRules.keys(linked, recipe.site)
        val rawTitle = story.title.orEmpty()
        val title = CardRules.title(
            CardRules.fillTitleFromUrl(rawTitle, linked, request.parse.titleFromUrl),
            recipe.card
        )
        val excerpt = CardRules.excerpt(story.excerpt, recipe.card)
        val image = image(story.image, base)
        val rejection = CardRules.rejection(
            request.checks,
            title,
            excerpt,
            story.body,
            linked.toString(),
            story.source
        )
        return Item(
            keys = keys,
            url = linked.toString(),
            ref = story.ref,
            titleRaw = rawTitle,
            excerptRaw = story.excerpt,
            title = title,
            excerpt = excerpt,
            filled = title.isNotBlank(),
            image = image,
            time = story.time,
            inlineBody = story.body?.takeIf { it.isNotBlank() },
            rejected = rejection
        )
    }

    private fun image(raw: String?, base: HttpUrl): ImageRef? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val url = base.resolve(value) ?: return null
        return ImageRef(url.toString()).takeIf { url.scheme == "http" || url.scheme == "https" }
    }
}

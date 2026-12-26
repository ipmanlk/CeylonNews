package xyz.navinda.ceylonnews.ingest.engine.list

import okhttp3.HttpUrl
import xyz.navinda.ceylonnews.ingest.engine.ImageRef
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListPageRequest

/**
 * Turns one parsed card into a story. A card whose address or a link rule drops it
 * stays in the list as a rejected item, so scrolling knows the card was seen; a card
 * without a usable address keeps whatever keys and time its raw address can make.
 */
internal object ListItems {
    fun build(story: RawStory, base: HttpUrl, request: ListPageRequest): Item {
        val recipe = request.recipe
        val resolved = webUrl(story.url, base)
        val linked = LinkRules.absolute(story.url, base, recipe.site)
        val accepted = linked?.let { LinkRules.apply(it, recipe.site, request.links) }
        val kept = accepted ?: linked ?: resolved
        val keys = kept?.let { LinkRules.keys(it, recipe.site) }.orEmpty()
        val url = (kept ?: story.url).toString()
        val rawTitle = story.title.orEmpty()
        val title = CardRules.title(
            CardRules.fillTitleFromUrl(
                rawTitle,
                kept ?: base,
                request.parse.titleFromUrl.takeIf { accepted != null }
            ),
            recipe.card
        )
        val excerpt = CardRules.excerpt(story.excerpt, recipe.card)
        val image = image(story.image, base)
        val rejection = when {
            accepted == null -> CardRules.LINK_RULE

            else -> CardRules.rejection(
                request.checks,
                title,
                excerpt,
                story.body,
                accepted.toString(),
                story.source
            )
        }
        return Item(
            keys = keys,
            url = url,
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

    private fun webUrl(raw: String, base: HttpUrl): HttpUrl? {
        val value = raw.trim().takeIf { it.isNotEmpty() } ?: return null
        val resolved = runCatching { base.resolve(value) }.getOrNull() ?: return null
        return resolved.takeIf { it.scheme == "http" || it.scheme == "https" }
    }

    private fun image(raw: String?, base: HttpUrl): ImageRef? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val url = base.resolve(value) ?: return null
        return ImageRef(url.toString()).takeIf { url.scheme == "http" || url.scheme == "https" }
    }
}

package xyz.navinda.ceylonnews.ingest.engine.image

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import xyz.navinda.ceylonnews.ingest.image.ImageExtractor

/**
 * Makes late-loading images usable before cleaning: images inside noscript are
 * lifted into the body, and a recipe lazy attribute or srcset becomes `src`.
 */
internal object ImagePromoter {
    fun promote(
        root: Element,
        lazyAttributes: List<String>,
        baseUrl: String,
        tick: () -> Unit
    ) {
        promoteNoscript(root, baseUrl, tick)
        val images = root.select("img").toList()
        for (image in images) {
            tick()
            val source = source(image, lazyAttributes)
            val resolved = source?.let { ImageExtractor.resolveImageUrl(it, baseUrl) }
            if (resolved == null) {
                image.remove()
            } else {
                image.attr("src", resolved)
            }
        }
    }

    private fun promoteNoscript(root: Element, baseUrl: String, tick: () -> Unit) {
        val noscripts = root.select("noscript").toList()
        for (noscript in noscripts) {
            tick()
            val decoded = Parser.unescapeEntities(noscript.html(), false)
            val parsed = runCatching { Jsoup.parseBodyFragment(decoded, baseUrl) }.getOrNull()
            parsed?.body()?.select("img")?.toList()?.forEach { image ->
                val pictureSource = image.closest("picture")
                    ?.selectFirst("source[srcset]")
                    ?.attr("srcset")
                    .orEmpty()
                if (pictureSource.isNotEmpty() &&
                    image.attr("srcset").isBlank() &&
                    image.attr("src").isBlank()
                ) {
                    image.attr("srcset", pictureSource)
                }
                noscript.before(image.clone())
            }
            noscript.remove()
        }
    }

    private fun source(image: Element, lazyAttributes: List<String>): String? {
        val candidates = mutableListOf<String>()
        for (name in lazyAttributes) {
            image.attr(name).trim().takeIf { it.isNotEmpty() }?.let(candidates::add)
        }
        for (name in listOf("data-srcset", "srcset")) {
            srcsetUrl(image.attr(name))?.let(candidates::add)
        }
        image.closest("picture")?.select("source[srcset]")?.forEach { source ->
            srcsetUrl(source.attr("srcset"))?.let(candidates::add)
        }
        image.attr("src").trim().takeIf { it.isNotEmpty() }?.let(candidates::add)
        return candidates.firstOrNull(::usable)
    }

    private fun srcsetUrl(value: String): String? {
        if (value.isBlank()) return null
        val parts = value.split(',').mapNotNull { part ->
            val text = part.trim()
            if (text.isEmpty()) return@mapNotNull null
            val url = text.substringBefore(' ').trim()
            if (!usable(url)) return@mapNotNull null
            val width = text.substringAfter(' ', "").trim().removeSuffix("w").toIntOrNull()
            url to (width ?: 0)
        }
        return parts.maxByOrNull { it.second }?.first
    }

    private fun usable(value: String): Boolean {
        if (value.isBlank()) return false
        val lower = value.lowercase()
        return !lower.startsWith("data:") &&
            !lower.startsWith("about:") &&
            !lower.startsWith("javascript:") &&
            !lower.startsWith("blob:")
    }
}

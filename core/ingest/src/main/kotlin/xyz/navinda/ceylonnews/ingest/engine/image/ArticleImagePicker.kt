package xyz.navinda.ceylonnews.ingest.engine.image

import java.net.URI
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import xyz.navinda.ceylonnews.ingest.engine.ImageRef
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractorReader
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.image.ImageExtractor
import xyz.navinda.ceylonnews.ingest.policy.AdHostList
import xyz.navinda.ceylonnews.ingest.recipe.ArticleImage
import xyz.navinda.ceylonnews.ingest.recipe.ImageSource
import xyz.navinda.ceylonnews.ingest.recipe.Value

/** Chooses the lead image in recipe order and applies the recipe's image rules. */
internal object ArticleImagePicker {
    fun pick(
        rules: ArticleImage,
        source: ExtractionSource?,
        baseUrl: String,
        cardImage: ImageRef?,
        cleanedHtml: String,
        tick: () -> Unit
    ): ImageRef? {
        for (from in rules.from) {
            tick()
            when (from) {
                is ImageSource.Given -> {
                    val raw = source?.let {
                        ExtractorReader.read(Value.One(from.extractor), it)
                    }?.trim().takeIf { !it.isNullOrEmpty() } ?: continue
                    val dimensions = dimensionsFor(source, raw, baseUrl, rules.lazyAttributes)
                    val picked = accepted(
                        rules,
                        raw,
                        baseUrl,
                        dimensions.first,
                        dimensions.second
                    )
                    if (picked != null) return picked
                }

                ImageSource.Card -> {
                    val card = cardImage ?: continue
                    accepted(rules, card.url, baseUrl, card.width, card.height)?.let { return it }
                }

                ImageSource.Body -> {
                    firstBodyImage(rules, baseUrl, cleanedHtml, tick)?.let { return it }
                }
            }
        }
        val fallback = cardImage ?: return null
        return accepted(rules, fallback.url, baseUrl, fallback.width, fallback.height)
    }

    private fun firstBodyImage(
        rules: ArticleImage,
        baseUrl: String,
        cleanedHtml: String,
        tick: () -> Unit
    ): ImageRef? {
        val document = Jsoup.parseBodyFragment(cleanedHtml, baseUrl)
        for (image in document.select("img").toList()) {
            tick()
            val raw = image.attr("src").trim().takeIf { it.isNotEmpty() } ?: continue
            val width = dimension(image.attr("width"))
            val height = dimension(image.attr("height"))
            accepted(rules, raw, baseUrl, width, height)?.let { return it }
        }
        return null
    }

    private fun accepted(
        rules: ArticleImage,
        raw: String,
        baseUrl: String,
        width: Int?,
        height: Int?
    ): ImageRef? {
        val resolved = ImageExtractor.resolveImageUrl(raw, baseUrl) ?: return null
        val uri = runCatching { URI(resolved) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (host in AdHostList.domains || AdHostList.domains.any { host.endsWith(".$it") }) {
            return null
        }
        if (uri.path.orEmpty().lowercase().endsWith(".svg")) return null
        if (rules.reject.any { pattern ->
                val compiled = Patterns.compile(pattern) ?: return@any false
                runCatching { compiled.matcher(resolved).find() }.getOrDefault(false)
            }
        ) {
            return null
        }
        if (width != null && width < rules.minWidth) return null
        return ImageRef(resolved, width, height)
    }

    private fun dimensionsFor(
        source: ExtractionSource?,
        raw: String,
        baseUrl: String,
        lazyAttributes: List<String>
    ): Pair<Int?, Int?> {
        val document = source?.document ?: return null to null
        val resolved = ImageExtractor.resolveImageUrl(raw, baseUrl) ?: return null to null
        val og = document.selectFirst("meta[property=og:image]")?.attr("content")
            ?: document.selectFirst("meta[name=og:image]")?.attr("content")
        if (og != null && sameResource(
                ImageExtractor.resolveImageUrl(og, baseUrl),
                resolved
            )
        ) {
            val width = dimension(
                document.selectFirst("meta[property=og:image:width]")?.attr("content")
            )
            val height = dimension(
                document.selectFirst("meta[property=og:image:height]")?.attr("content")
            )
            if (width != null || height != null) return width to height
        }
        for (image in document.select("img").toList()) {
            if (!imageMatches(image, resolved, baseUrl, lazyAttributes)) continue
            val width = dimension(image.attr("width"))
            val height = dimension(image.attr("height"))
            if (width != null || height != null) return width to height
        }
        return null to null
    }

    private fun imageMatches(
        image: Element,
        resolved: String,
        baseUrl: String,
        lazyAttributes: List<String>
    ): Boolean {
        val names = listOf("src") + lazyAttributes + listOf("data-srcset", "srcset")
        for (name in names) {
            val value = image.attr(name).trim()
            if (value.isEmpty()) continue
            val candidate = if (name.endsWith("srcset")) {
                value.split(',').firstOrNull()?.trim()?.substringBefore(' ')?.trim()
            } else {
                value
            } ?: continue
            if (sameResource(ImageExtractor.resolveImageUrl(candidate, baseUrl), resolved)) {
                return true
            }
        }
        return false
    }

    private fun sameResource(first: String?, second: String): Boolean {
        if (first == null) return false
        val a = runCatching { URI(first).let { it.host?.lowercase() to it.path } }.getOrNull()
        val b = runCatching { URI(second).let { it.host?.lowercase() to it.path } }.getOrNull()
        return a != null && a == b
    }

    private fun dimension(raw: String?): Int? = raw?.trim()?.takeWhile(Char::isDigit)
        ?.toIntOrNull()?.takeIf { it > 0 }
}

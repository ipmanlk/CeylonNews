package xyz.navinda.ceylonnews.ingest.engine

import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.RecipeDefaults
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Value

/**
 * Keeps the part of a page or JSON answer that matters for later processing, well
 * under the raw-copy size limit. Removal is repeated by `process` on its input, so a
 * stored copy and the original page give the same result.
 */
object PageReducer {
    const val MAX_BYTES = 400 * 1024

    private val LINK_ONLY_ATTRIBUTES = setOf(
        "role", "tabindex", "loading", "decoding", "crossorigin", "referrerpolicy",
        "integrity", "nonce", "spellcheck", "draggable"
    )

    private val IMAGE_ATTRIBUTES = setOf(
        "src",
        "srcset",
        "data-srcset",
        "data-src",
        "data-original",
        "data-lazy-src"
    )

    private val WHITESPACE = Regex("\\s+")

    fun reduce(
        html: String,
        embeddedFinds: List<Value> = emptyList(),
        lazyAttributes: List<String> = RecipeDefaults.IMAGE_LAZY_ATTRIBUTES,
        tick: () -> Unit = {}
    ): String? {
        tick()
        val document = parse(html)
        tick()
        val keep = keptScripts(document, embeddedFinds, tick)
        removeComments(document, tick)
        document.select("style").remove()
        document.select("link").filter { isStylesheet(it) }.forEach(Element::remove)
        document.select("[style]").forEach {
            tick()
            it.removeAttr("style")
        }
        document.select("svg").remove()
        document.select("script").toList().forEach { script ->
            tick()
            if (script !in keep && !isJsonLd(script)) script.remove()
        }
        document.select("img").toList().forEach { image ->
            tick()
            trimImage(image, lazyAttributes)
        }
        stripMedia(document, lazyAttributes, tick)
        val compact = serialize(document)
        if (compact.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) return compact
        stripLinkAttributes(document, tick)
        val stripped = serialize(document)
        return stripped.takeIf { it.toByteArray(Charsets.UTF_8).size <= MAX_BYTES }
    }

    private fun parse(html: String): Document {
        val document = Jsoup.parse(html)
        document.outputSettings().prettyPrint(false)
        return document
    }

    private fun serialize(document: Document): String = document.outerHtml()

    private fun isJsonLd(script: Element): Boolean =
        script.attr("type").trim().equals("application/ld+json", ignoreCase = true)

    private fun isStylesheet(link: Element): Boolean =
        link.attr("rel").split(WHITESPACE).any {
            it.equals("stylesheet", ignoreCase = true)
        }

    private fun removeComments(node: Node, tick: () -> Unit) {
        tick()
        val children = node.childNodes().toList()
        for (child in children) {
            if (child is Comment) {
                child.remove()
            } else if (child.childNodeSize() > 0) {
                removeComments(child, tick)
            }
        }
    }

    private fun keptScripts(
        document: Document,
        finds: List<Value>,
        tick: () -> Unit
    ): Set<Element> {
        val keep = mutableSetOf<Element>()
        val scripts = document.select("script").toList()
        for (value in finds) {
            extractors(value).forEach { extractor ->
                tick()
                extractor.css?.let { selector ->
                    runCatching { document.select(selector) }.getOrNull()?.forEach { element ->
                        if (element.normalName() == "script") keep.add(element)
                    }
                }
                extractor.match?.let { pattern ->
                    val compiled = Patterns.compile(pattern) ?: return@let
                    for (script in scripts) {
                        tick()
                        val found = runCatching {
                            compiled.matcher(script.data()).find() ||
                                compiled.matcher(script.outerHtml()).find()
                        }.getOrDefault(false)
                        if (found) keep.add(script)
                    }
                }
            }
        }
        return keep
    }

    private fun extractors(value: Value): List<Extractor> = when (value) {
        is Value.One -> listOf(value.extractor)
        is Value.Many -> value.items
    }

    private fun trimImage(image: Element, lazyAttributes: List<String>) {
        val names = (IMAGE_ATTRIBUTES + lazyAttributes).distinct()
        var usable = false
        for (name in names) {
            if (!image.hasAttr(name)) continue
            val value = image.attr(name).trim()
            if (name.endsWith("srcset")) {
                val parts = value.split(',').map(String::trim).filter { part ->
                    part.isNotEmpty() && isUsableUrl(part.substringBefore(' '))
                }
                if (parts.isEmpty()) {
                    image.removeAttr(name)
                } else {
                    image.attr(name, parts.joinToString(", "))
                    usable = true
                }
            } else if (isUsableUrl(value)) {
                usable = true
            } else {
                image.removeAttr(name)
            }
        }
        if (!usable && !pictureHasSource(image)) image.remove()
    }

    private fun pictureHasSource(image: Element): Boolean {
        val picture = image.parent() ?: return false
        if (picture.normalName() != "picture") return false
        return picture.select("source").any { source ->
            val srcset = source.attr("srcset").split(',').map(String::trim)
                .any { part -> part.isNotEmpty() && isUsableUrl(part.substringBefore(' ')) }
            srcset || isUsableUrl(source.attr("src").trim())
        }
    }

    private fun isUsableUrl(value: String): Boolean {
        val lower = value.lowercase()
        return value.isNotEmpty() &&
            !lower.startsWith("data:") &&
            !lower.startsWith("about:") &&
            !lower.startsWith("javascript:") &&
            !lower.startsWith("blob:")
    }

    private fun stripMedia(
        document: Document,
        lazyAttributes: List<String>,
        tick: () -> Unit
    ) {
        val names = (IMAGE_ATTRIBUTES + lazyAttributes + "poster").distinct()
        val selector = names.joinToString(", ") { "[$it]" }
        document.select(selector).toList().forEach { element ->
            tick()
            if (element.normalName() == "img") return@forEach
            for (name in names) {
                if (!element.hasAttr(name)) continue
                val value = element.attr(name).trim()
                if (name.endsWith("srcset")) {
                    val parts = value.split(',').map(String::trim).filter { part ->
                        part.isNotEmpty() && isUsableUrl(part.substringBefore(' '))
                    }
                    if (parts.isEmpty()) {
                        element.removeAttr(name)
                    } else {
                        element.attr(name, parts.joinToString(", "))
                    }
                } else if (!isUsableUrl(value)) {
                    element.removeAttr(name)
                }
            }
            if (element.normalName() == "source" &&
                !element.hasAttr("src") &&
                !element.hasAttr("srcset")
            ) {
                element.remove()
            }
        }
    }

    private fun stripLinkAttributes(document: Document, tick: () -> Unit) {
        document.getAllElements().forEach { element ->
            tick()
            val names = element.attributes().asList().map { it.key }.toList()
            for (name in names) {
                if (name.startsWith("aria-") || name in LINK_ONLY_ATTRIBUTES) {
                    element.removeAttr(name)
                }
            }
        }
    }
}

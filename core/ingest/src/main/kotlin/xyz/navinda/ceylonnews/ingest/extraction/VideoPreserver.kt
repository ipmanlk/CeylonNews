package xyz.navinda.ceylonnews.ingest.extraction

import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import xyz.navinda.ceylonnews.ingest.discovery.UrlRules
import xyz.navinda.ceylonnews.ingest.engine.block.Video

/** One video kept out of the extractor and its marker token. */
internal data class VideoSlot(
    val token: String,
    val url: String,
    val title: String,
    val fallbackEligible: Boolean
)

/**
 * Keeps publisher videos through extraction. Readability drops iframes and
 * WordPress hides the real iframe behind a lazy placeholder or a noscript
 * fallback, so each recognised video is swapped for a prose marker before
 * extraction and restored as an iframe at the same position afterwards.
 */
internal object VideoPreserver {
    private const val MARKER_PREFIX = "cnvideomarker"

    private val lazySelector =
        "[data-src], [data-video-src], [data-video-url], [data-embed], [data-url], " +
            "[data-litespeed-src], [videoid], [data-videoid], [data-video-id], " +
            "[data-youtube-id], lite-youtube"

    fun prepare(document: Document, scopeSelector: String? = null): List<VideoSlot> {
        val slots = mutableListOf<VideoSlot>()
        val seen = mutableSetOf<String>()
        val scope = scopeSelector?.let(document::selectFirst)

        fun inScope(node: Element): Boolean =
            scope == null || node === scope || node.parents().any { it === scope }

        fun add(node: Element, raw: String, title: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return false
            if (!inScope(node)) return false
            val resolved = UrlRules.canonicalize(trimmed, document.baseUri()) ?: trimmed
            val video = Video.parse(resolved) ?: return false
            if (!seen.add(video.url)) {
                node.remove()
                return true
            }
            val displayTitle = title.trim()
            val token = "$MARKER_PREFIX${slots.size}"
            val fallbackEligible = scope != null || node.closest("article, main") != null
            val marker = document.createElement("p").apply {
                attr("data-cn-video", token)
                text("Video: ${displayTitle.ifEmpty { video.url }} $token")
            }
            val anchor = hoist(node)
            anchor.before(marker)
            node.remove()
            slots += VideoSlot(
                token = token,
                url = video.url,
                title = displayTitle,
                fallbackEligible = fallbackEligible
            )
            return true
        }

        document.select("iframe").toList().forEach { iframe ->
            val raw = firstVideoSource(
                iframe.attr("src"),
                iframe.attr("data-litespeed-src"),
                iframe.attr("data-src"),
                iframe.attr("data-video-src"),
                iframe.attr("data-video-url"),
                iframe.attr("data-embed"),
                iframe.attr("data-url")
            ) ?: return@forEach
            add(iframe, raw, iframe.attr("title"))
        }

        document.select("video").toList().forEach { video ->
            val sources = mutableListOf<String>()
            video.attr("src").takeIf(String::isNotBlank)?.let { sources += it }
            video.select("source[src]").forEach { sources += it.attr("src") }
            val raw = firstVideoSource(*sources.toTypedArray()) ?: return@forEach
            add(video, raw, video.attr("title"))
        }

        document.select(lazySelector).toList().forEach { element ->
            if (element.normalName() in setOf("iframe", "video", "source", "img")) {
                return@forEach
            }
            val raw = lazyVideoSource(element)
            if (raw != null) {
                add(element, raw, element.attr("data-title").ifBlank { element.attr("title") })
            }
        }

        document.select("noscript").toList().forEach { noscript ->
            val fragment = noscriptFragment(noscript)
            val video = fragment?.selectFirst("iframe[src], video[src], video source[src]")
            if (video == null) return@forEach
            val sources = mutableListOf(video.attr("src"))
            video.select("source[src]").forEach { sources += it.attr("src") }
            val raw = firstVideoSource(*sources.toTypedArray()) ?: return@forEach
            if (add(noscript, raw, video.attr("title"))) noscript.remove()
        }

        return slots
    }

    fun restore(fragment: Element, slots: List<VideoSlot>) {
        if (slots.isEmpty()) return
        val byToken = slots.associateBy(VideoSlot::token)
        val markerText = Regex("$MARKER_PREFIX\\d+")
        val placed = mutableSetOf<String>()
        fragment.getAllElements().toList().forEach { element ->
            val token = markerText.find(element.ownText())?.value ?: return@forEach
            val slot = byToken[token] ?: return@forEach
            element.replaceWith(videoIframe(fragment, slot))
            placed += token
        }
        // Readability may split the marker across inline nodes. Replace the
        // smallest remaining block that still carries it. A marker that did not
        // survive at all is only re-added when the video came from the article
        // itself; a page-level sidebar must never become article content.
        slots.filterNot { it.token in placed }.forEach { slot ->
            val candidate = fragment.getAllElements()
                .filter { it !== fragment && it.text().contains(slot.token) }
                .minByOrNull { it.getAllElements().size }
            if (candidate != null) {
                candidate.replaceWith(videoIframe(fragment, slot))
            } else if (slot.fallbackEligible) {
                fragment.appendChild(videoIframe(fragment, slot))
            }
        }
    }

    private fun videoIframe(root: Element, slot: VideoSlot): Element {
        val document = root.ownerDocument()
        val iframe = if (document != null) {
            document.createElement("iframe")
        } else {
            Element(org.jsoup.parser.Tag.valueOf("iframe"), root.baseUri())
        }
        iframe.attr("src", slot.url)
        if (slot.title.isNotBlank()) iframe.attr("title", slot.title)
        return iframe
    }

    private fun lazyVideoSource(element: Element): String? {
        listOf(
            "data-video-src",
            "data-video-url",
            "data-embed",
            "data-litespeed-src",
            "data-src",
            "data-url"
        ).forEach { attribute ->
            val value = element.attr(attribute).trim()
            if (value.isNotEmpty() && Video.parse(value) != null) return value
        }
        if (!isYouTubePlaceholder(element)) return null
        listOf("videoid", "data-videoid", "data-video-id", "data-youtube-id", "data-id")
            .forEach { attribute ->
                val id = element.attr(attribute).trim()
                if (isYouTubeId(id)) return "https://www.youtube.com/watch?v=$id"
            }
        return null
    }

    private fun noscriptFragment(noscript: Element): Element? {
        val markup = if (noscript.children().isEmpty()) {
            noscript.wholeText()
        } else {
            noscript.html()
        }
        if (!markup.contains('<')) return null
        return Jsoup.parseBodyFragment(markup, noscript.baseUri()).body()
    }

    private fun firstVideoSource(vararg values: String): String? {
        values.forEach { value ->
            val trimmed = value.trim()
            if (trimmed.isNotEmpty() && Video.parse(trimmed) != null) return trimmed
        }
        return null
    }

    private fun isYouTubePlaceholder(element: Element): Boolean {
        if (element.normalName() == "lite-youtube") return true
        val hint = (element.className() + " " + element.id()).lowercase()
        return hint.contains("youtube")
    }

    private fun isYouTubeId(value: String): Boolean =
        value.length == 11 && value.all { char ->
            char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char == '-' || char == '_'
        }

    private fun hoist(node: Element): Element {
        var target = node
        while (true) {
            val parent = target.parent() ?: return target
            if (!isTransparentWrapper(parent, target)) return target
            target = parent
        }
    }

    private fun isTransparentWrapper(parent: Element, target: Element): Boolean {
        if (parent.normalName() !in setOf("figure", "div", "section")) return false
        for (child: Node in parent.childNodes()) {
            if (child === target) continue
            if (child is TextNode && child.wholeText.isBlank()) continue
            if (child is Comment) continue
            if (child is Element && child.normalName() == "figcaption") continue
            return false
        }
        return true
    }
}

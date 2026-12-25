package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.nodes.Element

/**
 * Finds the paragraph, heading, list item and similar blocks the body operations
 * work on. A container that holds another text block is not itself a block, so
 * chrome rules never remove a whole article wrapper by accident.
 */
internal object TextBlocks {
    const val MAX_STEPS = 64
    const val MEDIA_SELECTOR = "img, iframe, video, source, audio, embed, object"
    val MEDIA_TAGS = setOf("img", "iframe", "video", "source", "audio", "embed", "object")
    val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

    private val BLOCK_TAGS = setOf(
        "p", "div", "section", "article", "main", "header", "footer", "aside", "figure",
        "figcaption", "blockquote", "table", "ul", "ol", "li", "dl", "dt", "dd", "pre",
        "h1", "h2", "h3", "h4", "h5", "h6"
    )
    private const val EMPTY_KEEP_SELECTOR = "$MEDIA_SELECTOR, table, hr"

    fun first(root: Element): Element? = firstOf(root)

    fun last(root: Element): Element? = lastOf(root)

    /** Every block in document order, without containers that hold another block. */
    fun all(root: Element): List<Element> {
        val blocks = mutableListOf<Element>()
        collect(root, blocks)
        return blocks
    }

    fun hasOther(root: Element, block: Element): Boolean =
        all(root).size > 1 || (block !== root && root.text().length > block.text().length)

    /** Drops wrappers left behind by a removed block, keeping media and rules. */
    fun removeEmpty(root: Element) {
        root.select("p, div, span, section, article, header, main, figcaption, li")
            .toList()
            .forEach { element ->
                if (element.text().isBlank() && element.selectFirst(EMPTY_KEEP_SELECTOR) == null) {
                    element.remove()
                }
            }
    }

    private fun isBlock(element: Element): Boolean {
        if (element.normalName() !in BLOCK_TAGS) return false
        if (element.text().isBlank()) return false
        return element.children().none { child ->
            child.normalName() in BLOCK_TAGS && child.text().isNotBlank()
        }
    }

    private fun firstOf(container: Element): Element? {
        if (container.normalName() in MEDIA_TAGS) return null
        for (child in container.children()) {
            firstOf(child)?.let { return it }
        }
        return container.takeIf { isBlock(it) }
    }

    private fun lastOf(container: Element): Element? {
        if (container.normalName() in MEDIA_TAGS) return null
        for (child in container.children().reversed()) {
            lastOf(child)?.let { return it }
        }
        return container.takeIf { isBlock(it) }
    }

    private fun collect(container: Element, blocks: MutableList<Element>) {
        if (container.normalName() in MEDIA_TAGS) return
        for (child in container.children()) collect(child, blocks)
        if (isBlock(container)) blocks.add(container)
    }
}

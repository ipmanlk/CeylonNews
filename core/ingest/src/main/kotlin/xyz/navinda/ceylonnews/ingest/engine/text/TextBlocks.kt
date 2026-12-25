package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Tag

/**
 * Finds the paragraph, heading, list item and similar blocks the body operations
 * work on. A container that holds another text block is not itself a block, so
 * chrome rules never remove a whole article wrapper by accident. Text a publisher
 * writes as lines between breaks, with no paragraph tags, is wrapped into blocks
 * first.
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

    private val WRAPPABLE = setOf(
        "body", "div", "section", "article", "main", "header", "footer", "aside",
        "figure", "blockquote", "li", "dd", "dt", "figcaption", "td", "th"
    )

    /** Wraps loose lines of text in paragraphs, splitting at two or more breaks. */
    fun wrapLoose(root: Element) {
        wrap(root)
    }

    /** Whether the element holds another text block rather than being one. */
    fun holdsBlocks(element: Element): Boolean = element.children().any { child ->
        child.normalName() in BLOCK_TAGS && child.text().isNotBlank()
    }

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
        return !holdsBlocks(element)
    }

    private fun wrap(container: Element) {
        wrapRuns(container)
        for (child in container.children().toList()) {
            if (child.normalName() in WRAPPABLE) wrap(child)
        }
    }

    private fun wrapRuns(container: Element) {
        val nodes = container.childNodes().toList()
        var index = 0
        while (index < nodes.size) {
            if (!isLoose(nodes[index])) {
                index++
                continue
            }
            val run = mutableListOf<Node>()
            while (index < nodes.size && isLoose(nodes[index])) {
                if (isBreak(nodes[index]) && hasSecondBreak(nodes, index)) break
                run += nodes[index]
                index++
            }
            if (index < nodes.size && isBreak(nodes[index])) {
                var look = index
                while (look < nodes.size && (isBlank(nodes[look]) || isBreak(nodes[look]))) look++
                nodes.subList(index, look).forEach { it.remove() }
                index = look
            }
            wrapRun(run)
        }
    }

    private fun wrapRun(run: MutableList<Node>) {
        while (run.isNotEmpty() && isBlankOrBreak(run.first())) run.removeAt(0)
        while (run.isNotEmpty() && isBlankOrBreak(run.last())) run.removeAt(run.size - 1)
        if (run.isEmpty() || !hasContent(run)) return
        val paragraph = Element(Tag.valueOf("p"), "")
        run.first().before(paragraph)
        run.forEach { paragraph.appendChild(it) }
    }

    private fun isLoose(node: Node): Boolean = when (node) {
        is TextNode -> true
        is Element -> node.normalName() !in BLOCK_TAGS
        else -> false
    }

    private fun isBreak(node: Node): Boolean =
        node is Element && node.normalName() == "br"

    private fun isBlank(node: Node): Boolean =
        node is TextNode && node.text().isBlank()

    private fun isBlankOrBreak(node: Node): Boolean = isBlank(node) || isBreak(node)

    private fun hasSecondBreak(nodes: List<Node>, index: Int): Boolean {
        var look = index + 1
        while (look < nodes.size && isBlank(nodes[look])) look++
        return look < nodes.size && isBreak(nodes[look])
    }

    private fun hasContent(nodes: List<Node>): Boolean = nodes.any { node ->
        when (node) {
            is TextNode -> node.text().isNotBlank()

            is Element -> node.normalName() == "br" || node.text().isNotBlank() ||
                node.selectFirst(MEDIA_SELECTOR) != null

            else -> false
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

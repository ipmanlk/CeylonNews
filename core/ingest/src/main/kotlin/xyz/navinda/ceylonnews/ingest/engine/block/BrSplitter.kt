package xyz.navinda.ceylonnews.ingest.engine.block

import org.jsoup.nodes.Comment
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Tag

/**
 * Turns two or more breaks between paragraphs into sibling blocks, so a body written
 * with double breaks reaches the block steps as separate paragraphs.
 */
internal object BrSplitter {
    private val SPLIT_TAGS = setOf(
        "p", "div", "section", "article", "blockquote", "figcaption", "dd", "dt",
        "td", "th", "li", "h1", "h2", "h3", "h4", "h5", "h6"
    )

    private const val CONTENT_SELECTOR =
        "img, iframe, video, source, audio, embed, object, table, hr"

    fun split(root: Element, tick: () -> Unit) {
        splitChildren(root, tick)
        val segments = segments(root.childNodes().toList(), tick)
        if (segments.size <= 1) return
        root.childNodes().toList().forEach(Node::remove)
        for (segment in segments) {
            tick()
            val paragraph = Element(Tag.valueOf("p"), root.baseUri())
            segment.forEach { paragraph.appendChild(it) }
            root.appendChild(paragraph)
        }
    }

    private fun splitChildren(element: Element, tick: () -> Unit) {
        element.children().toList().forEach { child ->
            splitChildren(child, tick)
            if (child.normalName() in SPLIT_TAGS) splitBlock(child, tick)
        }
    }

    private fun splitBlock(element: Element, tick: () -> Unit) {
        val segments = segments(element.childNodes().toList(), tick)
        if (segments.size <= 1) return
        val copies = segments.map { segment ->
            tick()
            val copy = element.clone().empty()
            segment.forEach { copy.appendChild(it) }
            copy
        }
        copies.forEach { copy -> element.before(copy) }
        element.remove()
    }

    private fun segments(nodes: List<Node>, tick: () -> Unit): List<List<Node>> {
        val output = mutableListOf<List<Node>>()
        var current = mutableListOf<Node>()
        var index = 0
        while (index < nodes.size) {
            tick()
            val node = nodes[index]
            if (isBreak(node)) {
                var look = index
                var breaks = 0
                while (look < nodes.size) {
                    val candidate = nodes[look]
                    when {
                        isBreak(candidate) -> {
                            breaks++
                            look++
                        }

                        isBlank(candidate) || candidate is Comment -> look++

                        else -> break
                    }
                }
                if (breaks >= 2) {
                    trim(current)
                    if (hasContent(current)) output += current
                    current = mutableListOf()
                    index = look
                    continue
                }
            }
            current += node
            index++
        }
        trim(current)
        if (hasContent(current)) output += current
        return output
    }

    private fun trim(nodes: MutableList<Node>) {
        while (nodes.isNotEmpty() && isBlankOrBreak(nodes.first())) nodes.removeAt(0)
        while (nodes.isNotEmpty() && isBlankOrBreak(nodes.last())) {
            nodes.removeAt(nodes.size - 1)
        }
    }

    private fun isBreak(node: Node): Boolean =
        node is Element && node.normalName() == "br"

    private fun isBlank(node: Node): Boolean =
        node is TextNode && node.isBlank

    private fun isBlankOrBreak(node: Node): Boolean =
        isBlank(node) || isBreak(node) || node is Comment

    private fun hasContent(nodes: List<Node>): Boolean = nodes.any { node ->
        when (node) {
            is TextNode -> !node.isBlank

            is Element -> node.normalName() != "br" &&
                (node.text().isNotBlank() || node.selectFirst(CONTENT_SELECTOR) != null)

            else -> false
        }
    }
}

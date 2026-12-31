package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * One text block's visible text, together with where every character came from.
 * A pattern runs over the block as a whole, so anchors and matches that cross a
 * link or bold span behave like the reader's text; a match is then cut from the
 * nodes that hold it, leaving the formatting, links and images around it.
 */
internal class BlockText private constructor(val text: String, val refs: List<Ref>) {
    /** One visible character: a text node and its raw range, or a break element. */
    data class Ref(val node: Node, val rawStart: Int, val rawEnd: Int)

    companion object {
        private const val ZERO_WIDTH = "\u200B\u2060\uFEFF\u180E"

        fun of(block: Element): BlockText {
            val builder = StringBuilder()
            val refs = mutableListOf<Ref>()
            var pending: Ref? = null
            for (node in pieces(block)) {
                when (node) {
                    is TextNode -> {
                        val raw = node.getWholeText()
                        var index = 0
                        while (index < raw.length) {
                            val character = raw[index]
                            if (character in ZERO_WIDTH) {
                                index++
                                continue
                            }
                            if (character.isWhitespace() || character == '\u00A0') {
                                val start = index
                                while (index < raw.length &&
                                    (raw[index].isWhitespace() || raw[index] == '\u00A0')
                                ) {
                                    index++
                                }
                                if (builder.isNotEmpty()) pending = Ref(node, start, index)
                                continue
                            }
                            pending?.let {
                                refs += it
                                builder.append(' ')
                                pending = null
                            }
                            builder.append(character)
                            refs += Ref(node, index, index + 1)
                            index++
                        }
                    }

                    is Element -> if (node.normalName() == "br") pending = Ref(node, 0, 0)

                    else -> Unit
                }
            }
            return BlockText(builder.toString(), refs)
        }

        private fun pieces(element: Element): List<Node> {
            val nodes = mutableListOf<Node>()
            fun walk(node: Node) {
                when (node) {
                    is TextNode -> nodes.add(node)

                    is Element ->
                        if (node.normalName() == "br") {
                            nodes.add(node)
                        } else {
                            node.childNodes().forEach(::walk)
                        }

                    else -> Unit
                }
            }
            walk(element)
            return nodes
        }
    }
}

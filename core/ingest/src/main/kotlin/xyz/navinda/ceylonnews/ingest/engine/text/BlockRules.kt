package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.recipe.BlockOp
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Replacement

/**
 * Runs a step list on one text block. `drop_if` and `drop_words` remove the block;
 * `cut` and `replace` change only the matching text, so links, images and the
 * formatting around it stay in place.
 */
internal object BlockRules {
    private const val MAX_PASSES = 24

    /** Applies the steps until the block stops changing; true when it changed at all. */
    fun applyRepeated(block: Element, ops: List<BlockOp>, words: WordTable): Boolean {
        var changed = false
        repeat(MAX_PASSES) {
            if (!applyOnce(block, ops, words)) return changed
            changed = true
            if (block.parent() == null) return true
        }
        return changed
    }

    private fun applyOnce(block: Element, ops: List<BlockOp>, words: WordTable): Boolean {
        for (op in ops) {
            op.dropIf?.let { pattern ->
                if (matches(pattern, TextFormat.normalize(block.text()))) {
                    block.remove()
                    return true
                }
            }
            op.dropWords?.let { name ->
                if (matchesPhrase(words, name, TextFormat.normalize(block.text()))) {
                    block.remove()
                    return true
                }
            }
            op.cut?.let { pattern ->
                if (cut(block, pattern)) return true
            }
            op.replace?.let { changes ->
                if (replace(block, changes)) return true
            }
        }
        return false
    }

    private fun matches(pattern: RecipePattern, text: String): Boolean {
        val compiled = Patterns.compile(pattern) ?: return false
        return runCatching { compiled.matcher(text).find() }.getOrDefault(false)
    }

    private fun matchesPhrase(words: WordTable, name: String, text: String): Boolean {
        val phrases = words.phrases[name].orEmpty()
        return phrases.any { phrase -> matches(RecipePattern(phrase), text) }
    }

    private fun cut(block: Element, pattern: RecipePattern): Boolean {
        var changed = false
        for (node in textNodes(block)) {
            val text = node.getWholeText()
            val next = Patterns.replace(pattern, "", text)
            if (next != text) {
                changed = true
                if (next.isBlank()) node.remove() else node.text(next)
            }
        }
        return changed
    }

    private fun replace(
        block: Element,
        changes: List<Replacement>
    ): Boolean {
        var changed = false
        for (node in textNodes(block)) {
            var text = node.getWholeText()
            for (change in changes) {
                text = Patterns.replace(change.pattern, change.text, text)
            }
            if (text != node.getWholeText()) {
                changed = true
                if (text.isBlank()) node.remove() else node.text(text)
            }
        }
        return changed
    }

    private fun textNodes(element: Element): List<TextNode> {
        val nodes = mutableListOf<TextNode>()
        fun walk(node: Node) {
            when (node) {
                is TextNode -> nodes += node
                is Element -> node.childNodes().forEach(::walk)
                else -> Unit
            }
        }
        walk(element)
        return nodes
    }
}

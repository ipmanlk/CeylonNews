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
 * `cut` and `replace` read the block's whole text, so anchors and matches that
 * cross a link or bold span work, and change only the matching text. Links, images
 * and the formatting around it stay in place.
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
                if (change(block, pattern, "")) return true
            }
            op.replace?.let { changes ->
                var changed = false
                for (change in changes) {
                    if (change(block, change.pattern, change.text)) changed = true
                }
                if (changed) return true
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

    /** Replaces every non-empty match of one pattern, from the end of the block back. */
    private fun change(block: Element, pattern: RecipePattern, replacement: String): Boolean {
        val compiled = Patterns.compile(pattern) ?: return false
        val mapped = BlockText.of(block)
        val matcher = compiled.matcher(mapped.text)
        val edits = mutableListOf<Edit>()
        while (runCatching { matcher.find() }.getOrDefault(false)) {
            val start = matcher.start()
            val end = matcher.end()
            if (start == end) continue
            val value = expand(matcher, replacement)
            if (value == mapped.text.substring(start, end)) continue
            edits += Edit(start, end, value)
        }
        if (edits.isEmpty()) return false
        for (edit in edits.asReversed()) applyEdit(mapped, edit)
        return true
    }

    private fun applyEdit(mapped: BlockText, edit: Edit) {
        val spans = coverageOf(mapped, edit)
        val first = spans.first()
        val last = spans.last()
        if (first.node is TextNode) {
            val raw = first.node.getWholeText()
            val prefix = raw.substring(0, first.start.coerceAtMost(raw.length))
            val text = if (first.node === last.node) {
                val suffix = raw.substring(last.end.coerceAtMost(raw.length))
                prefix + edit.replacement + suffix
            } else {
                prefix + edit.replacement
            }
            setText(first.node, text)
        } else if (edit.replacement.isNotEmpty()) {
            first.node.before(TextNode(edit.replacement))
        }
        for (entry in spans) {
            val node = entry.node
            if (node === first.node) continue
            when (node) {
                is TextNode -> {
                    val raw = node.getWholeText()
                    val text = if (node === last.node) {
                        raw.substring(entry.end.coerceAtMost(raw.length))
                    } else {
                        ""
                    }
                    setText(node, text)
                }

                is Element -> node.remove()
            }
        }
    }

    private fun coverageOf(block: BlockText, edit: Edit): List<Coverage> {
        val covered = mutableListOf<Coverage>()
        for (index in edit.start until edit.end) {
            val ref = block.refs[index]
            val existing = covered.lastOrNull()
            if (existing != null && existing.node === ref.node) {
                covered[covered.size - 1] = existing.copy(end = maxOf(existing.end, ref.rawEnd))
            } else {
                covered += Coverage(ref.node, ref.rawStart, ref.rawEnd)
            }
        }
        return covered
    }

    private fun setText(node: TextNode, text: String) {
        if (text.isBlank()) node.remove() else node.text(text)
    }

    /** Expands `$1` style groups and backslash escapes in a replacement. */
    private fun expand(matcher: com.google.re2j.Matcher, replacement: String): String {
        if (replacement.indexOf('\\') < 0 && replacement.indexOf('$') < 0) return replacement
        val out = StringBuilder()
        var index = 0
        while (index < replacement.length) {
            val character = replacement[index]
            if (character == '\\' && index + 1 < replacement.length) {
                out.append(replacement[index + 1])
                index += 2
                continue
            }
            if (character == '$' && index + 1 < replacement.length) {
                var look = index + 1
                var group = 0
                var digits = 0
                while (look < replacement.length && replacement[look].isDigit() && digits < 9) {
                    group = group * 10 + (replacement[look] - '0')
                    look++
                    digits++
                }
                if (digits > 0 && group <= matcher.groupCount()) {
                    out.append(matcher.group(group).orEmpty())
                    index = look
                    continue
                }
            }
            out.append(character)
            index++
        }
        return out.toString()
    }

    private data class Edit(val start: Int, val end: Int, val replacement: String)

    private data class Coverage(val node: Node, val start: Int, val end: Int)
}

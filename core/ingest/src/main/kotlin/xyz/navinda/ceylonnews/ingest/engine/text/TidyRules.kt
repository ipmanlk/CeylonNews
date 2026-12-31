package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Tidy

/**
 * The five `tidy` switches. The rules are built into the app, but every phrase they
 * test comes from the language table: date labels, promotional words, tag words and
 * legal words.
 */
internal object TidyRules {
    private const val MAX_STEPS = 32
    private const val MAX_SHORT_LABEL = 80
    private const val MAX_PROMO = 240
    private const val MAX_LINK_BLOCK = 300
    private const val MAX_FOOTER = 400
    private const val TAGS = "tags"
    private const val LEGAL = "legal"
    private const val META_SEPARATORS = " |\u2022\u00b7-\u2013\u2014:,;"

    fun apply(root: Element, tidy: Tidy, words: WordTable, title: String) {
        val vocabulary = DateVocabulary(words)
        if (tidy.repeatedTitle || tidy.sectionLabel || tidy.dateLines) {
            for (step in 0 until MAX_STEPS) {
                var changed = false
                if (tidy.repeatedTitle && repeatedTitleOnce(root, title, vocabulary)) changed = true
                if (tidy.sectionLabel && sectionLabelOnce(root, words)) changed = true
                if (tidy.dateLines && DateLines.leadingOnce(root, vocabulary)) changed = true
                if (!changed) break
            }
        }
        if (tidy.trailingLinks || tidy.dateLines || tidy.legalFooter) {
            for (step in 0 until MAX_STEPS) {
                var changed = false
                if (tidy.trailingLinks && trailingLinksOnce(root, words)) changed = true
                if (tidy.dateLines && DateLines.trailingOnce(root, vocabulary)) changed = true
                if (tidy.legalFooter && legalFooterOnce(root, words, root)) changed = true
                if (!changed) break
            }
        }
        TextBlocks.removeEmpty(root)
    }

    /**
     * The title at the top, on its own or followed by a publication line in the
     * same block. It stays when no other block holds the article text.
     */
    private fun repeatedTitleOnce(
        root: Element,
        title: String,
        vocabulary: DateVocabulary
    ): Boolean {
        if (title.isBlank()) return false
        val wanted = TextFormat.normalize(title)
        val block = TextBlocks.first(root) ?: return false
        val text = TextFormat.normalize(block.text())
        if (text == wanted) {
            if (!TextBlocks.hasOther(root, block)) return false
            block.remove()
            return true
        }
        if (!text.startsWith(wanted)) return false
        val afterTitle = text.substring(wanted.length)
        val separators = afterTitle.takeWhile { it in META_SEPARATORS }
        val rest = afterTitle.substring(separators.length)
        if (rest.isBlank()) return false
        if (vocabulary.isDateLine(rest)) {
            if (!TextBlocks.hasOther(root, block)) return false
            block.remove()
            return true
        }
        val end = vocabulary.leadingEnd(rest) ?: return false
        LeadingText.cut(block, wanted.length + separators.length + end)
        return true
    }

    /** A short linked label above the text, such as a category name. */
    private fun sectionLabelOnce(root: Element, words: WordTable): Boolean {
        val block = TextBlocks.first(root) ?: return false
        val text = TextFormat.normalize(block.text())
        if (text.length > MAX_SHORT_LABEL) return false
        if (TextFormat.hasSentenceEnd(text, words.sentenceEnds)) return false
        val anchor = block.selectFirst("a[href]") ?: return false
        val wholeBlockLink = TextFormat.normalize(anchor.text()) == text
        val heading = block.normalName() in TextBlocks.HEADING_TAGS
        if (!heading && !wholeBlockLink) return false
        if (!TextBlocks.hasOther(root, block)) return false
        block.remove()
        return true
    }

    /**
     * A block of only links at the end: a tag label, a row of navigation links or a
     * related-story headline. A linked heading goes with its card image.
     */
    private fun trailingLinksOnce(root: Element, words: WordTable): Boolean {
        val block = TextBlocks.last(root) ?: return false
        val target = listContainer(block)
        val text = TextFormat.normalize(target.text())
        val tagged = text.length <= MAX_LINK_BLOCK &&
            target.selectFirst("a[href]") != null &&
            phraseMatches(words, TAGS, text)
        val linkBlock = isLinkBlock(target, text, words)
        val linkedHeading = isLinkedHeading(target, text)
        if (!tagged && !linkBlock && !linkedHeading) return false
        val card = if (linkedHeading) linkedCard(target) else target
        card.remove()
        return true
    }

    private fun isLinkBlock(block: Element, text: String, words: WordTable): Boolean {
        if (text.isEmpty() || text.length > MAX_LINK_BLOCK) return false
        if (TextFormat.hasSentenceEnd(text, words.sentenceEnds)) return false
        val anchors = block.select("a[href]").size
        val list = block.normalName() in setOf("ul", "ol", "nav")
        if (anchors < 2 && !list) return false
        return linkShare(block) >= 0.5
    }

    private fun isLinkedHeading(block: Element, text: String): Boolean {
        if (block.normalName() !in TextBlocks.HEADING_TAGS) return false
        if (text.isEmpty() || text.length > MAX_PROMO) return false
        val anchors = block.select("a[href]")
        if (anchors.size != 1) return false
        val anchor = anchors[0]
        return TextFormat.normalize(anchor.text()) == text
    }

    private fun listContainer(block: Element): Element {
        if (block.normalName() != "li") return block
        val list = block.parents().firstOrNull { it.normalName() in setOf("ul", "ol") }
            ?: return block
        return if (list.select("a[href]").size >= 2) list else block
    }

    /** A related-story heading takes its card container with it. */
    private fun linkedCard(block: Element): Element {
        val parent = block.parent() ?: return block
        val sameText = TextFormat.normalize(parent.text()) == TextFormat.normalize(block.text())
        return if (sameText && parent.selectFirst("img") != null) parent else block
    }

    /**
     * Removes copyright lines and the footer wrapper that holds them. Only a real
     * text block is removed; a wrapper is entered instead, so a whole article with
     * a legal notice on its last line keeps the article. Article prose that merely
     * mentions copyright stays because the phrase needs the full form.
     */
    private fun legalFooterOnce(container: Element, words: WordTable, root: Element): Boolean {
        var removed = false
        while (true) {
            val last = container.children().lastOrNull() ?: break
            if (last.normalName() in TextBlocks.MEDIA_TAGS) break
            val text = TextFormat.normalize(last.text())
            if (text.isBlank()) {
                if (last.selectFirst(TextBlocks.MEDIA_SELECTOR) != null) break
                last.remove()
                removed = true
                continue
            }
            if (isLegalBlock(last, text, words) && last.text().length < container.text().length) {
                last.remove()
                removed = true
                continue
            }
            if (TextBlocks.holdsBlocks(last) && legalFooterOnce(last, words, root)) {
                removed = true
                if (isFooterWrapper(last, root)) last.remove()
                continue
            }
            break
        }
        return removed
    }

    private fun isLegalBlock(element: Element, text: String, words: WordTable): Boolean {
        if (TextBlocks.holdsBlocks(element)) return false
        if (element.selectFirst(TextBlocks.MEDIA_SELECTOR) != null) return false
        return phraseMatches(words, LEGAL, text)
    }

    /** A wrapper left holding only footer-sized material after its legal line went. */
    private fun isFooterWrapper(element: Element, root: Element): Boolean {
        if (element.selectFirst(TextBlocks.MEDIA_SELECTOR) != null) return false
        val text = TextFormat.normalize(element.text())
        if (text.isEmpty()) return true
        if (text.length > MAX_FOOTER) return false
        return text.length * 2 <= TextFormat.normalize(root.text()).length
    }

    private fun phraseMatches(words: WordTable, name: String, text: String): Boolean =
        words.phrases[name].orEmpty().any { phrase ->
            val compiled = Patterns.compile(RecipePattern(phrase)) ?: return@any false
            runCatching { compiled.matcher(text).find() }.getOrDefault(false)
        }

    /** The share of visible text inside anchor tags, 0..1. */
    private fun linkShare(element: Element): Double {
        var total = 0
        var linked = 0
        fun walk(node: Node, inLink: Boolean) {
            when (node) {
                is TextNode -> {
                    val text = node.text().trim()
                    if (text.isEmpty()) return
                    val length = TextFormat.length(text)
                    total += length
                    if (inLink) linked += length
                }

                is Element -> {
                    if (node.normalName() == "script" || node.normalName() == "style") return
                    val next = inLink || node.normalName() == "a"
                    node.childNodes().forEach { walk(it, next) }
                }

                else -> node.childNodes().forEach { walk(it, inLink) }
            }
        }
        walk(element, false)
        return if (total == 0) 1.0 else linked.toDouble() / total.toDouble()
    }
}

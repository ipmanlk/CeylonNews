package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.recipe.BlockOp
import xyz.navinda.ceylonnews.ingest.recipe.Clean

/**
 * Runs a recipe's `clean` block over one body. The body is parsed once; selectors,
 * class words, block steps and the tidy switches all work on that tree, and the
 * result is sanitised before it leaves.
 */
object BodyCleaner {
    private const val UNSAFE_SELECTOR =
        "script, style, noscript, template, nav, footer, aside, form"

    fun clean(
        bodyHtml: String,
        clean: Clean,
        words: WordTable,
        title: String = "",
        baseUrl: String = ""
    ): CleanResult {
        val document = Jsoup.parseBodyFragment(bodyHtml, baseUrl)
        val root = document.body()
        root.select(UNSAFE_SELECTOR).remove()
        val before = TextFormat.length(TextFormat.normalize(root.text()))
        val skips = mutableListOf<Skip>()

        removeSelectors(root, clean.remove)
        RemoveWords.apply(root, clean.removeWords, skips)
        TextBlocks.wrapLoose(root)
        if (clean.leading.isNotEmpty()) applyFromTop(root, clean.leading, words)
        if (clean.trailing.isNotEmpty()) applyFromBottom(root, clean.trailing, words)
        if (clean.anywhere.isNotEmpty()) applyEverywhere(root, clean.anywhere, words)
        TidyRules.apply(root, clean.tidy, words, title)

        val safe = Jsoup.clean(root.html(), baseUrl, SafeHtml.LIST).trim()
        val text = TextFormat.normalize(Jsoup.parseBodyFragment(safe).text())
        val after = TextFormat.length(text)
        return CleanResult(safe, text, skips, before, after)
    }

    private fun removeSelectors(root: Element, selectors: List<String>) {
        for (selector in selectors) {
            runCatching { root.select(selector).remove() }
        }
    }

    /**
     * Steps from the top, one block at a time, until a block is left unchanged.
     * Each block is held stable before the next one is tried.
     */
    private fun applyFromTop(root: Element, ops: List<BlockOp>, words: WordTable) {
        repeat(TextBlocks.MAX_STEPS) {
            val block = TextBlocks.first(root) ?: return
            if (!BlockRules.applyRepeated(block, ops, words)) return
        }
    }

    private fun applyFromBottom(root: Element, ops: List<BlockOp>, words: WordTable) {
        repeat(TextBlocks.MAX_STEPS) {
            val block = TextBlocks.last(root) ?: return
            if (!BlockRules.applyRepeated(block, ops, words)) return
        }
    }

    private fun applyEverywhere(root: Element, ops: List<BlockOp>, words: WordTable) {
        for (block in TextBlocks.all(root)) {
            if (block.parent() != null) BlockRules.applyRepeated(block, ops, words)
        }
    }
}

package xyz.navinda.ceylonnews.ingest.engine.block

import com.google.re2j.Pattern
import xyz.navinda.ceylonnews.ingest.clean.ArticleBlockConverter
import xyz.navinda.ceylonnews.ingest.clean.ArticleContentBlock
import xyz.navinda.ceylonnews.ingest.clean.ArticleImageCounter
import xyz.navinda.ceylonnews.ingest.clean.ArticleSpan
import xyz.navinda.ceylonnews.ingest.clean.Text
import xyz.navinda.ceylonnews.ingest.engine.text.TextFormat
import xyz.navinda.ceylonnews.ingest.recipe.Quality

/** Decides whether one cleaned body is a real article under the merged quality rules. */
internal object ArticleQuality {
    fun passes(
        quality: Quality,
        readable: Boolean,
        blocks: List<ArticleContentBlock>,
        text: String,
        cleanedHtml: String,
        sentenceEnds: List<String>,
        phrasePatterns: Map<String, List<Pattern?>>,
        tick: () -> Unit
    ): Boolean = failureReason(
        quality,
        readable,
        blocks,
        text,
        cleanedHtml,
        sentenceEnds,
        phrasePatterns,
        tick
    ) == null

    fun failureReason(
        quality: Quality,
        readable: Boolean,
        blocks: List<ArticleContentBlock>,
        text: String,
        cleanedHtml: String,
        sentenceEnds: List<String>,
        phrasePatterns: Map<String, List<Pattern?>>,
        tick: () -> Unit
    ): String? {
        tick()
        val credited = creditedLength(text, blocks, quality)
        val minimum = if (readable) quality.minChars else quality.minCharsSelected
        if (credited < minimum) return "short"
        tick()
        if (Text.linkDensity(cleanedHtml) > quality.maxLinkShare) return "link_share"
        if (quality.needsSentence && !TextFormat.hasSentenceEnd(text, sentenceEnds)) {
            return "no_sentence"
        }
        return if (phrasesPass(quality, blocks, phrasePatterns, tick)) null else "phrases"
    }

    fun creditedLength(
        text: String,
        blocks: List<ArticleContentBlock>,
        quality: Quality
    ): Int {
        val letters = text.codePointCount(0, text.length)
        val images = ArticleImageCounter.substantiveCount(blocks) * quality.imageCredit
        val embeds = ArticleBlockConverter.embedCount(blocks) * quality.embedCredit
        return letters + images + embeds
    }

    private fun phrasesPass(
        quality: Quality,
        blocks: List<ArticleContentBlock>,
        phrasePatterns: Map<String, List<Pattern?>>,
        tick: () -> Unit
    ): Boolean {
        val patterns = phrasePatterns[quality.maxPhrases.list].orEmpty()
        if (patterns.isEmpty()) return true
        val texts = blockTexts(blocks)
        var matched = 0
        for (pattern in patterns) {
            tick()
            if (pattern == null) continue
            val found = texts.any { value ->
                runCatching { pattern.matcher(value).find() }.getOrDefault(false)
            }
            if (found) {
                matched++
                if (matched > quality.maxPhrases.max) return false
            }
        }
        return true
    }

    private fun blockTexts(blocks: List<ArticleContentBlock>): List<String> {
        val output = mutableListOf<String>()
        collectTexts(blocks, output)
        return output
    }

    private fun collectTexts(
        blocks: List<ArticleContentBlock>,
        output: MutableList<String>
    ) {
        for (block in blocks) {
            when (block) {
                is ArticleContentBlock.Paragraph -> output += spanText(block.spans)

                is ArticleContentBlock.Heading -> output += spanText(block.spans)

                is ArticleContentBlock.Image ->
                    block.caption?.let { output += spanText(it) }

                is ArticleContentBlock.ListBlock -> block.items.forEach { collectTexts(it, output) }

                is ArticleContentBlock.Quote -> collectTexts(block.blocks, output)

                is ArticleContentBlock.Table -> {
                    block.header?.let { output += rowText(it) }
                    block.rows.forEach { output += rowText(it) }
                }

                is ArticleContentBlock.Embed -> output += block.title

                ArticleContentBlock.Divider -> Unit
            }
        }
    }

    private fun spanText(spans: List<ArticleSpan>): String =
        spans.joinToString(" ") { it.text }

    private fun rowText(cells: List<List<ArticleSpan>>): String =
        cells.joinToString(" ") { spanText(it) }
}

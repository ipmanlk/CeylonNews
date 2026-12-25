package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.nodes.Element

/**
 * The `date_lines` tidy switch. A block that holds only a date or a published
 * label with a date is removed from either end. A date glued to the start of the
 * first paragraph is cut away, leaving the prose and its formatting.
 */
internal object DateLines {
    /** Removes or cuts one leading date; true when the body changed. */
    fun leadingOnce(root: Element, vocabulary: DateVocabulary): Boolean {
        val block = TextBlocks.first(root) ?: return false
        val text = TextFormat.normalize(block.text())
        if (vocabulary.isDateLine(text)) {
            if (!TextBlocks.hasOther(root, block)) return false
            block.remove()
            return true
        }
        val end = vocabulary.leadingEnd(text) ?: return false
        LeadingText.cut(block, end)
        return true
    }

    /** Removes one trailing date line; true when the body changed. */
    fun trailingOnce(root: Element, vocabulary: DateVocabulary): Boolean {
        val block = TextBlocks.last(root) ?: return false
        val text = TextFormat.normalize(block.text())
        if (!vocabulary.isDateLine(text)) return false
        if (!TextBlocks.hasOther(root, block)) return false
        block.remove()
        return true
    }
}

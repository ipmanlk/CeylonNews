package xyz.navinda.ceylonnews.ingest.clean

import org.jsoup.nodes.Element
import xyz.navinda.ceylonnews.ingest.engine.text.Text

/**
 * Removes the leading and trailing publisher chrome that survives extraction:
 * duplicate titles, section kickers, published dates, newsletter prompts, link
 * lists and footers whose original tags were lost. The rules only touch blocks
 * at the start or end of the body, so ordinary article prose is left alone.
 */
internal object ArticleChrome {
    private val publishedLine = Regex(
        "(?i)^(?:published|posted|updated|last\\s+updated|first\\s+published)\\s*" +
            "(?:on|at)?\\s*[:•·|-]?\\s*(.+)$"
    )
    private val monthName =
        "(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|" +
            "aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?|" +
            "ජනවාරි|පෙබරවාරි|මාර්තු|අප්‍රේල්|මැයි|ජූනි|ජූලි|අගෝස්තු|සැප්තැම්බර්|" +
            "ඔක්තෝබර්|නොවැම්බර්|දෙසැම්බර්|" +
            "ஜனவரி|பிப்ரவரி|மார்ச்|ஏப்ரல்|மே|ஜூன்|ஜூலை|ஆகஸ்ட்|செப்டம்பர்|அக்டோபர்|" +
            "நவம்பர்|டிசம்பர்)"
    private val leadingDate = Regex(
        "(?i)^(?:$monthName\\s+\\d{1,2},?\\s+\\d{2,4}|" +
            "\\d{1,2}\\s+$monthName,?\\s+\\d{2,4}|" +
            "\\d{4}\\s+$monthName\\s+\\d{1,2}|" +
            "\\d{1,4}[-/.]\\d{1,2}[-/.]\\d{1,4}|" +
            "\\d{1,2}\\s+\\d{1,2}\\s+\\d{4})" +
            "(?:\\s*[|,–—-]?\\s*(?:ප\\.ව\\.|පෙ\\.ව\\.|பி\\.ப\\.|மு\\.ப\\.)?\\s*" +
            "\\d{1,2}:\\d{2}(?:\\s*[ap]\\.?m\\.?)?)?"
    )

    /** A date, with optional clock, that opens a line or a chrome prefix. */
    internal val dateAtStart = Regex(
        "^[\\s,.\\-/()|]*" + leadingDate.pattern.removePrefix("(?i)^") +
            "[\\s,.\\-/()|:]*",
        RegexOption.IGNORE_CASE
    )

    private val trailingTags = Regex(
        "(?i)^(?:tags?|tagged|labels?|categories|topics)\\s*[:•·|–—-]"
    )
    private const val META_SEPARATORS = " |•·-–—:,"
    private val dateOnlyLine = Regex(
        "(?i)^(?:" +
            "$monthName\\s+\\d{1,2},?\\s+\\d{2,4}|" +
            "\\d{1,2}\\s+$monthName,?\\s+\\d{2,4}|" +
            "\\d{4}\\s+$monthName\\s+\\d{1,2}|" +
            "\\d{1,4}[-/.]\\d{1,2}[-/.]\\d{1,4}|" +
            "\\d{1,2}\\s+\\d{1,2}\\s+\\d{4}" +
            ")(?:\\s*,?\\s*\\d{1,2}:\\d{2}(?:\\s*[ap]m)?)?$"
    )
    private val relativeLine = Regex(
        "(?i)^(?:" +
            "just\\s+now|(?:an?|\\d+)\\s+(?:second|sec|minute|min|hour|hr|day|week|" +
            "month|year)s?\\s+ago|" +
            "\\d+\\s+(?:තත්පර|මිනිත්තු|පැය|දින|සති|මාස|වසර)\\s+කට\\s+පෙර|" +
            "\\d+\\s+(?:நிமிடங்கள்|மணி\\s*நேரம்|நாட்கள்|வாரங்கள்|மாதங்கள்|ஆண்டுகள்)" +
            "\\s+முன்" +
            ")$"
    )
    private val promoLine = Regex(
        "(?i)\\b(?:newsletter|subscribe|sign\\s+up|follow\\s+us|download\\s+(?:our|the)\\s+app|" +
            "join\\s+our\\s+(?:channel|group)|whatsapp\\s+channel)\\b"
    )
    private val promoStart = Regex(
        "(?i)^(?:subscribe|sign\\s+up|follow\\s+us|download\\s+(?:our|the)\\s+app|" +
            "join\\s+our|get\\s+our\\s+(?:flagship\\s+)?newsletter)"
    )
    private val promoLink = Regex(
        "(?i)(?:sign\\s*up|subscribe|newsletter|follow|download|join)"
    )
    private val legalNotice = Regex(
        "(?i)(?:©|all\\s+rights\\s+reserved|\\bcopyright\\b\\s*(?:\\(c\\)\\s*)?" +
            "(?:19|20)\\d{2})"
    )
    private val dateEvidence = Regex(
        "(?i)(?:$monthName|\\b(?:19|20)\\d{2}\\b|\\d{1,2}:\\d{2}|" +
            "\\d{1,4}[-/.]\\d{1,2}[-/.]\\d{1,4}|\\b\\d+\\s+(?:minutes?|hours?|days?)\\s+ago\\b)"
    )
    private val blockTags = setOf(
        "p", "div", "section", "article", "main", "header", "footer", "aside", "figure",
        "figcaption", "blockquote", "table", "ul", "ol", "li", "dl", "dt", "dd", "pre",
        "h1", "h2", "h3", "h4", "h5", "h6"
    )
    private val headingTags = setOf("h1", "h2", "h3", "h4", "h5", "h6")
    private val mediaTags =
        setOf("img", "iframe", "video", "source", "audio", "embed", "object")
    private const val MEDIA_SELECTOR = "img, iframe, video, source, audio, embed, object"
    private const val EMPTY_KEEP_SELECTOR = "$MEDIA_SELECTOR, table, hr"
    private const val MAX_CHROME_STEPS = 24
    private const val MAX_SHORT_LABEL_CHARS = 80
    private const val MAX_PROMO_CHARS = 240

    fun strip(root: Element, title: String) {
        stripLeading(root, title)
        stripTrailingLegal(root)
        stripTrailing(root, title)
        removeEmpty(root)
    }

    fun isStandaloneMetaLine(input: String): Boolean {
        val text = Text.normalize(input)
        if (text.isEmpty() || text.length > MAX_PROMO_CHARS) return false
        if (dateOnlyLine.matches(text)) return true
        if (relativeLine.matches(text)) return true
        val rest = publishedLine.matchEntire(text)?.groupValues?.getOrNull(1) ?: return false
        return dateEvidence.containsMatchIn(rest)
    }

    private fun stripLeading(root: Element, wanted: String) {
        repeat(MAX_CHROME_STEPS) {
            val block = firstBlock(root) ?: return
            val text = Text.normalize(block.text())
            val duplicateTitle = wanted.isNotEmpty() && text == wanted
            when {
                text.isBlank() -> block.remove()

                duplicateTitle ->
                    if (hasOtherBlock(root, block)) block.remove() else return

                stripLeadingTitleMeta(block, text, wanted) -> Unit

                isStandaloneMetaLine(text) -> block.remove()

                isKicker(block, text) && hasOtherBlock(root, block) -> block.remove()

                else -> return
            }
        }
    }

    /**
     * Some templates keep the headline, the publication line and sometimes the
     * first paragraph in one container. Drops exactly the title and metadata
     * prefix so the reader keeps the prose that follows.
     */
    private fun stripLeadingTitleMeta(block: Element, text: String, wanted: String): Boolean {
        if (wanted.isEmpty() || !text.startsWith(wanted)) return false
        val separatorCount = text.substring(wanted.length).takeWhile {
            it in META_SEPARATORS
        }.length
        val rest = text.substring(wanted.length + separatorCount)
        if (rest.isEmpty()) return false
        val metaLength = metaPrefixLength(rest)
        if (metaLength <= 0) return false
        removeLeadingCharacters(block, wanted.length + separatorCount + metaLength)
        return true
    }

    private fun metaPrefixLength(text: String): Int {
        val published = publishedLine.find(text)
        if (published != null && published.range.first == 0) {
            val group = published.groups[1] ?: return 0
            val date = leadingDate.find(group.value) ?: return 0
            if (date.range.first != 0) return 0
            return group.range.first + date.range.last + 1
        }
        val date = leadingDate.find(text) ?: return 0
        return if (date.range.first == 0) date.range.last + 1 else 0
    }

    private fun removeLeadingCharacters(element: Element, characters: Int): Int {
        var remaining = characters
        element.childNodes().toList().forEach { node ->
            if (remaining <= 0) return@forEach
            when (node) {
                is org.jsoup.nodes.TextNode -> {
                    val text = node.getWholeText()
                    val normalized = Text.normalize(text)
                    if (normalized.isEmpty()) {
                        node.remove()
                        return@forEach
                    }
                    if (normalized.length <= remaining) {
                        remaining -= normalized.length
                        node.remove()
                    } else {
                        val kept = text.substring(rawOffsetAfter(text, remaining)).trimStart()
                        if (kept.isEmpty()) node.remove() else node.text(kept)
                        remaining = 0
                    }
                }

                is Element -> {
                    val normalized = Text.normalize(node.text())
                    if (normalized.isEmpty()) {
                        node.remove()
                        return@forEach
                    }
                    if (normalized.length <= remaining) {
                        remaining -= normalized.length
                        node.remove()
                    } else {
                        remaining = removeLeadingCharacters(node, remaining)
                        if (Text.normalize(node.text()).isEmpty() &&
                            node.selectFirst(MEDIA_SELECTOR) == null
                        ) {
                            node.remove()
                        }
                    }
                }

                else -> node.remove()
            }
        }
        return remaining
    }

    /** Maps a normalized character offset back onto the raw text node. */
    private fun rawOffsetAfter(text: String, characters: Int): Int {
        var counted = 0
        var index = 0
        var pendingSpace = false
        while (index < text.length && counted < characters) {
            val character = text[index]
            if (character.isWhitespace() || character == '\u00A0') {
                if (counted > 0) pendingSpace = true
                index++
                continue
            }
            if (pendingSpace) {
                counted++
                pendingSpace = false
                if (counted >= characters) break
            }
            counted++
            index++
        }
        return index
    }

    private fun stripTrailing(root: Element, wanted: String) {
        repeat(MAX_CHROME_STEPS) {
            val block = trailingBlock(root) ?: return
            val text = Text.normalize(block.text())
            val duplicateTitle = wanted.isNotEmpty() && text == wanted
            when {
                text.isBlank() -> block.remove()

                duplicateTitle ->
                    if (hasOtherBlock(root, block)) block.remove() else return

                isStandaloneMetaLine(text) -> block.remove()

                isTrailingPromo(block, text) -> block.remove()

                isTrailingLinkBlock(block, text) -> block.remove()

                isTrailingLinkedHeading(block, text) -> trailingCard(block).remove()

                else -> return
            }
        }
    }

    /** Removes a trailing publisher footer even when Readability lost its tag. */
    private fun stripTrailingLegal(container: Element) {
        while (true) {
            val last = container.children().lastOrNull() ?: return
            if (last.normalName() in mediaTags) break
            if (last.text().isBlank() && last.selectFirst(MEDIA_SELECTOR) == null) {
                last.remove()
                continue
            }
            if (legalNotice.containsMatchIn(last.text()) &&
                last.text().length < container.text().length
            ) {
                last.remove()
                continue
            }
            break
        }
        container.children().lastOrNull()?.let { stripTrailingLegal(it) }
    }

    private fun removeEmpty(root: Element) {
        root.select("p, div, span, section, article, header, main, figcaption, li")
            .toList()
            .forEach { element ->
                if (element.text().isBlank() &&
                    element.selectFirst(EMPTY_KEEP_SELECTOR) == null
                ) {
                    element.remove()
                }
            }
    }

    /** A trailing list item is removed together with its link-list container. */
    private fun trailingBlock(root: Element): Element? {
        val block = lastBlock(root) ?: return null
        if (block.normalName() != "li") return block
        val list = block.parents().firstOrNull { it.normalName() in setOf("ul", "ol") }
            ?: return block
        return if (list.select("a[href]").size >= 2) list else block
    }

    /** The first text block in document order; media is skipped, not removed. */
    private fun firstBlock(container: Element): Element? {
        if (container.normalName() in mediaTags) return null
        for (child in container.children()) {
            firstBlock(child)?.let { return it }
        }
        if (container.normalName() !in blockTags) return null
        return container.takeIf { it.text().isNotBlank() }
    }

    /** The last text block in document order; media is skipped, not removed. */
    private fun lastBlock(container: Element): Element? {
        if (container.normalName() in mediaTags) return null
        for (child in container.children().reversed()) {
            lastBlock(child)?.let { return it }
        }
        if (container.normalName() !in blockTags) return null
        return container.takeIf { it.text().isNotBlank() }
    }

    private fun hasOtherBlock(root: Element, block: Element): Boolean {
        var count = 0
        fun visit(container: Element) {
            for (child in container.children()) {
                if (child.normalName() in blockTags && child.text().isNotBlank()) {
                    count++
                }
                visit(child)
            }
        }
        visit(root)
        return count > 1 || (block !== root && root.text().length > block.text().length)
    }

    private fun isKicker(block: Element, text: String): Boolean {
        if (text.length > MAX_SHORT_LABEL_CHARS) return false
        if (Text.hasSentenceTerminator(text)) return false
        if (block.selectFirst("a[href]") == null) return false
        if (block.normalName() in headingTags) return true
        val anchor = block.selectFirst("a") ?: return false
        return Text.normalize(anchor.text()).length == text.length
    }

    private fun isTrailingPromo(block: Element, text: String): Boolean {
        if (text.isEmpty() || text.length > MAX_PROMO_CHARS) return false
        if (!promoLine.containsMatchIn(text)) return false
        if (promoStart.containsMatchIn(text)) return true
        val link = block.selectFirst("a[href]") ?: return false
        return text.length <= 160 && promoLink.containsMatchIn(link.text())
    }

    private fun isTrailingLinkBlock(block: Element, text: String): Boolean {
        if (text.isEmpty() || text.length > 300) return false
        if (trailingTags.containsMatchIn(text) && block.selectFirst("a[href]") != null) {
            return true
        }
        if (Text.hasSentenceTerminator(text)) return false
        val anchors = block.select("a[href]")
        if (anchors.size < 2 && block.normalName() !in setOf("ul", "ol", "nav")) {
            return false
        }
        return Text.linkDensity(block.outerHtml()) >= 0.5
    }

    /** A trailing related-card headline is removed with its card container. */
    private fun trailingCard(block: Element): Element {
        val parent = block.parents().firstOrNull() ?: return block
        val sameText = Text.normalize(parent.text()) == Text.normalize(block.text())
        return if (sameText && parent.selectFirst("img") != null) parent else block
    }

    private fun isTrailingLinkedHeading(block: Element, text: String): Boolean {
        if (block.normalName() !in headingTags) return false
        if (text.length > MAX_PROMO_CHARS) return false
        val anchor = block.selectFirst("a[href]") ?: return false
        if (block.select("a[href]").size != 1) return false
        return Text.normalize(anchor.text()) == text
    }
}

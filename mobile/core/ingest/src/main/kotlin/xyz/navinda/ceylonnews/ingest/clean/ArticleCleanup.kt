package xyz.navinda.ceylonnews.ingest.clean

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.safety.Safelist
import xyz.navinda.ceylonnews.ingest.discovery.UrlRules

/** Removes publisher chrome and unsafe markup before text and blocks are stored. */
object ArticleCleanup {
    private val template = Regex("(?is)\\{\\{[^{}]*\\}\\}")
    private val templateCounter = Regex("(?is)\\bviews?\\s*[-:–—]?\\s*\\{\\{[^{}]*\\}\\}\\s*")
    private val hitCounter =
        Regex(
            "(?i)\\bhits(?:\\s*ctrl|\\s*\\.\\s*ctrl)\\s*\\.\\s*(?:values|vaues)(?:\\s*\\.[\\w-]+)*"
        )
    private val titleCounter =
        Regex(
            "(?i)\\s*(?:[-–—:|·]\\s*|\\(\\s*)(?:[0-9][0-9,]*\\s*)?(?:views?|hits?|comments?)(?:\\(s\\))?\\s*\\)?\\s*$"
        )
    private val titleSuffix = Regex(
        "(?i)\\s*(?:(?:VIDEO|PHOTOS)(?:\\s*&\\s*(?:VIDEO|PHOTOS))?\\s*)?(?:\\|\\||\\||I|[-–—:])\\s*(?:ada\\s+online|bbc\\s+news(?:\\s+(?:සිංහල|தமிழ்|sinhala|tamil))?|daily\\s+ft|daily\\s+mirror|dasatha(?:\\s+lanka)?\\s+news|gagana|ගගන|hiru\\s+news|lankadeepa\\s+online|neth\\s+news|news\\.lk|sri\\s+lanka\\s+latest(?:\\s+breaking)?\\s+news(?:\\s+and\\s+headlines?)?|sri\\s+lanka\\s+news(?:\\s+and\\s+headlines?)?|the\\s+island)\\s*$"
    )
    private val attribution = Regex("(?is)\\bthe\\s+post\\b.+?\\bappeared\\s+first\\s+on\\b.+$")
    private val standaloneCounter =
        Regex(
            "(?i)^\\s*(?:(?:[-–—:•·]\\s*)?(?:views?|hits?)(?:\\(s\\))?\\s*[-:–—]?\\s*(?:\\{\\{[^{}]*\\}\\}|[0-9][0-9,\\s]*)|(?:[-–—:•·]\\s*)?(?:\\{\\{[^{}]*\\}\\}|[0-9][0-9,\\s]*)\\s+(?:views?|hits?)(?:\\(s\\))?|[-–—:•·]\\s*(?:views?|hits?)(?:\\(s\\))?|(?:views?|hits?)(?:\\(s\\))?\\s*[:–—]?)\\s*$"
        )
    private val standaloneCredit = Regex("^\\([^)]{1,120}\\)$")
    private val standaloneClick =
        Regex(
            "(?i)^(?:(?:click|tap)\\s+(?:here|to\\s+read(?:\\s+more)?)(?:\\s+to\\s+continue)?|for\\s+more\\s+click\\s+here|read\\s+(?:more|more\\s+here|full\\s+(?:story|article))|continue\\s+reading)[.!…]*$"
        )
    private val datePrefix =
        Regex("^[\\s,.\\-/()-]*(?:[0-9][0-9,]*[\\s,.\\-/()-]+)+[0-9]{1,2}:[0-9]{2}[\\s,.\\-/()-]*")
    private val boilerplateTokens = listOf(
        "advert", "banner", "breadcrumb", "comment", "cookie", "follow-us", "hit-count",
        "more-link", "newsletter", "outbrain", "popular", "print", "read-more", "recommend",
        "related", "share", "screen-reader", "social", "subscribe", "taboola", "trending",
        "view-count", "whatsapp"
    )

    private val safeList = Safelist.none()
        .addTags(
            "p", "br", "strong", "b", "em", "i", "u", "s", "del", "strike", "ins", "code",
            "pre", "sup", "sub", "mark", "small", "abbr", "cite", "time", "a", "img", "figure",
            "figcaption", "ul", "ol", "li", "blockquote", "table", "thead", "tbody", "tfoot", "tr",
            "th", "td", "caption", "hr", "h1", "h2", "h3", "h4", "h5", "h6", "div", "span",
            "section", "article", "main", "aside", "header", "footer", "iframe", "video", "source"
        )
        .addAttributes("a", "href")
        .addAttributes("img", "src", "alt", "width", "height")
        .addAttributes("iframe", "src", "width", "height", "title")
        .addAttributes("video", "src", "poster")
        .addAttributes("source", "src")
        .addAttributes("td", "colspan", "rowspan")
        .addAttributes("th", "colspan", "rowspan")
        .addAttributes("blockquote", "cite")
        .addProtocols("a", "href", "http", "https", "mailto", "tel")
        .addProtocols("img", "src", "http", "https")
        .addProtocols("iframe", "src", "http", "https")
        .addProtocols("video", "src", "http", "https")
        .addProtocols("source", "src", "http", "https")

    fun cleanTitle(input: String): String {
        var title = Text.normalize(input)
        title = cleanTemplate(title).replace(titleCounter, "")
        return Text.normalize(title.replace(titleSuffix, ""))
    }

    fun cleanHtml(rawHtml: String, title: String, baseUrl: String = ""): String {
        if (rawHtml.isBlank()) return ""
        val document = Jsoup.parseBodyFragment(rawHtml, baseUrl)
        val root = document.getElementById("content-body") ?: document.body()
        root.select("script, style, noscript, template, nav, footer, aside, form").remove()
        root.select("*").toList().forEach { element ->
            if (isBoilerplate(element)) element.remove()
        }
        removeDuplicateLeadTitle(root, Text.normalize(title))
        root.select("a[href]").forEach { anchor ->
            val href = anchor.attr("href").trim()
            if (href.startsWith("mailto:", true) || href.startsWith("tel:", true)) {
                anchor.attr("href", href.substringBefore('#'))
            } else {
                val canonical = UrlRules.canonicalize(href, baseUrl)
                if (canonical == null) anchor.removeAttr("href") else anchor.attr("href", canonical)
            }
        }
        cleanTextNodes(root)
        stripLeadingMeta(root)
        val safe = Jsoup.clean(root.html(), baseUrl, safeList).trim()
        if (safe.isBlank()) return ""
        return "<div id=\"content-body\">$safe</div>"
    }

    fun cleanText(input: String): String {
        if (input.isEmpty()) return ""
        val stripped = stripLeadingMeta(
            cleanTemplate(input.replace("\r\n", "\n").replace('\r', '\n'))
        )
            .replace(attribution, "")
        return stripped.split('\n')
            .map(Text::normalize)
            .filter { it.isNotEmpty() && !isStandaloneBoilerplate(it) }
            .joinToString(" ")
            .let(Text::normalize)
    }

    fun visibleText(html: String): String = Text.normalize(Jsoup.parseBodyFragment(html).text())

    fun sanitizeHtml(html: String, baseUrl: String): String =
        if (html.isBlank()) "" else Jsoup.clean(html, baseUrl, safeList)

    private fun cleanTextNodes(root: Element) {
        root.select("*").toList().forEach { element ->
            element.childNodes().filterIsInstance<TextNode>().forEach { node ->
                node.text(cleanTemplate(node.getWholeText()).replace(attribution, ""))
            }
            if (isStandaloneBoilerplate(element.text())) element.remove()
        }
        root.childNodes().filterIsInstance<TextNode>().forEach { node ->
            node.text(cleanTemplate(node.getWholeText()).replace(attribution, ""))
        }
    }

    private fun stripLeadingMeta(root: Element) {
        val node = firstText(root) ?: return
        val original = node.getWholeText()
        val stripped = stripLeadingMeta(original)
        if (stripped.isBlank()) node.remove() else node.text(stripped)
    }

    private fun stripLeadingMeta(input: String): String {
        val text = input.trimStart()
        val dateEnd = datePrefix.find(text)?.range?.last?.plus(1) ?: 0
        val counter = Regex("(?i)\\{\\{[^{}]*\\}\\}|\\b(?:views?|hits?|comments?)(?:\\(s\\))?\\b")
        val marker = counter.find(text)
        if (dateEnd >
            0
        ) {
            val tail = text.substring(dateEnd)
                .replaceFirst(Regex("(?i)^\\s*(?:views?|hits?|comments?)(?:\\(s\\))?\\s*"), "")
            return tail.trimStart(' ', '-', '–', '—', ':', '•', '·', '.')
        }
        if (marker != null) {
            val tail = text.substring(marker.range.last + 1)
            val separator = Regex("^[\\s\\-–—:•·.,()|/]+")
            val separators = separator.find(tail)?.value.orEmpty()
            if (separators.isNotEmpty() && tail.length > separators.length) {
                return tail.substring(separators.length)
            }
        }
        return input
    }

    private fun firstText(root: Element): TextNode? {
        fun find(node: Node): TextNode? {
            if (node is TextNode && node.getWholeText().isNotBlank()) return node
            node.childNodes().forEach { child -> find(child)?.let { return it } }
            return null
        }
        return find(root)
    }

    private fun removeDuplicateLeadTitle(root: Element, wanted: String) {
        if (wanted.isEmpty()) return
        fun visit(container: Element): Element? {
            for (child in container.children()) {
                if (child.normalName() == "img") continue
                if (child.normalName() in setOf("body", "div", "section", "article", "main")) {
                    visit(child)?.let { return it }
                } else if (child.normalName() in setOf("p", "h1", "h2", "h3", "h4", "h5", "h6")) {
                    val text = Text.normalize(child.text())
                    if (text == wanted) return child
                    if (text.isNotEmpty()) return null
                }
            }
            return null
        }
        visit(root)?.remove()
    }

    private fun cleanTemplate(input: String): String = input
        .replace(templateCounter, "")
        .replace(hitCounter, "")
        .replace(template, "")

    private fun isBoilerplate(element: Element): Boolean {
        val identity = (element.id() + " " + element.className()).lowercase()
        if (boilerplateTokens.any(identity::contains)) return true
        return isStandaloneBoilerplate(element.text())
    }

    private fun isStandaloneBoilerplate(input: String): Boolean {
        val text = Text.normalize(input)
        if (attribution.matches(text) || standaloneClick.matches(text) ||
            standaloneCounter.matches(text) || standaloneCredit.matches(text)
        ) {
            return true
        }
        return text.lowercase() in setOf(
            "..", "...", "…", "- ..", "views", "views -", "views:", "share", "share this article",
            "click here", "click here to read more", "read more"
        )
    }
}

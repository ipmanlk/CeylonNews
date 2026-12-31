package xyz.navinda.ceylonnews.ingest.engine.block

import java.net.URI
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import xyz.navinda.ceylonnews.ingest.engine.image.ImageExtractor
import xyz.navinda.ceylonnews.ingest.engine.text.HtmlSanitizer
import xyz.navinda.ceylonnews.ingest.engine.text.Text
import xyz.navinda.ceylonnews.ingest.net.UrlCanonicalizer
import xyz.navinda.ceylonnews.ingest.net.policy.AdHostList

/** Converts sanitized article markup into the reader's established block schema. */
object ArticleBlockConverter {
    /** Bump when stored body, title or cleanup output changes; older rows re-extract. */
    const val VERSION = 5
    const val MAX_BLOCKS = 20_000
    const val MAX_DEPTH = 32
    const val MAX_SPANS_PER_BLOCK = 2_000
    const val MAX_SPAN_CODE_POINTS = 20_000

    fun convert(
        html: String,
        baseUrl: String,
        blockedImageHosts: Set<String> = AdHostList.domains
    ): List<ArticleContentBlock> {
        val safe = HtmlSanitizer.sanitize(html, baseUrl)
        if (safe.isBlank()) return emptyList()
        val document = Jsoup.parseBodyFragment(safe, baseUrl)
        return Converter(baseUrl, blockedImageHosts)
            .container(document.body().childNodes(), 0, emptyList(), null)
    }

    fun plainText(blocks: List<ArticleContentBlock>): String = Text.normalize(
        buildString {
            blocks.forEach { block ->
                when (block) {
                    is ArticleContentBlock.Paragraph -> appendSpans(block.spans)

                    is ArticleContentBlock.Heading -> appendSpans(block.spans)

                    is ArticleContentBlock.Image -> block.caption?.let { appendSpans(it) }

                    is ArticleContentBlock.ListBlock -> block.items.forEach {
                        append(" ").append(plainText(it))
                    }

                    is ArticleContentBlock.Quote -> append(" ").append(plainText(block.blocks))

                    is ArticleContentBlock.Table -> {
                        block.header.orEmpty().forEach { appendSpans(it) }
                        block.rows.flatten().forEach { appendSpans(it) }
                    }

                    is ArticleContentBlock.Embed -> append(" ").append(block.title)

                    ArticleContentBlock.Divider -> Unit
                }
            }
        }
    )

    fun embedCount(blocks: List<ArticleContentBlock>): Int = blocks.sumOf { block ->
        when (block) {
            is ArticleContentBlock.Embed -> 1
            is ArticleContentBlock.ListBlock -> block.items.sumOf(::embedCount)
            is ArticleContentBlock.Quote -> embedCount(block.blocks)
            else -> 0
        }
    }

    private fun StringBuilder.appendSpans(spans: List<ArticleSpan>) {
        spans.forEach { span -> append(' ').append(span.text) }
    }

    private class Converter(
        private val baseUrl: String,
        private val blockedImageHosts: Set<String>
    ) {
        private var blockCount = 0

        fun container(
            nodes: List<Node>,
            depth: Int,
            marks: List<String>,
            href: String?
        ): List<ArticleContentBlock> {
            if (depth > MAX_DEPTH) return emptyList()
            val output = mutableListOf<ArticleContentBlock>()
            val pending = mutableListOf<ArticleSpan>()

            fun flush() {
                spans(pending)?.let { add(output, ArticleContentBlock.Paragraph(it)) }
                pending.clear()
            }

            nodes.forEach { node ->
                when (node) {
                    is TextNode -> if (node.getWholeText().isNotBlank()) {
                        pending += span(node.getWholeText(), marks, href)
                    }

                    is Element -> when (node.normalName()) {
                        "br" -> pending += span(" ", marks, href)

                        "img" -> {
                            flush()
                            image(node, href)?.let { add(output, it) }
                        }

                        "figure" -> {
                            flush()
                            figure(node, depth, marks, href).forEach { add(output, it) }
                        }

                        "table" -> {
                            flush()
                            table(node)?.let { add(output, it) }
                        }

                        "iframe" -> {
                            flush()
                            embed(node.attr("src"), node.attr("title"))?.let { add(output, it) }
                        }

                        "video" -> {
                            flush()
                            video(node)?.let { add(output, it) }
                        }

                        "hr" -> {
                            flush()
                            add(output, ArticleContentBlock.Divider)
                        }

                        "ul", "ol" -> {
                            flush()
                            list(node, depth, marks, href)?.let { add(output, it) }
                        }

                        "blockquote" -> {
                            flush()
                            add(
                                output,
                                ArticleContentBlock.Quote(
                                    container(node.childNodes(), depth + 1, marks, href)
                                )
                            )
                        }

                        "p" -> {
                            flush()
                            container(node.childNodes(), depth + 1, marks, href).forEach {
                                add(output, it)
                            }
                        }

                        in headingNames -> {
                            flush()
                            val content = spans(inline(node.childNodes(), depth + 1, marks, href))
                            val level = node.normalName().substring(1).toInt()
                            if (content !=
                                null
                            ) {
                                add(output, ArticleContentBlock.Heading(level, content))
                            }
                        }

                        in inlineNames -> pending += inline(
                            node.childNodes(),
                            depth + 1,
                            withMark(marks, markFor(node.normalName())),
                            linkFor(node, href)
                        )

                        else -> {
                            flush()
                            container(node.childNodes(), depth + 1, marks, href).forEach {
                                add(output, it)
                            }
                        }
                    }
                }
            }
            flush()
            return output
        }

        private fun inline(
            nodes: List<Node>,
            depth: Int,
            marks: List<String>,
            href: String?
        ): MutableList<ArticleSpan> {
            if (depth > MAX_DEPTH) return mutableListOf()
            val output = mutableListOf<ArticleSpan>()
            nodes.forEach { node ->
                when (node) {
                    is TextNode -> if (node.getWholeText().isNotEmpty()) {
                        output += span(node.getWholeText(), marks, href)
                    }

                    is Element -> when (node.normalName()) {
                        "br" -> output += span(" ", marks, href)

                        "img" -> Unit

                        else -> output += inline(
                            node.childNodes(),
                            depth + 1,
                            withMark(marks, markFor(node.normalName())),
                            linkFor(node, href)
                        )
                    }
                }
            }
            return output
        }

        private fun list(
            element: Element,
            depth: Int,
            marks: List<String>,
            href: String?
        ): ArticleContentBlock.ListBlock? {
            if (depth > MAX_DEPTH) return null
            val items = element.children().filter { it.normalName() == "li" }
                .map { container(it.childNodes(), depth + 1, marks, href) }
                .filter(List<ArticleContentBlock>::isNotEmpty)
            if (items.isEmpty()) return null
            return ArticleContentBlock.ListBlock(element.normalName() == "ol", items)
        }

        private fun figure(
            element: Element,
            depth: Int,
            marks: List<String>,
            href: String?
        ): List<ArticleContentBlock> {
            if (depth > MAX_DEPTH) return emptyList()
            val output = mutableListOf<ArticleContentBlock>()
            val image = element.selectFirst("img")
            if (image != null) {
                val result = image(image, href) as? ArticleContentBlock.Image
                if (result != null) {
                    val captionElement: Element? = element.selectFirst("figcaption")
                    val caption = captionElement?.let {
                        spans(inline(it.childNodes(), depth + 1, marks, href))
                    }
                    output += result.copy(caption = caption)
                }
            }
            element.select("iframe").forEach { iframe ->
                embed(iframe.attr("src"), iframe.attr("title"))?.let(output::add)
            }
            element.select("video").forEach { video ->
                video(video)?.let(output::add)
            }
            if (output.isEmpty() && image == null) {
                element.children().forEach { child ->
                    if (child.normalName() !in setOf("iframe", "video", "source", "figcaption")) {
                        output += container(child.childNodes(), depth + 1, marks, href)
                    }
                }
            }
            return output
        }

        private fun image(element: Element, inheritedHref: String?): ArticleContentBlock? {
            val url = UrlCanonicalizer.canonicalize(element.attr("src"), baseUrl) ?: return null
            val width = element.attr("width").toIntOrNull()?.takeIf { it > 0 }
            val height = element.attr("height").toIntOrNull()?.takeIf { it > 0 }
            val identity = listOf("class", "id", "alt").joinToString(" ") { element.attr(it) }
            if (
                ImageExtractor.isRejectedImage(
                    url,
                    identity,
                    width,
                    height,
                    blockedImageHosts
                )
            ) {
                return null
            }
            val anchor = element.closest("a")
            val href = linkFor(anchor, inheritedHref)
            return ArticleContentBlock.Image(
                url = url,
                alt = element.attr("alt"),
                width = width,
                height = height,
                caption = null,
                href = href
            )
        }

        private fun table(element: Element): ArticleContentBlock.Table? {
            val headerRow = element.selectFirst("thead > tr")
            var header = headerRow?.let(::cells)?.takeIf(List<List<ArticleSpan>>::isNotEmpty)
            val rows = element.select("tr").filterNot { row ->
                row.parents().any { it.normalName() == "thead" }
            }.mapNotNull { cells(it).takeIf(List<List<ArticleSpan>>::isNotEmpty) }.toMutableList()
            if (header == null && rows.isNotEmpty() && element.selectFirst("th") != null) {
                header = rows.removeAt(0)
            }
            if (header == null && rows.isEmpty()) return null
            return ArticleContentBlock.Table(header, rows)
        }

        private fun cells(row: Element): List<List<ArticleSpan>> = row.children()
            .filter { it.normalName() == "td" || it.normalName() == "th" }
            .mapNotNull { spans(inline(it.childNodes(), 0, emptyList(), null)) }

        private fun video(element: Element): ArticleContentBlock.Embed? {
            embed(element.attr("src"), element.attr("title"))?.let { return it }
            return element.select("source[src]").firstNotNullOfOrNull { source ->
                directEmbed(source.attr("src"), element.attr("title"))
            }
        }

        private fun embed(raw: String, title: String): ArticleContentBlock.Embed? {
            val resolved = UrlCanonicalizer.canonicalize(raw, baseUrl) ?: return null
            val video = Video.parse(resolved) ?: return null
            return ArticleContentBlock.Embed(video.provider.wire, video.url, title)
        }

        private fun directEmbed(raw: String, title: String): ArticleContentBlock.Embed? {
            val resolved = UrlCanonicalizer.canonicalize(raw, baseUrl) ?: return null
            val video = Video.parse(resolved) ?: return null
            if (!video.direct) return null
            return ArticleContentBlock.Embed(video.provider.wire, video.url, title)
        }

        private fun linkFor(element: Element?, inherited: String?): String? {
            if (element == null || element.normalName() != "a") return inherited
            val raw = element.attr("href").trim()
            if (raw.startsWith("mailto:", true) || raw.startsWith("tel:", true)) return raw
            return UrlCanonicalizer.canonicalize(raw, baseUrl) ?: inherited
        }

        private fun add(output: MutableList<ArticleContentBlock>, block: ArticleContentBlock) {
            if (blockCount < MAX_BLOCKS) {
                output += block
                blockCount++
            }
        }
    }

    private fun span(text: String, marks: List<String>, href: String?): ArticleSpan =
        ArticleSpan(limitCodePoints(text, MAX_SPAN_CODE_POINTS), marks.toList(), href)

    private fun spans(input: List<ArticleSpan>): List<ArticleSpan>? {
        val output = input.take(MAX_SPANS_PER_BLOCK).mapNotNull { span ->
            val collapsed = span.text.replace(Regex("[\\s\\u00a0]+"), " ")
            if (collapsed.isEmpty()) null else span.copy(text = collapsed)
        }.toMutableList()
        if (output.isEmpty()) return null
        output[0] = output[0].copy(text = output.first().text.trimStart())
        output[output.lastIndex] = output.last().copy(text = output.last().text.trimEnd())
        if (output.first().text.isEmpty()) output.removeAt(0)
        if (output.lastOrNull()?.text?.isEmpty() == true) output.removeAt(output.lastIndex)
        return output.takeIf(List<ArticleSpan>::isNotEmpty)
    }

    private fun withMark(marks: List<String>, mark: String?): List<String> =
        if (mark == null || mark in marks) marks else marks + mark

    private fun markFor(tag: String): String? = when (tag) {
        "strong", "b" -> "bold"
        "em", "i" -> "italic"
        "u" -> "underline"
        "s", "del", "strike" -> "strikethrough"
        "code", "pre" -> "code"
        "sup" -> "superscript"
        "sub" -> "subscript"
        else -> null
    }

    private fun limitCodePoints(value: String, max: Int): String {
        val count = value.codePointCount(0, value.length)
        if (count <= max) return value
        return value.substring(0, value.offsetByCodePoints(0, max))
    }

    private val headingNames = setOf("h1", "h2", "h3", "h4", "h5", "h6")
    private val inlineNames = setOf(
        "a", "span", "strong", "b", "em", "i", "u", "s", "del", "strike", "ins", "code",
        "pre", "sup", "sub", "mark", "small", "abbr", "cite", "time", "q"
    )
}

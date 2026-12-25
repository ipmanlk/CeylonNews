package xyz.navinda.ceylonnews.ingest.engine.extract

import kotlinx.serialization.json.Json
import net.dankito.readability4j.extended.Readability4JExtended
import org.jsoup.nodes.Element
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.ExtractorText
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Value

/**
 * Reads the values a recipe describes from a page, a card, a JSON value or plain
 * text. A broken selector, path or pattern gives nothing, never an exception.
 */
object ExtractorReader {
    private val metaNames = listOf("property", "name", "itemprop")
    private val json = Json { ignoreUnknownKeys = true }

    private enum class Mode {
        TEXT,
        HTML
    }

    /** The first text the value gives, or null when nothing is found. */
    fun read(value: Value?, source: ExtractionSource): String? =
        runCatching { value?.let { readValue(it, source) } }.getOrNull()

    /**
     * The first body HTML the value gives. Article bodies keep their paragraphs,
     * links and images, so a body is read as HTML even when `text` is not set.
     */
    fun readBody(value: Value?, source: ExtractionSource): String? =
        bodyCandidates(value, source).firstOrNull()

    /**
     * Every body HTML the value lists, in order. The candidates are read lazily as
     * they are asked for, so Readability only runs when earlier candidates failed.
     */
    fun bodyCandidates(value: Value?, source: ExtractionSource): List<String> =
        BodyCandidateList(value, source)

    private class BodyCandidateList(
        private val value: Value?,
        private val source: ExtractionSource
    ) : AbstractList<String>() {
        private val found = ArrayList<String>()
        private var next = 0
        private var exhausted = value == null

        private val extractors: List<Extractor>
            get() = when (value) {
                null -> emptyList()
                is Value.One -> listOf(value.extractor)
                is Value.Many -> value.items
            }

        private fun advanceTo(count: Int) {
            val list = extractors
            while (!exhausted && found.size < count) {
                if (next >= list.size) {
                    exhausted = true
                    break
                }
                val extractor = list[next++]
                val text = runCatching { readOne(extractor, source, Mode.HTML) }.getOrNull()
                if (text != null) found += text
            }
        }

        override val size: Int
            get() {
                advanceTo(Int.MAX_VALUE)
                return found.size
            }

        override fun isEmpty(): Boolean = !iterator().hasNext()

        override fun get(index: Int): String {
            if (index < 0) throw IndexOutOfBoundsException("index: $index")
            advanceTo(index + 1)
            if (index >= found.size) throw IndexOutOfBoundsException("index: $index")
            return found[index]
        }

        override fun iterator(): Iterator<String> = object : Iterator<String> {
            private var index = 0
            private var checked = false

            override fun hasNext(): Boolean {
                if (!checked) {
                    checked = true
                    advanceTo(index + 1)
                }
                return index < found.size
            }

            override fun next(): String {
                if (!hasNext()) throw NoSuchElementException()
                checked = false
                return found[index++]
            }
        }
    }

    /** Every text the value gives, one per source match, for embedded JSON that joins. */
    fun readAll(value: Value, source: ExtractionSource): List<String> =
        runCatching {
            when (value) {
                is Value.One -> readEvery(value.extractor, source)

                is Value.Many -> value.items.firstNotNullOfOrNull { extractor ->
                    readEvery(extractor, source).takeIf { it.isNotEmpty() }
                }.orEmpty()
            }
        }.getOrNull().orEmpty()

    private fun readValue(value: Value, source: ExtractionSource): String? = when (value) {
        is Value.One -> readOne(value.extractor, source)
        is Value.Many -> value.items.firstNotNullOfOrNull { readOne(it, source) }
    }

    private fun readOne(
        extractor: Extractor,
        source: ExtractionSource,
        mode: Mode = Mode.TEXT
    ): String? {
        val candidates = candidates(extractor, source, mode)
        if (candidates.isEmpty()) return null
        val text = if (extractor.all == true) {
            candidates.filter { it.isNotBlank() }.joinToString("\n").takeIf { it.isNotBlank() }
        } else {
            candidates.firstOrNull { it.isNotBlank() }
        }
        return text?.let { finish(extractor, it, source) }
    }

    private fun readEvery(extractor: Extractor, source: ExtractionSource): List<String> =
        candidates(extractor, source, Mode.TEXT).mapNotNull { process(extractor, it, source) }

    /** Runs the steps the format lists after the source, in that order, and trims. */
    private fun finish(extractor: Extractor, text: String, source: ExtractionSource): String? =
        process(extractor, text, source)?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Runs `then`, `match` and `replace` but leaves the text untrimmed, so joining
     * several matches keeps the spaces where a split fell.
     */
    private fun process(extractor: Extractor, text: String, source: ExtractionSource): String? {
        var current = text
        extractor.then?.let { then ->
            current = read(then, nested(current, source)) ?: return null
        }
        if (hasSource(extractor)) {
            extractor.match?.let { match ->
                current = Patterns.first(match, current) ?: return null
            }
        }
        extractor.replace?.forEach { replacement ->
            current = Patterns.replace(replacement.pattern, replacement.text, current)
        }
        return current
    }

    private fun nested(text: String, source: ExtractionSource): ExtractionSource {
        val trimmed = text.trim()
        val value = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
        return if (value != null) {
            ExtractionSource.ofJson(value, source.url)
        } else {
            ExtractionSource.ofPage(trimmed, source.url)
        }
    }

    private fun hasSource(extractor: Extractor): Boolean =
        extractor.css != null ||
            extractor.json != null ||
            extractor.xml != null ||
            extractor.meta != null ||
            extractor.ld != null ||
            extractor.url != null ||
            extractor.constant != null ||
            extractor.readable == true

    private fun candidates(
        extractor: Extractor,
        source: ExtractionSource,
        mode: Mode
    ): List<String> = when {
        extractor.css != null -> cssTexts(extractor, source, mode)
        extractor.json != null -> jsonTexts(extractor.json.orEmpty(), source)
        extractor.xml != null -> xmlTexts(extractor, source)
        extractor.meta != null -> metaTexts(extractor.meta.orEmpty(), source)
        extractor.ld != null -> ldTexts(extractor.ld.orEmpty(), source)
        extractor.url != null -> urlTexts(extractor.url, source)
        extractor.constant != null -> listOf(extractor.constant.orEmpty())
        extractor.readable == true -> readableTexts(source, mode)
        else -> patternTexts(extractor, source)
    }

    /**
     * An extractor without a source reads the source text itself, so its `match`
     * pattern picks the matches and its `replace` steps clean each one.
     */
    private fun patternTexts(extractor: Extractor, source: ExtractionSource): List<String> {
        val match = extractor.match ?: return listOf(source.text)
        return Patterns.all(match, source.text)
    }

    private fun cssTexts(
        extractor: Extractor,
        source: ExtractionSource,
        mode: Mode
    ): List<String> {
        val selector = extractor.css.orEmpty()
        val elements: List<Element> = if (selector == ":self") {
            listOfNotNull(source.card)
        } else {
            val scope = source.card ?: source.document ?: return emptyList()
            runCatching { scope.select(selector) }.getOrNull()?.toList().orEmpty()
        }
        return elements.map { element ->
            if (mode == Mode.HTML) element.html() else readElement(extractor, element)
        }
    }

    private fun readElement(extractor: Extractor, element: Element): String {
        val attribute = extractor.attr
        if (!attribute.isNullOrBlank()) return element.attr(attribute)
        return when (extractor.text ?: ExtractorText.ALL) {
            ExtractorText.ALL -> element.text()
            ExtractorText.OWN -> element.ownText()
            ExtractorText.HTML -> element.html()
        }
    }

    private fun jsonTexts(path: String, source: ExtractionSource): List<String> {
        val value = source.json ?: return emptyList()
        return JsonPath.read(value, path).mapNotNull { JsonPath.text(it) }
    }

    private fun xmlTexts(extractor: Extractor, source: ExtractionSource): List<String> {
        val name = extractor.xml.orEmpty()
        val document = source.xmlDocument ?: return emptyList()
        val scope = source.xmlCard
        val elements = runCatching {
            if (scope == null) document.getElementsByTag(name) else scope.getElementsByTag(name)
        }.getOrNull()?.toList().orEmpty()
        return elements.map { readElement(extractor, it) }
    }

    private fun metaTexts(name: String, source: ExtractionSource): List<String> {
        val document = source.document ?: return emptyList()
        return document.select("meta")
            .filter { element ->
                metaNames.any { element.attr(it).equals(name, ignoreCase = true) }
            }
            .map { it.attr("content") }
    }

    private fun ldTexts(path: String, source: ExtractionSource): List<String> {
        val document = source.document ?: return emptyList()
        return JsonLd.read(document, path, source.url).mapNotNull { JsonPath.text(it) }
    }

    private fun urlTexts(pattern: RecipePattern?, source: ExtractionSource): List<String> {
        val address = source.url ?: return emptyList()
        return listOfNotNull(pattern?.let { Patterns.first(it, address) })
    }

    private fun readableTexts(source: ExtractionSource, mode: Mode): List<String> {
        val document = source.document ?: return emptyList()
        val copy = runCatching { document.clone() }.getOrNull() ?: return emptyList()
        copy.select("script, style, nav, footer, form").remove()
        val article = runCatching { Readability4JExtended(source.url.orEmpty(), copy).parse() }
            .getOrNull()
        val content = article?.articleContent ?: return emptyList()
        val text = if (mode == Mode.HTML) content.html() else content.text()
        return listOfNotNull(text.takeIf { it.isNotBlank() })
    }
}

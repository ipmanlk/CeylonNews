package xyz.navinda.ceylonnews.ingest.recipe

import org.jsoup.select.Selector
import xyz.navinda.ceylonnews.ingest.engine.extract.JsonPath
import xyz.navinda.ceylonnews.ingest.engine.time.DateFormats

/** Where a value stands, which decides whether a date format or a body reading fits. */
internal enum class ValuePlace {
    DATE,
    BODY,
    OTHER
}

/**
 * Walks every leaf of a decoded recipe. It reports broken selectors, JSON paths and
 * date formats, misplaced extractor fields and each pattern it finds.
 */
internal class RecipeLeaves(
    private val recipe: Recipe,
    private val context: RecipeContext,
    private val report: (String, String) -> Unit,
    private val pattern: (String, RecipePattern, Boolean) -> Unit
) {
    fun run() {
        recipe.site.identity?.forEachIndexed { index, value ->
            pattern("site.identity[$index]", value, true)
        }
        recipe.browser.waitFor?.let { selector("browser.wait_for", it) }
        recipe.browser.dismiss.forEachIndexed { index, value ->
            selector("browser.dismiss[$index]", value)
        }
        recipe.dates.formats.forEachIndexed { index, value ->
            format("dates.formats[$index]", value)
        }
        listing(recipe.latest, "latest")
        history(recipe.history, "history")
        recipe.card.title.forEachIndexed { index, op -> textOp(op, "card.title[$index]") }
        recipe.card.excerpt.forEachIndexed { index, op -> textOp(op, "card.excerpt[$index]") }
        article(recipe.article, "article")
    }

    private fun listing(value: Listing, path: String) {
        when (value) {
            is Listing.SameAsHistory -> Unit

            is Listing.Own -> {
                fetchParts(value.fetch, "$path.fetch")
                parse(value.parse, "$path.parse")
                value.links?.forEachIndexed { index, step -> link(step, "$path.links[$index]") }
                value.checks?.forEachIndexed { index, item -> check(item, "$path.checks[$index]") }
                value.fill?.forEachIndexed { index, entry -> fill(entry, "$path.fill[$index]") }
            }
        }
    }

    private fun history(value: History, path: String) {
        if (value !is History.Pages) return
        fetchParts(value.fetch, "$path.fetch")
        when (val parser = value.parse) {
            is HistoryParse.Latest -> Unit
            is HistoryParse.Given -> parse(parser.parse, "$path.parse")
        }
        value.links?.forEachIndexed { index, step -> link(step, "$path.links[$index]") }
        value.checks?.forEachIndexed { index, item -> check(item, "$path.checks[$index]") }
        value.fill?.forEachIndexed { index, entry -> fill(entry, "$path.fill[$index]") }
        if (value.pager is Pager.Segments) {
            value.pager.match?.let { pattern("$path.pager.match", it, false) }
        }
    }

    private fun fill(value: Fill, path: String) {
        when (value) {
            is Fill.FromPage -> Unit

            is Fill.FromListing -> {
                fetchParts(value.fetch, "$path.fetch")
                parse(value.parse, "$path.parse")
            }
        }
    }

    private fun fetchParts(value: Fetch, path: String) {
        value.prepare?.take?.forEach { (name, taken) ->
            this.value(taken, "$path.prepare.take.$name", ValuePlace.OTHER)
        }
    }

    private fun parse(value: Parse, path: String) {
        value.items?.let { items ->
            when (value.kind) {
                ParseAs.HTML -> selector("$path.items", items)
                ParseAs.JSON -> jsonPath("$path.items", items)
                ParseAs.RSS, ParseAs.SITEMAP -> Unit
            }
        }
        value.embedded?.let { embedded(it, "$path.embedded") }
        value.ref?.let { this.value(it, "$path.ref", ValuePlace.OTHER) }
        value.url?.let { this.value(it, "$path.url", ValuePlace.OTHER) }
        value.title?.let { this.value(it, "$path.title", ValuePlace.OTHER) }
        value.time?.let { this.value(it, "$path.time", ValuePlace.DATE) }
        value.excerpt?.let { this.value(it, "$path.excerpt", ValuePlace.OTHER) }
        value.image?.let { this.value(it, "$path.image", ValuePlace.OTHER) }
        value.body?.let { this.value(it, "$path.body", ValuePlace.BODY) }
    }

    private fun embedded(value: Embedded, path: String) {
        this.value(value.find, "$path.find", ValuePlace.OTHER)
        value.match?.let { pattern("$path.match", it, false) }
    }

    private fun value(value: Value, path: String, place: ValuePlace) {
        when (value) {
            is Value.One -> extractor(value.extractor, path, place)

            is Value.Many -> value.items.forEachIndexed { index, item ->
                extractor(item, "$path[$index]", place)
            }
        }
    }

    private fun extractor(value: Extractor, path: String, place: ValuePlace) {
        val sources = listOfNotNull(
            value.css,
            value.json,
            value.xml,
            value.meta,
            value.ld,
            value.url?.source,
            value.constant,
            true.takeIf { value.readable == true }
        )
        if (sources.size > 1) {
            report(path, "an extractor needs exactly one source")
        }
        value.css?.let { selector("$path.css", it) }
        value.json?.let { jsonPath("$path.json", it) }
        value.ld?.let { jsonPath("$path.ld", it) }
        if (value.attr != null && value.css == null && value.xml == null) {
            report(path, "attr needs css or xml")
        }
        if (value.text != null && value.css == null) {
            report(path, "text needs css")
        }
        if (value.readable == true && place != ValuePlace.BODY) {
            report(path, "readable is only for article bodies")
        }
        value.format?.let {
            if (place != ValuePlace.DATE) {
                report(path, "format is only for dates")
            } else {
                format("$path.format", it)
            }
        }
        if (value.zone != null && place != ValuePlace.DATE) {
            report(path, "zone is only for dates")
        }
        value.match?.let { pattern("$path.match", it, true) }
        value.url?.let { pattern("$path.url", it, true) }
        value.replace?.let { replacements("$path.replace", it) }
        value.then?.let { this.value(it, "$path.then", place) }
    }

    private fun link(value: LinkOp, path: String) {
        value.keep?.let {
            year("$path.keep", it)
            pattern("$path.keep", it, false)
        }
        value.drop?.let {
            year("$path.drop", it)
            pattern("$path.drop", it, false)
        }
        value.replace?.let { replacements("$path.replace", it) }
    }

    private fun check(value: Check, path: String) {
        value.value?.let { this.value(it, "$path.value", ValuePlace.OTHER) }
        value.matches?.let { pattern("$path.matches", it, false) }
        value.notMatches?.let { pattern("$path.not_matches", it, false) }
    }

    private fun textOp(value: TextOp, path: String) {
        value.cut?.let { pattern("$path.cut", it, false) }
        value.cutStart?.let { pattern("$path.cut_start", it, false) }
        value.cutEnd?.let { pattern("$path.cut_end", it, false) }
        value.cutFrom?.let { pattern("$path.cut_from", it, false) }
        value.replace?.let { replacements("$path.replace", it) }
    }

    private fun replacements(path: String, values: List<Replacement>) {
        values.forEachIndexed { index, item ->
            pattern("$path[$index][0]", item.pattern, false)
        }
    }

    private fun article(value: Article, path: String) {
        value.from.forEachIndexed { index, entry -> source(entry, "$path.from[$index]") }
        this.value(value.body, "$path.body", ValuePlace.BODY)
        this.value(value.title, "$path.title", ValuePlace.OTHER)
        this.value(value.published, "$path.published", ValuePlace.DATE)
        this.value(value.updated, "$path.updated", ValuePlace.DATE)
        image(value.image, "$path.image")
        clean(value.clean, "$path.clean")
        value.checks?.forEachIndexed { index, item -> check(item, "$path.checks[$index]") }
        quality(value.quality, "$path.quality")
    }

    private fun source(value: ArticleSource, path: String) {
        value.fetch?.let { fetchParts(it, "$path.fetch") }
        value.embedded?.let { embedded(it, "$path.embedded") }
        value.body?.let { this.value(it, "$path.body", ValuePlace.BODY) }
        value.title?.let { this.value(it, "$path.title", ValuePlace.OTHER) }
        value.published?.let { this.value(it, "$path.published", ValuePlace.DATE) }
        value.updated?.let { this.value(it, "$path.updated", ValuePlace.DATE) }
        value.clean?.let { cleanOverride(it, "$path.clean") }
        value.quality?.let { qualityOverride(it, "$path.quality") }
    }

    private fun image(value: ArticleImage, path: String) {
        value.from.forEachIndexed { index, entry ->
            if (entry is ImageSource.Given) {
                extractor(entry.extractor, "$path.from[$index]", ValuePlace.OTHER)
            }
        }
        value.reject.forEachIndexed { index, reject ->
            pattern("$path.reject[$index]", reject, false)
        }
    }

    private fun clean(value: Clean, path: String) {
        value.remove.forEachIndexed { index, text -> selector("$path.remove[$index]", text) }
        blocks(value.leading, "$path.leading")
        blocks(value.trailing, "$path.trailing")
        blocks(value.anywhere, "$path.anywhere")
    }

    private fun cleanOverride(value: CleanOverride, path: String) {
        value.remove?.forEachIndexed { index, text ->
            selector("$path.remove[$index]", text)
        }
        value.leading?.let { blocks(it, "$path.leading") }
        value.trailing?.let { blocks(it, "$path.trailing") }
        value.anywhere?.let { blocks(it, "$path.anywhere") }
    }

    private fun blocks(values: List<BlockOp>, path: String) {
        values.forEachIndexed { index, item ->
            val blockPath = "$path[$index]"
            item.dropIf?.let { pattern("$blockPath.drop_if", it, false) }
            item.cut?.let { pattern("$blockPath.cut", it, false) }
            item.replace?.let { replacements("$blockPath.replace", it) }
            item.dropWords?.let { phraseList("$blockPath.drop_words", it) }
        }
    }

    private fun quality(value: Quality, path: String) {
        phraseList("$path.max_phrases.list", value.maxPhrases.list)
    }

    private fun qualityOverride(value: QualityOverride, path: String) {
        value.maxPhrases?.list?.let { phraseList("$path.max_phrases.list", it) }
    }

    private fun phraseList(path: String, name: String) {
        if (!context.hasPhraseList(name)) {
            report(path, "unknown phrase list $name")
        }
    }

    private fun selector(path: String, text: String) {
        if (text == ":self") return
        year(path, text)
        if (runCatching { Selector.evaluatorOf(text) }.isFailure) {
            report(path, "a selector jsoup cannot read: $text")
        }
    }

    private fun year(path: String, pattern: RecipePattern) {
        val found = yearPattern.find(pattern.source)
        if (found != null) {
            report(path, "a selector or links pattern must not name ${found.value}")
        }
    }

    private fun year(path: String, text: String) {
        val found = yearPattern.find(text)
        if (found != null) {
            report(path, "a selector or links pattern must not name ${found.value}")
        }
    }

    private fun jsonPath(path: String, text: String) {
        if (!JsonPath.isValid(text)) {
            report(path, "a JSON path is not valid: $text")
        }
    }

    private fun format(path: String, text: String) {
        if (!DateFormats.isValid(text)) {
            report(path, "a date format is not valid: $text")
        }
    }

    private companion object {
        /** A four-digit year written in a selector or a links pattern stops working in January. */
        val yearPattern = Regex("(?<!\\d)(?:19|20)\\d{2}(?!\\d)")
    }
}

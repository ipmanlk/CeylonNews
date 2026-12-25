package xyz.navinda.ceylonnews.ingest.recipe

import com.google.re2j.Pattern
import java.io.FileNotFoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every pattern the finished recipes carry compiles with re2j. The patterns avoid
 * constructs re2j does not support.
 */
class RecipePatternTest {
    @Test
    fun `every pattern in the finished recipes compiles with re2j`() {
        val pipelines = pipelines()
        assertEquals(56, pipelines.size)

        val unique = mutableSetOf<String>()
        val failures = mutableListOf<String>()
        pipelines.forEach { pipeline ->
            val recipe = RecipeJson.format.decodeFromString(
                Recipe.serializer(),
                resource("/recipes/${pipeline.replace('/', '-')}.json")
            )
            PatternCollector.collect(recipe).forEach { pattern ->
                unique += pattern.source
                try {
                    Pattern.compile(pattern.source)
                } catch (error: RuntimeException) {
                    failures += "$pipeline: ${pattern.source}: ${error.message}"
                }
            }
        }

        assertTrue(failures.joinToString("\n"), failures.isEmpty())
        assertTrue("only ${unique.size} patterns were found", unique.size > 10)
    }

    private fun pipelines(): List<String> = resource("/recipes/index.txt")
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toList()

    private fun resource(name: String): String {
        val stream = javaClass.getResourceAsStream(name)
            ?: throw FileNotFoundException("Missing test resource $name")
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    /** Every place in a recipe that holds a pattern, so none is left uncompiled. */
    private object PatternCollector {
        fun collect(recipe: Recipe): List<RecipePattern> = buildList {
            recipe.site.identity?.let { addAll(it) }
            listing(recipe.latest)
            history(recipe.history)
            textOps(recipe.card.title)
            textOps(recipe.card.excerpt)
            article(recipe.article)
        }

        private fun MutableList<RecipePattern>.listing(listing: Listing) {
            if (listing !is Listing.Own) return
            parse(listing.parse)
            links(listing.links)
            checks(listing.checks)
            fills(listing.fill)
        }

        private fun MutableList<RecipePattern>.history(history: History) {
            if (history !is History.Pages) return
            when (val parser = history.parse) {
                HistoryParse.Latest -> Unit
                is HistoryParse.Given -> parse(parser.parse)
            }
            links(history.links)
            checks(history.checks)
            fills(history.fill)
            (history.pager as? Pager.Segments)?.match?.let { add(it) }
        }

        private fun MutableList<RecipePattern>.fills(fills: List<Fill>?) {
            fills?.forEach { fill ->
                if (fill is Fill.FromListing) parse(fill.parse)
            }
        }

        private fun MutableList<RecipePattern>.links(links: List<LinkOp>?) {
            links?.forEach { op ->
                op.keep?.let { add(it) }
                op.drop?.let { add(it) }
                op.replace?.forEach { add(it.pattern) }
            }
        }

        private fun MutableList<RecipePattern>.checks(checks: List<Check>?) {
            checks?.forEach { check ->
                check.matches?.let { add(it) }
                check.notMatches?.let { add(it) }
                value(check.value)
            }
        }

        private fun MutableList<RecipePattern>.parse(parse: Parse) {
            parse.embedded?.match?.let { add(it) }
            value(parse.ref)
            value(parse.url)
            value(parse.title)
            value(parse.time)
            value(parse.excerpt)
            value(parse.image)
            value(parse.body)
        }

        private fun MutableList<RecipePattern>.value(value: Value?) {
            when (value) {
                is Value.One -> extractor(value.extractor)
                is Value.Many -> value.items.forEach { extractor(it) }
                null -> Unit
            }
        }

        private fun MutableList<RecipePattern>.extractor(extractor: Extractor) {
            extractor.url?.let { add(it) }
            extractor.match?.let { add(it) }
            extractor.replace?.forEach { add(it.pattern) }
            value(extractor.then)
        }

        private fun MutableList<RecipePattern>.textOps(ops: List<TextOp>) {
            ops.forEach { op ->
                op.cut?.let { add(it) }
                op.cutStart?.let { add(it) }
                op.cutEnd?.let { add(it) }
                op.cutFrom?.let { add(it) }
                op.replace?.forEach { add(it.pattern) }
            }
        }

        private fun MutableList<RecipePattern>.article(article: Article) {
            value(article.body)
            value(article.title)
            value(article.published)
            value(article.updated)
            article.image.from.forEach { source ->
                if (source is ImageSource.Given) extractor(source.extractor)
            }
            article.image.reject.forEach { add(it) }
            blocks(article.clean)
            article.from.forEach { source ->
                source.embedded?.match?.let { add(it) }
                value(source.body)
                value(source.title)
                value(source.published)
                value(source.updated)
                source.clean?.let { blocks(it) }
            }
        }

        private fun MutableList<RecipePattern>.blocks(clean: Clean) {
            blocks(clean.leading, clean.trailing, clean.anywhere)
        }

        private fun MutableList<RecipePattern>.blocks(clean: CleanOverride) {
            blocks(clean.leading, clean.trailing, clean.anywhere)
        }

        private fun MutableList<RecipePattern>.blocks(vararg lists: List<BlockOp>?) {
            lists.filterNotNull().flatten().forEach { op ->
                op.dropIf?.let { add(it) }
                op.cut?.let { add(it) }
                op.replace?.forEach { add(it.pattern) }
            }
        }
    }
}

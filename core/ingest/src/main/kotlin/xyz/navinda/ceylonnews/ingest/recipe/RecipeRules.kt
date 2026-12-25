package xyz.navinda.ceylonnews.ingest.recipe

import com.google.re2j.Pattern

/**
 * The checks the build and the app both run on a finished recipe. Every rule reports
 * a problem instead of throwing, so one bad pipeline does not hide the others.
 */
object RecipeRules {
    const val MAX_PATTERN_CHARS = 500
    const val MAX_PATTERNS = 500
    const val MAX_LISTS = 6

    /** All problems in one decoded recipe. */
    fun problems(
        pipeline: String,
        recipe: Recipe,
        context: RecipeContext = RecipeContext()
    ): List<RecipeProblem> = Check(pipeline, recipe, context).run()

    /** All problems in one recipe written as JSON; a recipe that will not decode is itself a problem. */
    fun problems(
        pipeline: String,
        text: String,
        context: RecipeContext = RecipeContext()
    ): List<RecipeProblem> {
        val recipe = try {
            RecipeJson.format.decodeFromString(Recipe.serializer(), text)
        } catch (error: Exception) {
            val detail = error.message?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }
                ?: "the decoder gave no reason"
            return listOf(RecipeProblem(pipeline, "", "does not fit the recipe schema: $detail"))
        }
        return problems(pipeline, recipe, context)
    }

    private class Check(
        private val pipeline: String,
        private val recipe: Recipe,
        private val context: RecipeContext
    ) {
        private val problems = mutableListOf<RecipeProblem>()
        private var patternCount = 0
        private val fetchRules = RecipeFetchRules(recipe, ::bad)

        fun run(): List<RecipeProblem> {
            site()
            cross()
            latest()
            history()
            article()
            RecipeLeaves(recipe, context, ::bad, ::pattern).run()
            if (patternCount > MAX_PATTERNS) {
                bad("", "a pipeline has more than $MAX_PATTERNS patterns ($patternCount)")
            }
            return problems
        }

        private fun bad(path: String, message: String) {
            problems += RecipeProblem(pipeline, path, message)
        }

        private fun pattern(path: String, value: RecipePattern, oneGroup: Boolean) {
            patternCount++
            val source = value.source
            if (source.length > MAX_PATTERN_CHARS) {
                bad(path, "a pattern is longer than $MAX_PATTERN_CHARS characters")
            }
            val compiled = runCatching { Pattern.compile(source) }.getOrNull()
            if (compiled == null) {
                bad(path, "a pattern does not compile")
                return
            }
            if (oneGroup && compiled.matcher("").groupCount() > 1) {
                bad(path, "match, identity and url patterns need at most one group")
            }
        }

        private fun site() {
            recipe.site.headers?.let { fetchRules.headers("site.headers", it) }
            val robots = recipe.site.robots
            if (robots?.ignore == true && robots.reason.isNullOrBlank()) {
                bad("site.robots", "robots ignore needs a reason")
            }
        }

        private fun cross() {
            val latest = recipe.latest
            val missing = recipe.history is History.Missing
            if (latest is Listing.SameAsHistory && missing) {
                bad("latest.same_as", "same_as history needs a history list")
            }
            if (recipe.history is History.Pages && historyParserIsLatest() &&
                latest is Listing.SameAsHistory
            ) {
                bad("history.parse", "history cannot take the latest parser when latest is history")
            }
        }

        private fun latest() {
            val latest = recipe.latest
            if (latest !is Listing.Own) return
            val lists = latest.lists.orEmpty()
            if (lists.size > MAX_LISTS) {
                bad("latest.lists", "latest has more than $MAX_LISTS lists")
            }
            val historyNames = historyListIds()
            latest.covers.forEachIndexed { index, name ->
                if (name !in historyNames) {
                    bad("latest.covers[$index]", "covers names no history list: $name")
                }
            }
            lists.forEachIndexed { index, list ->
                list.covers?.forEachIndexed { coverIndex, name ->
                    if (name !in historyNames) {
                        bad(
                            "latest.lists[$index].covers[$coverIndex]",
                            "covers names no history list: $name"
                        )
                    }
                }
            }
            fetchRules.check(latest.fetch, "latest.fetch", emptySet())
            latest.fill?.forEachIndexed { index, fill ->
                fetchRules.check(fill, "latest.fill[$index]", emptySet())
            }
            ParseShape.check(latest.parse, "latest.parse", ::bad)
        }

        private fun history() {
            val history = recipe.history
            if (history !is History.Pages) return
            val lists = history.lists
            if (lists.size > MAX_LISTS) {
                bad("history.lists", "history has more than $MAX_LISTS lists")
            }
            if (lists.isEmpty()) {
                bad("history.lists", "history needs at least one list")
            }
            val parse = historyParse()
            if (parse != null) {
                val dates = listDates(parse)
                val titles = listTitles(parse)
                val fill = history.fill.orEmpty()
                val fromFill = fill.withIndex().filter { (_, step) ->
                    FillField.TITLE in fields(step) || FillField.TIME in fields(step)
                }
                if (history.joinsHome) {
                    fromFill.forEach { (index, _) ->
                        bad(
                            "history.fill[$index]",
                            "joins_home cannot take a title or a date from fill"
                        )
                    }
                    if (!dates || !titles) {
                        bad("history", "joins_home needs titles and dates from the list")
                    }
                }
                val fillDate = fill.any { FillField.TIME in fields(it) }
                if (!dates && !fillDate) {
                    bad("history", "history needs a date from the list or fill")
                }
            }
            val slack = history.orderSlackMinutes
            if (slack < 0 || slack > 2880) {
                bad("history.order_slack_minutes", "order_slack_minutes is 0 to 2880")
            }
            val pager = history.pager
            if (slack > 0 &&
                (pager is Pager.Time || pager is Pager.Date || pager is Pager.Segments)
            ) {
                bad(
                    "history.order_slack_minutes",
                    "order_slack_minutes must be 0 with a time, date or segments pager"
                )
            }
            if (pager is Pager.Offset && pager.step < 1) {
                bad("history.pager.step", "an offset pager step is at least 1")
            }
            datePager(pager)
            val allowed = pagerPlaceholders(pager)
            val used = fetchRules.check(history.fetch, "history.fetch", allowed)
            history.fill?.forEachIndexed { index, fill ->
                fetchRules.check(fill, "history.fill[$index]", emptySet())
            }
            val required = requiredPlaceholders(pager)
            if (required.isNotEmpty() && used.none { it in required }) {
                bad(
                    "history.pager",
                    "a ${pagerName(pager)} pager must use a {${required.first()}} placeholder"
                )
            }
        }

        private fun article() {
            val article = recipe.article
            if (article.from.isEmpty()) {
                bad("article.from", "article needs at least one source")
            }
            val hasRef = latestRef() || historyRef()
            val hasBody = latestBody() || historyBody()
            article.from.forEachIndexed { index, source ->
                val path = "article.from[$index]"
                when (source.kind) {
                    ArticleAs.JSON -> if (!hasRef && source.fetch != null &&
                        fetchRules.hasPlaceholder(source.fetch, "ref")
                    ) {
                        bad("$path.fetch.url", "a json entry needs a ref from a list")
                    }

                    ArticleAs.INLINE -> if (!hasBody) {
                        bad("$path.as", "an inline entry needs a body from a list")
                    }

                    ArticleAs.PAGE, ArticleAs.EXCERPT -> Unit
                }
                source.fetch?.let {
                    fetchRules.check(it, "$path.fetch", setOf("url", "ref"))
                }
            }
        }

        private fun datePager(pager: Pager) {
            if (pager !is Pager.Date) return
            if (pager.step == DateStep.WEEK && pager.weekday == null) {
                bad("history.pager.weekday", "a weekly date pager needs a weekday")
            }
            if (pager.step == DateStep.DAY && pager.weekday != null) {
                bad("history.pager.weekday", "a weekday belongs only to a week step")
            }
        }

        private fun historyParserIsLatest(): Boolean {
            val history = recipe.history
            return history is History.Pages && history.parse is HistoryParse.Latest
        }

        private fun historyListIds(): Set<String> {
            val history = recipe.history
            return if (history is History.Pages) {
                history.lists.map(
                    HistoryList::id
                ).toSet()
            } else {
                emptySet()
            }
        }

        private fun latestParse(): Parse? = (recipe.latest as? Listing.Own)?.parse

        private fun historyParse(): Parse? {
            val history = recipe.history as? History.Pages ?: return null
            return when (val parser = history.parse) {
                is HistoryParse.Latest -> latestParse()
                is HistoryParse.Given -> parser.parse
            }
        }

        private fun fields(fill: Fill): List<FillField> = when (fill) {
            is Fill.FromPage -> fill.fields
            is Fill.FromListing -> fill.fields
        }

        private fun latestRef(): Boolean = latestParse()?.ref != null
        private fun historyRef(): Boolean = historyParse()?.ref != null

        private fun latestBody(): Boolean = listBody(latestParse())

        private fun historyBody(): Boolean = listBody(historyParse())

        /** RSS and sitemap carry the text, just as they carry dates and titles. */
        private fun listBody(parse: Parse?): Boolean =
            parse != null && (parse.kind == ParseAs.RSS || parse.body != null)

        private fun listDates(parse: Parse): Boolean =
            parse.kind == ParseAs.RSS || parse.kind == ParseAs.SITEMAP || parse.time != null

        private fun listTitles(parse: Parse): Boolean =
            parse.kind == ParseAs.RSS || parse.kind == ParseAs.SITEMAP || parse.title != null

        private fun pagerPlaceholders(pager: Pager): Set<String> = when (pager) {
            is Pager.Time -> setOf("before")
            is Pager.Page -> setOf("page")
            is Pager.Offset -> setOf("offset", "offset:number")
            is Pager.Next -> setOf("next")
            is Pager.Date -> setOf("yyyy", "yy", "MM", "dd")
            is Pager.None, is Pager.Segments -> emptySet()
        }

        private fun requiredPlaceholders(pager: Pager): Set<String> = when (pager) {
            is Pager.Time, is Pager.Page, is Pager.Offset, is Pager.Next, is Pager.Date ->
                pagerPlaceholders(pager)

            is Pager.None, is Pager.Segments -> emptySet()
        }

        private fun pagerName(pager: Pager): String = when (pager) {
            is Pager.None -> "none"
            is Pager.Time -> "time"
            is Pager.Page -> "page"
            is Pager.Offset -> "offset"
            is Pager.Next -> "next"
            is Pager.Date -> "date"
            is Pager.Segments -> "segments"
        }
    }
}

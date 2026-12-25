package xyz.navinda.ceylonnews.ingest.engine.list

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.engine.ImageRef
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListDateFactory
import xyz.navinda.ceylonnews.ingest.engine.ListPageRequest
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractorReader
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.net.ExpectedContent
import xyz.navinda.ceylonnews.ingest.net.FetchResource
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Fill
import xyz.navinda.ceylonnews.ingest.recipe.FillField
import xyz.navinda.ceylonnews.ingest.recipe.ImageSource
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeDefaults
import xyz.navinda.ceylonnews.ingest.recipe.Value

/** Completes missing card fields from a story page or from a second listing. */
internal class ListFill(private val network: ListFetcher, private val dates: ListDateFactory) {
    suspend fun fill(items: List<Item>, request: ListPageRequest): List<Item> {
        var current = items
        request.fill.orEmpty().take(MAX_FILL_STEPS).forEach { step ->
            current = when (step) {
                is Fill.FromPage -> fillFromPage(current, step, request)
                is Fill.FromListing -> fillFromListing(current, step, request)
            }
        }
        return current.map { item ->
            val missing = CardRules.noTitle(item.titleRaw)
            if (missing != null) item.copy(rejected = missing) else item
        }
    }

    private suspend fun fillFromPage(
        items: List<Item>,
        step: Fill.FromPage,
        request: ListPageRequest
    ): List<Item> {
        val fields = step.fields
        val maximum = step.max.coerceIn(0, RecipeDefaults.FILL_PAGE_MAX_CEILING)
        var fetched = 0
        return items.map { item ->
            currentCoroutineContext().ensureActive()
            if (fetched >= maximum || !misses(item, fields)) {
                item
            } else {
                fetched++
                fillPageItem(item, fields, request)
            }
        }
    }

    private suspend fun fillPageItem(
        item: Item,
        fields: List<FillField>,
        request: ListPageRequest
    ): Item {
        val recipe = request.recipe
        val template = recipe.article.from.firstOrNull {
            it.kind == ArticleAs.PAGE && it.fetch != null
        }?.fetch ?: Fetch(url = "{" + "url}")
        val values = request.values + mapOf(
            "url" to item.url,
            "ref" to item.ref.orEmpty()
        )
        val fetch = Placeholders.expand(template, values)
        val outcome = network.fetch(
            fetch = fetch,
            values = values,
            sourceId = request.sourceId,
            site = recipe.site,
            browser = recipe.browser,
            lane = request.lane,
            budget = request.budget,
            validators = null,
            expected = ExpectedContent.HTML,
            resource = FetchResource.PAGE
        )
        if (outcome !is FetchOutcome.Success) return item
        val answer = outcome.answer
        val pageDates = dates.datesFor(recipe, answer.answerNow)
        val source = ExtractionSource.ofPage(answer.text, answer.finalUrl)
        var title = item.titleRaw
        var time = item.time
        var image = item.image
        if (FillField.TITLE in fields && title.isBlank()) {
            title = CardRules.title(ExtractorReader.read(recipe.article.title, source), recipe.card)
        }
        if (FillField.TIME in fields && time == null) {
            time = StoryReading.time(recipe.article.published, source, pageDates)
        }
        if (FillField.IMAGE in fields && image == null) {
            image = pageImage(recipe, source, answer.finalUrl)
        }
        return item.copy(
            titleRaw = title,
            time = time,
            image = image,
            rawArticle = RawArticle(
                url = item.url,
                finalUrl = answer.finalUrl,
                ref = item.ref,
                status = answer.status,
                contentType = answer.headers?.get("Content-Type"),
                fetchedAt = answer.fetchedAt,
                content = answer.text,
                title = title.takeIf { it.isNotBlank() },
                time = time,
                image = image,
                inlineBody = item.inlineBody,
                excerpt = item.excerptRaw
            )
        )
    }

    private suspend fun fillFromListing(
        items: List<Item>,
        step: Fill.FromListing,
        request: ListPageRequest
    ): List<Item> {
        val recipe = request.recipe
        val outcome = network.fetch(
            fetch = step.fetch,
            values = request.values,
            sourceId = request.sourceId,
            site = recipe.site,
            browser = recipe.browser,
            lane = request.lane,
            budget = request.budget,
            validators = null,
            expected = ListAnswerRules.expected(step.parse),
            resource = FetchResource.LIST
        )
        if (outcome !is FetchOutcome.Success) return items
        val answer = outcome.answer
        val pageDates = dates.datesFor(recipe, answer.answerNow)
        val parsed = try {
            ListParser.parse(step.parse, answer.text, answer.finalUrl, pageDates)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return items
        }
        if (parsed.sitemapIndex) return items
        val base = ListAnswerRules.baseUrl(step.parse, answer.finalUrl)
        val byKey = mutableMapOf<String, RawStory>()
        parsed.items.forEach { story ->
            currentCoroutineContext().ensureActive()
            val resolved = LinkRules.absolute(story.url, base, recipe.site) ?: return@forEach
            val linked = LinkRules.apply(resolved, recipe.site, request.links) ?: return@forEach
            LinkRules.keys(linked, recipe.site).forEach { key ->
                byKey.putIfAbsent(ListAnswerRules.keyIdentity(key), story)
            }
        }
        val fields = step.fields
        return items.map { item ->
            currentCoroutineContext().ensureActive()
            if (!misses(item, fields)) return@map item
            val story = item.keys.firstNotNullOfOrNull {
                byKey[ListAnswerRules.keyIdentity(it)]
            } ?: return@map item
            var title = item.titleRaw
            var excerpt = item.excerptRaw
            var time = item.time
            var image = item.image
            if (FillField.TITLE in fields && title.isBlank()) {
                title = CardRules.title(story.title, recipe.card)
            }
            if (FillField.EXCERPT in fields && excerpt.isNullOrBlank()) {
                excerpt = CardRules.excerpt(story.excerpt, recipe.card)
            }
            if (FillField.TIME in fields && time == null) {
                time = story.time
            }
            if (FillField.IMAGE in fields && image == null) {
                image = image(story.image, base)
            }
            item.copy(
                titleRaw = title,
                excerptRaw = excerpt,
                time = time,
                image = image
            )
        }
    }

    private fun pageImage(
        recipe: Recipe,
        source: ExtractionSource,
        address: String
    ): ImageRef? {
        val config = recipe.article.image
        config.from.forEach { origin ->
            val given = origin as? ImageSource.Given ?: return@forEach
            val candidate = ExtractorReader.read(Value.One(given.extractor), source)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: return@forEach
            if (rejectedImage(candidate, recipe)) return@forEach
            val url = address.toHttpUrlOrNull()?.resolve(candidate) ?: return@forEach
            if (url.scheme == "http" || url.scheme == "https") {
                return ImageRef(url.toString())
            }
        }
        return null
    }

    private fun rejectedImage(candidate: String, recipe: Recipe): Boolean =
        recipe.article.image.reject.any { pattern ->
            Patterns.compile(pattern)?.matcher(candidate)?.let { matcher ->
                runCatching { matcher.find() }.getOrDefault(false)
            } == true
        }

    private fun image(raw: String?, base: HttpUrl): ImageRef? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val url = base.resolve(value) ?: return null
        return ImageRef(url.toString()).takeIf { url.scheme == "http" || url.scheme == "https" }
    }

    private fun misses(item: Item, fields: List<FillField>): Boolean =
        (FillField.TITLE in fields && item.titleRaw.isBlank()) ||
            (FillField.EXCERPT in fields && item.excerptRaw.isNullOrBlank()) ||
            (FillField.TIME in fields && item.time == null) ||
            (FillField.IMAGE in fields && item.image == null)

    private companion object {
        const val MAX_FILL_STEPS = 3
    }
}

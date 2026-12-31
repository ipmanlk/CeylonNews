package xyz.navinda.ceylonnews.ingest.engine.list

import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.FillLookup
import xyz.navinda.ceylonnews.ingest.engine.ImageRef
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListDateFactory
import xyz.navinda.ceylonnews.ingest.engine.ListPageRequest
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractorReader
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.engine.fetch.FetchOutcome
import xyz.navinda.ceylonnews.ingest.engine.fetch.ListFetcher
import xyz.navinda.ceylonnews.ingest.engine.fetch.Placeholders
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

/** Completes missing card fields from stored stories, a story page or another listing. */
internal class ListFill(
    private val network: ListFetcher,
    private val dates: ListDateFactory,
    private val lookup: FillLookup = FillLookup.NONE
) {
    private sealed interface PageOutcome {
        data class Success(val item: Item) : PageOutcome

        data class Gone(val item: Item) : PageOutcome
    }

    private data object FailedPage : PageOutcome

    suspend fun fill(items: List<Item>, request: ListPageRequest): List<Item> {
        val pipelineId = request.pipelineId
        val stored = if (pipelineId != null) {
            val keys = items.filter { it.rejected == null }
                .flatMap(::lookupKeys)
                .distinct()
            if (keys.isEmpty()) emptyList() else lookup.stored(pipelineId, keys)
        } else {
            emptyList()
        }
        val storedByKey = stored
            .flatMap { entry -> entry.keys.map { key -> key to entry } }
            .groupBy({ it.first }, { it.second })
        val now = if (pipelineId != null) network.now() else null
        val attempts = Array(items.size) { index ->
            attemptState(items[index], storedByKey)
        }
        var current = applyStored(items, storedByKey)
        val blocked = BooleanArray(items.size)
        request.fill.orEmpty().take(MAX_FILL_STEPS).forEach { step ->
            current = when (step) {
                is Fill.FromPage -> fillFromPage(
                    current,
                    step,
                    request,
                    blocked,
                    attempts,
                    pipelineId,
                    now
                )

                is Fill.FromListing -> fillFromListing(current, step, request, blocked)
            }
        }
        return current.mapIndexed { index, item ->
            when {
                item.rejected != null -> item

                item.title.isNotBlank() -> item.copy(filled = true)

                blocked[index] -> item.copy(filled = false)

                else -> item.copy(
                    filled = false,
                    rejected = CardRules.noTitle(item.title)
                )
            }
        }
    }

    private suspend fun fillFromPage(
        items: List<Item>,
        step: Fill.FromPage,
        request: ListPageRequest,
        blocked: BooleanArray,
        attempts: Array<AttemptState>,
        pipelineId: String?,
        now: Instant?
    ): List<Item> {
        val fields = step.fields
        val maximum = step.max.coerceIn(0, RecipeDefaults.FILL_PAGE_MAX_CEILING)
        val startedAt = network.now()
        var fetched = 0

        // Opening every page can take longer than one older-stories request may, and that
        // request would then lose them all. The pages left over wait for the next request.
        fun outOfTime(): Boolean = request.lane == Lane.SCROLL && fetched > 0 &&
            Duration.between(startedAt, network.now()) >= SCROLL_FILL_TIME

        return items.mapIndexed { index, item ->
            currentCoroutineContext().ensureActive()
            val needsTitle = titleMissing(item, fields)
            when {
                item.rejected != null -> item

                !misses(item, fields) -> item

                !attempts[index].canOpen(now) -> {
                    if (needsTitle) blocked[index] = true
                    item
                }

                fetched >= maximum || outOfTime() -> {
                    if (needsTitle) blocked[index] = true
                    item
                }

                else -> {
                    fetched++
                    when (val outcome = fillPageItem(item, fields, request)) {
                        is PageOutcome.Gone -> outcome.item

                        FailedPage -> {
                            if (needsTitle) blocked[index] = true
                            item
                        }

                        is PageOutcome.Success -> {
                            val filled = outcome.item
                            if (pipelineId != null && now != null && misses(filled, fields)) {
                                lookup.recordAttempt(
                                    pipelineId,
                                    lookupKeys(filled),
                                    now
                                )
                            }
                            filled
                        }
                    }
                }
            }
        }
    }

    /** The page's fields, or why it could not give them. */
    private suspend fun fillPageItem(
        item: Item,
        fields: List<FillField>,
        request: ListPageRequest
    ): PageOutcome {
        val recipe = request.recipe
        val template = recipe.article.from.firstOrNull {
            it.kind == ArticleAs.PAGE && it.fetch != null
        }?.fetch ?: Fetch(url = "{url}")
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
        if (outcome !is FetchOutcome.Success) {
            val gone = outcome is FetchOutcome.Failed &&
                (outcome.status == 404 || outcome.status == 410)
            return if (gone) {
                PageOutcome.Gone(
                    item.copy(
                        filled = false,
                        rejected = CardRules.GONE
                    )
                )
            } else {
                FailedPage
            }
        }
        val answer = outcome.answer
        val pageDates = dates.datesFor(recipe, answer.answerNow)
        val source = ExtractionSource.ofPage(answer.text, answer.finalUrl)
        var titleRaw = item.titleRaw
        var title = item.title
        var time = item.time
        var image = item.image
        if (FillField.TITLE in fields && title.isBlank()) {
            titleRaw = ExtractorReader.read(recipe.article.title, source)?.trim().orEmpty()
            title = CardRules.title(titleRaw, recipe.card)
        }
        if (FillField.TIME in fields && time == null) {
            time = StoryReading.time(recipe.article.published, source, pageDates)
        }
        if (FillField.IMAGE in fields && image == null) {
            image = pageImage(recipe, source, answer.finalUrl)
        }
        return PageOutcome.Success(
            item.copy(
                titleRaw = titleRaw,
                title = title,
                filled = title.isNotBlank(),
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
                    answerNow = answer.answerNow,
                    title = title.takeIf { it.isNotBlank() },
                    time = time,
                    image = image,
                    inlineBody = item.inlineBody,
                    excerpt = item.excerpt
                )
            )
        )
    }

    private suspend fun fillFromListing(
        items: List<Item>,
        step: Fill.FromListing,
        request: ListPageRequest,
        blocked: BooleanArray
    ): List<Item> {
        // A second listing costs a whole download, so it is read only when a story needs it.
        if (items.none { it.rejected == null && misses(it, step.fields) }) return items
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
        if (outcome !is FetchOutcome.Success) {
            blockTitles(items, step.fields, blocked)
            return items
        }
        val answer = outcome.answer
        val pageDates = dates.datesFor(recipe, answer.answerNow)
        val parsed = try {
            ListParser.parse(step.parse, answer.text, answer.finalUrl, pageDates)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            blockTitles(items, step.fields, blocked)
            return items
        }
        if (parsed.sitemapIndex) {
            blockTitles(items, step.fields, blocked)
            return items
        }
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
        return items.mapIndexed { index, item ->
            currentCoroutineContext().ensureActive()
            when {
                item.rejected != null -> item

                !misses(item, fields) -> item

                else -> {
                    val story = item.keys.firstNotNullOfOrNull {
                        byKey[ListAnswerRules.keyIdentity(it)]
                    } ?: return@mapIndexed item
                    var titleRaw = item.titleRaw
                    var title = item.title
                    var excerptRaw = item.excerptRaw
                    var excerpt = item.excerpt
                    var time = item.time
                    var image = item.image
                    if (titleMissing(item, fields)) {
                        titleRaw = story.title.orEmpty()
                        title = CardRules.title(titleRaw, recipe.card)
                    }
                    if (FillField.EXCERPT in fields && excerpt.isNullOrBlank()) {
                        excerptRaw = story.excerpt
                        excerpt = CardRules.excerpt(excerptRaw, recipe.card)
                    }
                    if (FillField.TIME in fields && time == null) {
                        time = story.time
                    }
                    if (FillField.IMAGE in fields && image == null) {
                        image = image(story.image, base)
                    }
                    item.copy(
                        titleRaw = titleRaw,
                        title = title,
                        filled = title.isNotBlank(),
                        excerptRaw = excerptRaw,
                        excerpt = excerpt,
                        time = time,
                        image = image
                    )
                }
            }
        }
    }

    private fun blockTitles(items: List<Item>, fields: List<FillField>, blocked: BooleanArray) {
        if (FillField.TITLE !in fields) return
        items.forEachIndexed { index, item ->
            if (item.rejected == null && item.title.isBlank()) blocked[index] = true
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

    private fun titleMissing(item: Item, fields: List<FillField>): Boolean =
        FillField.TITLE in fields && item.title.isBlank()

    private fun misses(item: Item, fields: List<FillField>): Boolean =
        titleMissing(item, fields) ||
            (FillField.EXCERPT in fields && item.excerpt.isNullOrBlank()) ||
            (FillField.TIME in fields && item.time == null) ||
            (FillField.IMAGE in fields && item.image == null)

    private companion object {
        const val MAX_FILL_STEPS = 3

        /** How long an older-stories request may keep opening story pages. */
        val SCROLL_FILL_TIME: Duration = Duration.ofSeconds(4)
    }
}

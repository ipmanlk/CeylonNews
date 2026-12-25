package xyz.navinda.ceylonnews.ingest.engine

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.FetchBody
import xyz.navinda.ceylonnews.ingest.recipe.HeaderValues
import xyz.navinda.ceylonnews.ingest.recipe.Site

/** Values substituted into a request's placeholders. */
internal data class PlaceholderContext(
    val url: String,
    val ref: String?,
    val tokens: Map<String, String>
)

internal sealed interface ExpandedFetch {
    data class Ok(val fetch: Fetch) : ExpandedFetch

    data class Failed(val detail: String) : ExpandedFetch
}

/** Expands site, url, ref and prepare placeholders across one request. */
internal object ArticlePlaceholders {
    private val DOUBLE = Regex("\\{\\{([A-Za-z_][A-Za-z0-9_]*)\\}\\}")
    private val SINGLE = Regex("\\{([A-Za-z_][A-Za-z0-9_]*)\\}")

    fun expand(site: Site, fetch: Fetch, context: PlaceholderContext): ExpandedFetch = try {
        val url = expandUrl(fetch.url, site, context)
        val query = fetch.query?.let { values ->
            val output = LinkedHashMap<String, JsonElement>()
            for ((name, element) in values) {
                val expanded = expandJson(element, site, context)
                if (!isEmptyQueryValue(expanded)) output[name] = expanded
            }
            output
        }
        val headers = fetch.headers?.let { values ->
            HeaderValues(
                values.values.mapValues { (_, value) ->
                    value?.let { expandRaw(it, site, context) }
                }
            )
        }
        val body = fetch.body?.let { expandBody(it, site, context) }
        ExpandedFetch.Ok(
            Fetch(
                url = url,
                via = fetch.via,
                method = fetch.method,
                query = query,
                headers = headers,
                body = body,
                prepare = null,
                browser = fetch.browser
            )
        )
    } catch (failure: PlaceholderFailure) {
        ExpandedFetch.Failed(failure.detail)
    }

    private fun isEmptyQueryValue(element: JsonElement): Boolean = when (element) {
        is JsonNull -> true
        is JsonPrimitive -> element.isString && element.content.isEmpty()
        else -> false
    }

    private fun expandJson(
        element: JsonElement,
        site: Site,
        context: PlaceholderContext
    ): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.mapValues { (_, value) ->
                expandJson(value, site, context)
            }
        )

        is JsonArray -> JsonArray(element.map { value -> expandJson(value, site, context) })

        is JsonPrimitive -> if (element.isString) {
            JsonPrimitive(expandRaw(element.content, site, context))
        } else {
            element
        }
    }

    private fun expandBody(
        body: FetchBody,
        site: Site,
        context: PlaceholderContext
    ): FetchBody = when (body) {
        is FetchBody.Json -> FetchBody.Json(expandJson(body.json, site, context))

        is FetchBody.Form -> FetchBody.Form(
            body.form.mapValues { (_, value) ->
                expandRaw(value, site, context)
            }
        )

        is FetchBody.Text -> FetchBody.Text(expandRaw(body.text, site, context))
    }

    private fun expandUrl(
        template: String,
        site: Site,
        context: PlaceholderContext
    ): String {
        if (template.trim() == "{url}") return context.url
        val withSite = replaceSite(template, site)
        val expanded = replaceSingle(withSite, context, encode = true)
        if (DOUBLE.containsMatchIn(expanded) || SINGLE.containsMatchIn(expanded)) {
            throw PlaceholderFailure("unresolved_placeholder")
        }
        return expanded
    }

    private fun expandRaw(
        input: String,
        site: Site,
        context: PlaceholderContext
    ): String {
        val withSite = replaceSite(input, site)
        val expanded = replaceSingle(withSite, context, encode = false)
        if (DOUBLE.containsMatchIn(expanded) || SINGLE.containsMatchIn(expanded)) {
            throw PlaceholderFailure("unresolved_placeholder")
        }
        return expanded
    }

    private fun replaceSite(input: String, site: Site): String {
        var output = input
        var match = DOUBLE.find(output)
        while (match != null) {
            val name = match.groupValues[1]
            if (name != "site") throw PlaceholderFailure("unknown_placeholder")
            val domain = site.domains.firstOrNull()
                ?.trim()
                ?.trim('.')
                ?.trimEnd('/')
                ?.takeIf { it.isNotEmpty() }
                ?: throw PlaceholderFailure("unknown_placeholder")
            output = output.replaceRange(match.range, "https://$domain")
            match = DOUBLE.find(output)
        }
        return output
    }

    private fun replaceSingle(
        input: String,
        context: PlaceholderContext,
        encode: Boolean
    ): String {
        val output = StringBuilder()
        var last = 0
        var match = SINGLE.find(input)
        while (match != null) {
            val name = match.groupValues[1]
            val value = when (name) {
                "url" -> context.url

                "ref" -> context.ref.orEmpty()

                else -> context.tokens[name]
                    ?: throw PlaceholderFailure("unresolved_placeholder")
            }
            output.append(input, last, match.range.first)
            output.append(if (encode) encodeUrlValue(value) else value)
            last = match.range.last + 1
            match = SINGLE.find(input, last)
        }
        output.append(input, last, input.length)
        return output.toString()
    }

    private fun encodeUrlValue(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.toString()).replace("+", "%20")

    private class PlaceholderFailure(val detail: String) : RuntimeException(detail)
}

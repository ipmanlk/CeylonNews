package xyz.navinda.ceylonnews.ingest.recipe

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Fetch, address and placeholder checks shared by the latest, history and article
 * rules. Problems go back through [report] so they land in the recipe's own list.
 */
internal class RecipeFetchRules(
    private val recipe: Recipe,
    private val report: (String, String) -> Unit
) {
    fun check(fetch: Fetch, path: String, allowed: Set<String>): Set<String> {
        val tokens = mutableSetOf<String>()
        check(fetch, path, allowed, false, tokens)
        return tokens
    }

    fun check(fill: Fill, path: String, allowed: Set<String>) {
        if (fill !is Fill.FromListing) return
        check(fill.fetch, "$path.fetch", allowed)
        ParseShape.check(fill.parse, "$path.parse", report)
    }

    fun headers(path: String, values: HeaderValues?) {
        values?.values?.forEach { (name, value) ->
            if (value != null && name.lowercase() in FORBIDDEN_HEADERS) {
                report("$path.$name", "a recipe cannot set the $name header")
            }
        }
    }

    fun hasPlaceholder(fetch: Fetch, name: String): Boolean =
        texts(fetch, "").any { (_, text) -> name in findPlaceholders(text) }

    private fun check(
        fetch: Fetch,
        path: String,
        allowed: Set<String>,
        inPrepare: Boolean,
        tokens: MutableSet<String>
    ) {
        val taken = fetch.prepare?.take?.keys.orEmpty()
        val names = allowed + taken
        address(fetch.url, "$path.url")
        texts(fetch, path).forEach { (leafPath, text) ->
            findPlaceholders(text).forEach { name ->
                tokens += name
                if (name !in names) {
                    report(leafPath, "unknown placeholder {$name}")
                }
            }
        }
        headers("$path.headers", fetch.headers)
        if (fetch.method == HttpMethod.POST && Via.BROWSER in fetch.via) {
            report(path, "POST cannot use the browser")
        }
        val prepare = fetch.prepare ?: return
        val preparePath = "$path.prepare"
        if (inPrepare) {
            report(preparePath, "prepare cannot contain another prepare")
        } else {
            check(prepare.fetch, "$preparePath.fetch", allowed, true, tokens)
        }
    }

    private fun address(url: String, path: String) {
        val text = url.trim()
        if (text == "{url}" || text == "{next}") return
        val schemeEnd = text.indexOf("://")
        if (schemeEnd < 0 || !text.substring(0, schemeEnd).equals("https", ignoreCase = true)) {
            report(path, "the address must use HTTPS")
        }
        val rest = if (schemeEnd >= 0) text.substring(schemeEnd + 3) else text
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringBefore(':').lowercase()
        if (host.isEmpty() || host.contains('{') || host == "localhost" ||
            host.startsWith("[") || dottedQuad.matches(host)
        ) {
            report(path, "the address must name a public host")
            return
        }
        val domains = recipe.site.domains.map(String::lowercase)
        val hosts = recipe.site.hosts.orEmpty().map(String::lowercase)
        val inside = domains.any { host == it || host.endsWith(".$it") } || host in hosts
        if (!inside) {
            report(path, "the host $host is not in site.domains or site.hosts")
        }
    }

    private fun texts(fetch: Fetch, path: String): List<Pair<String, String>> {
        val texts = mutableListOf("$path.url" to fetch.url)
        fetch.query?.forEach { (name, value) ->
            texts += strings(value, "$path.query.$name")
        }
        when (val body = fetch.body) {
            is FetchBody.Json -> texts += strings(body.json, "$path.body.json")

            is FetchBody.Form -> body.form.forEach { (name, text) ->
                texts += "$path.body.form.$name" to text
            }

            is FetchBody.Text -> texts += "$path.body.text" to body.text

            null -> Unit
        }
        fetch.headers?.values?.forEach { (name, value) ->
            value?.let { texts += "$path.headers.$name" to it }
        }
        return texts
    }

    private fun strings(
        value: JsonElement,
        path: String
    ): List<Pair<String, String>> = when (value) {
        is JsonObject -> value.entries.flatMap { (name, child) ->
            strings(child, if (path.isEmpty()) name else "$path.$name")
        }

        is JsonArray -> value.flatMapIndexed { index, child -> strings(child, "$path[$index]") }

        is JsonPrimitive -> if (value.isString) listOf(path to value.content) else emptyList()
    }

    private fun findPlaceholders(text: String): List<String> {
        val cleaned = DOUBLE_BRACES.replace(text, "")
        return SINGLE_BRACES.findAll(cleaned).map { it.groupValues[1] }.toList()
    }

    private companion object {
        val DOUBLE_BRACES = Regex("\\{\\{[^{}]*\\}\\}")
        val SINGLE_BRACES = Regex("\\{([^{}]+)\\}")
        val dottedQuad = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")
        val FORBIDDEN_HEADERS = setOf(
            "host",
            "authorization",
            "connection",
            "keep-alive",
            "proxy-connection",
            "transfer-encoding",
            "upgrade",
            "te",
            "trailer"
        )
    }
}

/** The shape every parse section must have, before any field is looked at. */
internal object ParseShape {
    fun check(parse: Parse, path: String, report: (String, String) -> Unit) {
        when (parse.kind) {
            ParseAs.HTML -> {
                if (parse.items == null) report("$path.items", "html needs items")
                if (parse.url == null) report("$path.url", "html needs url")
            }

            ParseAs.JSON -> if (parse.url == null) {
                report("$path.url", "json needs url")
            }

            ParseAs.RSS, ParseAs.SITEMAP -> if (parse.items != null) {
                report("$path.items", "rss and sitemap need no items")
            }
        }
        if (parse.embedded != null && parse.kind != ParseAs.JSON) {
            report("$path.embedded", "embedded is only for json")
        }
    }
}

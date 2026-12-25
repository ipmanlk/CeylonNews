package xyz.navinda.ceylonnews.ingest.net

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.FetchBody
import xyz.navinda.ceylonnews.ingest.recipe.HeaderValues
import xyz.navinda.ceylonnews.ingest.recipe.HttpMethod
import xyz.navinda.ceylonnews.ingest.recipe.Site

internal val BLOCKED_HEADERS = setOf(
    "host",
    "authorization",
    "proxy-authorization",
    "connection",
    "keep-alive",
    "proxy-connection",
    "transfer-encoding",
    "upgrade",
    "http2-settings",
    "te",
    "trailer",
    "content-length"
)

internal val CROSS_ORIGIN_STRIPPED_HEADERS = setOf(
    "authorization",
    "cookie",
    "proxy-authorization",
    "if-none-match",
    "if-modified-since"
)

internal data class RemovedHeaderNames(val names: Set<String>)

internal data class MergedHeaders(
    val headers: Map<String, String>,
    val removedDefaults: Set<String>
)

internal data class RequestTemplate(
    val url: HttpUrl,
    val method: HttpMethod,
    val headers: Map<String, String>,
    val removedDefaults: Set<String>,
    val body: ByteArray?,
    val bodyContentType: String?
)

private fun normalizedHost(value: String): String =
    value.trim().lowercase().trimStart('.').trimEnd('.')

private fun siteDomains(site: Site): List<String> =
    site.domains.map(::normalizedHost).filter { it.isNotEmpty() }

private fun siteHosts(site: Site): List<String> =
    site.hosts.orEmpty().map(::normalizedHost).filter { it.isNotEmpty() }

internal fun isPublisherDomain(host: String, site: Site): Boolean {
    val lower = normalizedHost(host)
    return siteDomains(site).any { lower == it || lower.endsWith(".$it") }
}

internal fun isAllowedHost(host: String, site: Site): Boolean =
    isPublisherDomain(host, site) || normalizedHost(host) in siteHosts(site)

/**
 * Accepts only HTTPS publisher addresses. A plain HTTP address on a publisher domain
 * is upgraded to HTTPS; HTTP on a shared host and addresses outside the site are refused.
 */
internal fun prepareUrl(raw: String, site: Site): HttpUrl? {
    val parsed = raw.toHttpUrlOrNull() ?: return null
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
    if (!isAllowedHost(parsed.host, site)) return null
    if (parsed.isHttps) return parsed
    if (!isPublisherDomain(parsed.host, site)) return null
    return parsed.newBuilder().scheme("https").build()
}

internal fun buildUrl(base: String, query: Map<String, JsonElement>?, site: Site): HttpUrl? {
    val prepared = prepareUrl(base, site) ?: return null
    if (query.isNullOrEmpty()) return prepared
    val builder = prepared.newBuilder()
    query.forEach { (name, value) -> builder.addQueryParameter(name, queryText(value)) }
    return builder.build()
}

private fun queryText(value: JsonElement): String = when (value) {
    is JsonNull -> ""
    is JsonObject, is JsonArray -> value.toString()
    is JsonPrimitive -> value.content
}

internal fun mergeHeaders(
    defaults: Map<String, String>,
    siteHeaders: HeaderValues?,
    requestHeaders: HeaderValues?,
    validators: Validators?
): MergedHeaders {
    val values = LinkedHashMap<String, Pair<String, String>>()
    val defaultNames = defaults.keys.associateBy { it.lowercase() }
    defaults.forEach { (name, value) -> values[name.lowercase()] = name to value }
    val removed = mutableSetOf<String>()

    fun apply(overrides: HeaderValues?) {
        if (overrides == null) return
        overrides.values.forEach { (name, value) ->
            val key = name.lowercase()
            if (value == null) {
                values.remove(key)
                removed += defaultNames[key] ?: key
            } else {
                values[key] = name to value
                removed.removeAll { it.equals(name, ignoreCase = true) }
            }
        }
    }

    apply(siteHeaders)
    apply(requestHeaders)
    if (validators != null) {
        validators.etag?.let { values["if-none-match"] = "If-None-Match" to it }
        validators.lastModified?.let { values["if-modified-since"] = "If-Modified-Since" to it }
    }
    BLOCKED_HEADERS.forEach { values.remove(it) }
    val finalHeaders = values.values.associate { it.first to it.second }
    val finalLower = finalHeaders.keys.mapTo(mutableSetOf()) { it.lowercase() }
    val stillRemoved = removed.filterTo(mutableSetOf()) { it.lowercase() !in finalLower }
    return MergedHeaders(finalHeaders, stillRemoved)
}

private fun formBody(form: Map<String, String>): ByteArray =
    form.entries.joinToString("&") { (name, value) ->
        val encodedName = URLEncoder.encode(name, StandardCharsets.UTF_8)
        val encodedValue = URLEncoder.encode(value, StandardCharsets.UTF_8)
        "$encodedName=$encodedValue"
    }.toByteArray(StandardCharsets.UTF_8)

private fun bodyOf(fetch: Fetch): Pair<ByteArray?, String?> {
    if (fetch.method != HttpMethod.POST) return null to null
    return when (val body = fetch.body) {
        null -> ByteArray(0) to null

        is FetchBody.Json -> body.json.toString().toByteArray(StandardCharsets.UTF_8) to
            "application/json; charset=utf-8"

        is FetchBody.Form -> formBody(body.form) to "application/x-www-form-urlencoded"

        is FetchBody.Text -> body.text.toByteArray(StandardCharsets.UTF_8) to
            "text/plain; charset=utf-8"
    }
}

internal fun fetchTemplate(
    fetch: Fetch,
    site: Site,
    defaults: Map<String, String>,
    validators: Validators?
): RequestTemplate? {
    val url = buildUrl(fetch.url, fetch.query, site) ?: return null
    val headers = mergeHeaders(defaults, site.headers, fetch.headers, validators)
    val body = bodyOf(fetch)
    return RequestTemplate(
        url = url,
        method = fetch.method,
        headers = headers.headers,
        removedDefaults = headers.removedDefaults,
        body = body.first,
        bodyContentType = body.second
    )
}

internal fun RequestTemplate.toRequest(): Request {
    val builder = Request.Builder()
        .url(url)
        .tag(RemovedHeaderNames::class.java, RemovedHeaderNames(removedDefaults))
    headers.forEach { (name, value) -> builder.header(name, value) }
    return when (method) {
        HttpMethod.GET -> builder.get().build()

        HttpMethod.POST -> {
            val mediaType = bodyContentType?.toMediaTypeOrNull()
            val requestBody = (body ?: ByteArray(0)).toRequestBody(mediaType)
            builder.post(requestBody).build()
        }
    }
}

internal fun isRedirectStatus(status: Int): Boolean = status in setOf(300, 301, 302, 303, 307, 308)

internal fun redirectTemplate(
    current: RequestTemplate,
    target: HttpUrl,
    status: Int
): RequestTemplate {
    val switchToGet = status == 303 ||
        ((status == 301 || status == 302) && current.method == HttpMethod.POST)
    val sameOrigin = current.url.scheme == target.scheme &&
        current.url.host == target.host &&
        current.url.port == target.port
    val headers = LinkedHashMap<String, String>()
    current.headers.forEach { (name, value) ->
        val lower = name.lowercase()
        val strip = !sameOrigin && lower in CROSS_ORIGIN_STRIPPED_HEADERS
        val dropBodyHeader = switchToGet && lower == "content-type"
        if (!strip && !dropBodyHeader) headers[name] = value
    }
    return RequestTemplate(
        url = target,
        method = if (switchToGet) HttpMethod.GET else current.method,
        headers = headers,
        removedDefaults = current.removedDefaults,
        body = if (switchToGet) null else current.body,
        bodyContentType = if (switchToGet) null else current.bodyContentType
    )
}

internal fun shareKey(
    sourceId: String,
    template: RequestTemplate,
    expected: ExpectedContent,
    resource: FetchResource
): String = buildString {
    append(sourceId)
    append('\n')
    append(expected.name)
    append('\n')
    append(resource.name)
    append('\n')
    append(template.method.name)
    append('\n')
    append(template.url)
    append('\n')
    template.headers.entries.sortedBy { it.key.lowercase() }.forEach { (name, value) ->
        append(name.lowercase())
        append('=')
        append(value)
        append('\n')
    }
    append(template.body?.decodeToString().orEmpty())
}

internal fun contentTypeMatches(
    expected: ExpectedContent,
    contentType: String?,
    body: ByteArray,
    charsetOverride: String? = null
): Boolean {
    if (expected == ExpectedContent.ANY) return true
    val sniffed = sniffContent(body, contentType, charsetOverride)
    return when (expected) {
        ExpectedContent.ANY -> true
        ExpectedContent.JSON -> sniffed == SniffedContent.JSON
        ExpectedContent.HTML -> sniffed == SniffedContent.HTML
        ExpectedContent.XML -> sniffed == SniffedContent.XML
    }
}

internal enum class SniffedContent { JSON, HTML, XML, OTHER }

private fun sniffContent(
    body: ByteArray,
    contentType: String?,
    charsetOverride: String?
): SniffedContent {
    if (body.isEmpty()) return SniffedContent.OTHER
    val prefixBytes = body.copyOf(minOf(body.size, CONTENT_SNIFF_BYTES))
    val prefix = decodeBody(prefixBytes, contentType, charsetOverride).trimStart()
    if (prefix.isEmpty()) return SniffedContent.OTHER
    return when {
        prefix.startsWith("{") || prefix.startsWith("[") -> SniffedContent.JSON
        !prefix.startsWith("<") -> SniffedContent.OTHER
        looksLikeHtml(prefix) -> SniffedContent.HTML
        else -> SniffedContent.XML
    }
}

internal fun looksLikeHtml(text: String): Boolean {
    val prefix = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n').take(HTML_SNIFF_CHARS)
    if (!prefix.startsWith("<")) return false
    val lower = prefix.lowercase()
    if (lower.startsWith("<?")) return false
    return lower.startsWith("<!doctype html") ||
        lower.startsWith("<html") ||
        lower.startsWith("<head") ||
        lower.startsWith("<body") ||
        lower.startsWith("<title") ||
        lower.startsWith("<meta") ||
        lower.startsWith("<script") ||
        lower.startsWith("<div") ||
        lower.startsWith("<section") ||
        lower.startsWith("<article") ||
        lower.startsWith("<form") ||
        lower.startsWith("<p") ||
        lower.startsWith("<span") ||
        lower.startsWith("<!--")
}

internal const val CONTENT_SNIFF_BYTES = 512
internal const val BOT_CHECK_SNIFF_BYTES = 128 * 1024
private const val HTML_SNIFF_CHARS = 512

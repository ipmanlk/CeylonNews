package xyz.navinda.ceylonnews.platform.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import xyz.navinda.ceylonnews.ingest.recipe.BrowserCapture

internal data class RenderPagePayload(
    val title: String,
    val text: String,
    val html: String,
    val url: String?
)

internal data class ChallengeProbePayload(val title: String, val text: String, val scripts: String)

internal object RenderPayloads {
    const val MAX_OUTPUT_BYTES = 1536 * 1024

    private val json = Json { ignoreUnknownKeys = true }

    fun parsePage(encoded: String?): RenderPagePayload? {
        val objectJson = decodeJsString(encoded) ?: return null
        val root = runCatching { json.parseToJsonElement(objectJson).jsonObject }.getOrNull()
            ?: return null
        return RenderPagePayload(
            title = root.string("title"),
            text = root.string("text"),
            html = root.string("html"),
            url = (root["url"] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
        )
    }

    fun parseProbe(encoded: String?): ChallengeProbePayload? {
        val objectJson = decodeJsString(encoded) ?: return null
        val root = runCatching { json.parseToJsonElement(objectJson).jsonObject }.getOrNull()
            ?: return null
        return ChallengeProbePayload(
            title = root.string("title"),
            text = root.string("text"),
            scripts = root.string("scripts")
        )
    }

    fun decodeJsString(encoded: String?): String? {
        if (encoded.isNullOrBlank() || encoded == "null") return null
        val element = runCatching { json.parseToJsonElement(encoded) }.getOrNull() ?: return null
        val primitive = element as? JsonPrimitive ?: return null
        return primitive.takeIf(JsonPrimitive::isString)?.content
    }

    fun capture(payload: RenderPagePayload, capture: BrowserCapture): String =
        when (capture) {
            BrowserCapture.DOM -> payload.html
            BrowserCapture.TEXT -> payload.text
        }

    fun outputTooLarge(text: String): Boolean =
        text.toByteArray(Charsets.UTF_8).size > MAX_OUTPUT_BYTES

    /** Builds HTML-like input for the shared bot-check parser from a compact page probe. */
    fun challengeHtml(probe: ChallengeProbePayload): String {
        val title = escapeHtml(probe.title)
        val text = escapeHtml(probe.text)
        val scripts = probe.scripts.replace("</", "<\\/")
        return "<html><head><title>$title</title></head><body>$text" +
            "<script>$scripts</script></body></html>"
    }

    private fun escapeHtml(text: String): String {
        val out = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    private fun JsonObject.string(name: String): String =
        (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
}

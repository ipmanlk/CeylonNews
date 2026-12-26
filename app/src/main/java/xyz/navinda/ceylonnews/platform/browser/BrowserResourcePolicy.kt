package xyz.navinda.ceylonnews.platform.browser

import android.webkit.WebResourceRequest
import java.util.Locale
import xyz.navinda.ceylonnews.ingest.discovery.BrowserRenderRequest
import xyz.navinda.ceylonnews.ingest.net.policy.AdHostList
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDiagnostics
import xyz.navinda.ceylonnews.ingest.net.policy.ResourcePolicy
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceType

internal fun BrowserRenderRequest.resourcePolicy(
    diagnostics: ResourceDiagnostics? = null
): ResourcePolicy = ResourcePolicy(
    blockedHosts = BLOCKED_HOSTS,
    allowedScriptHosts = allowScripts.map { it.lowercase(Locale.ROOT) }.toSet(),
    allowedXhrHosts = allowXhr.map { it.lowercase(Locale.ROOT) }.toSet(),
    siteHost = siteHost,
    allowImages = allowImages,
    onDecision = { type, decision ->
        diagnostics?.recordResource(sourceId, language, type, decision)
    }
)

internal fun WebResourceRequest.resourceType(): ResourceType =
    resourceType(method, url?.encodedPath.orEmpty(), requestHeaders)

internal fun resourceType(
    method: String,
    path: String,
    headers: Map<String, String>
): ResourceType {
    val destination = header(headers, "Sec-Fetch-Dest")?.lowercase(Locale.ROOT)
    val accept = header(headers, "Accept")?.lowercase(Locale.ROOT)
    val upgrade = header(headers, "Upgrade")?.lowercase(Locale.ROOT)
    if (destination == "websocket" || upgrade == "websocket") return ResourceType.WebSocket
    if (accept?.contains("text/event-stream") == true) return ResourceType.EventStream
    when (destination) {
        "document" -> return ResourceType.Document
        "script" -> return ResourceType.Script
        "style" -> return ResourceType.StyleSheet
        "image" -> return ResourceType.Image
        "audio", "video", "track" -> return ResourceType.Media
        "font" -> return ResourceType.Font
        "iframe", "frame" -> return ResourceType.Iframe
        "empty" -> return acceptedResourceType(accept) ?: ResourceType.Xhr
    }
    acceptedResourceType(accept)?.let { return it }
    if (method.uppercase(Locale.ROOT) in PREFLIGHT_OR_DATA_METHODS) return ResourceType.Xhr
    val normalizedPath = path.lowercase(Locale.ROOT)
    return when {
        normalizedPath.endsWith(".js") || normalizedPath.endsWith(".mjs") -> ResourceType.Script

        normalizedPath.endsWith(".css") -> ResourceType.StyleSheet

        IMAGE_EXTENSIONS.any(normalizedPath::endsWith) -> ResourceType.Image

        MEDIA_EXTENSIONS.any(normalizedPath::endsWith) -> ResourceType.Media

        FONT_EXTENSIONS.any(normalizedPath::endsWith) -> ResourceType.Font

        header(headers, "Accept")?.contains("application/json", ignoreCase = true) == true ->
            ResourceType.Xhr

        else -> ResourceType.Other
    }
}

private fun acceptedResourceType(accept: String?): ResourceType? = when {
    accept?.contains("image/") == true -> ResourceType.Image

    accept?.contains("audio/") == true || accept?.contains("video/") == true ->
        ResourceType.Media

    else -> null
}

private fun header(headers: Map<String, String>, name: String): String? =
    headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

internal val BLOCKED_HOSTS = AdHostList.domains + setOf(
    "doubleclick.net",
    "googlesyndication.com",
    "google-analytics.com",
    "adservice.google.com",
    "taboola.com",
    "outbrain.com",
    "criteo.com"
)

private val IMAGE_EXTENSIONS = listOf(
    ".png",
    ".jpg",
    ".jpeg",
    ".webp",
    ".avif",
    ".gif",
    ".svg",
    ".bmp",
    ".ico"
)
private val MEDIA_EXTENSIONS = listOf(".mp4", ".m3u8", ".mpd", ".mp3", ".webm")
private val FONT_EXTENSIONS = listOf(".woff", ".woff2", ".ttf", ".otf")
private val PREFLIGHT_OR_DATA_METHODS = setOf("OPTIONS", "POST", "PUT", "PATCH", "DELETE")

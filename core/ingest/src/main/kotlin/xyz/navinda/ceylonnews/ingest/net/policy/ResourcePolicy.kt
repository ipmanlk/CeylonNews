package xyz.navinda.ceylonnews.ingest.net.policy

import java.util.Base64
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The resource classes the renderer distinguishes. */
enum class ResourceType {
    Document,
    Script,
    StyleSheet,
    Xhr,
    Image,
    Media,
    Font,
    Iframe,
    WebSocket,
    EventStream,
    Other
}

data class ResourceRequest(
    val url: String,
    val type: ResourceType,
    val isMainFrame: Boolean = false
)

sealed interface ResourceDecision {
    data object Allow : ResourceDecision
    data object Block : ResourceDecision
    data class Placeholder(val mimeType: String, val bytes: ByteArray) : ResourceDecision
}

/**
 * The extraction renderer's network policy. The reader never sees the page, so
 * only first-party resources and configured third-party scripts or XHR are allowed.
 * Everything else is blocked or answered with a 1x1 placeholder. The publisher's own
 * style sheets and scripts are answered empty when they are not wanted, because a page
 * treats a failed one as an error and may ask for it again.
 *
 * This is deliberately not a full ad-block filter engine: the expensive part
 * of a page is the image, media, font, iframe and third-party-script waterfall,
 * and blocking those by resource type removes most of it without a parser.
 */
class ResourcePolicy(
    private val blockedHosts: Set<String>,
    private val allowedScriptHosts: Set<String>,
    private val allowedXhrHosts: Set<String> = emptySet(),
    /** The article's top private domain, such as example.com. */
    siteHost: String,
    private val allowImages: Boolean = false,
    private val allowStyles: Boolean = false,
    /** Whether the publisher's own script files load; [allowedScriptHosts] always do. */
    private val allowSiteScripts: Boolean = true,
    private val onDecision: ((ResourceType, ResourceDecision) -> Unit)? = null
) {
    val siteHost: String = requireNotNull(
        "https://$siteHost".toHttpUrlOrNull()?.topPrivateDomain()
    ) { "resource_policy_site_host_invalid" }

    fun decide(request: ResourceRequest): ResourceDecision {
        val decision = decideWithoutMetrics(request)
        onDecision?.invoke(request.type, decision)
        return decision
    }

    private fun decideWithoutMetrics(request: ResourceRequest): ResourceDecision {
        val url = request.url.toHttpUrlOrNull() ?: return ResourceDecision.Block
        val host = url.host.lowercase()
        if (request.isMainFrame) {
            return if (isSiteHost(host)) ResourceDecision.Allow else ResourceDecision.Block
        }
        val firstParty = isSiteHost(host)
        val scriptAllowed = matches(host, allowedScriptHosts)
        val xhrAllowed = matches(host, allowedXhrHosts)
        if (matches(host, blockedHosts)) {
            return if (request.type ==
                ResourceType.Image
            ) {
                transparentPng()
            } else {
                ResourceDecision.Block
            }
        }
        val firstPartyOnly = if (firstParty) ResourceDecision.Allow else ResourceDecision.Block
        return when (request.type) {
            ResourceType.Document -> firstPartyOnly

            ResourceType.Script -> when {
                scriptAllowed -> ResourceDecision.Allow
                !firstParty -> ResourceDecision.Block
                allowSiteScripts -> ResourceDecision.Allow
                else -> empty("text/javascript")
            }

            ResourceType.StyleSheet -> when {
                !firstParty -> ResourceDecision.Block
                allowStyles -> ResourceDecision.Allow
                else -> empty("text/css")
            }

            ResourceType.Xhr ->
                if (firstParty || xhrAllowed) ResourceDecision.Allow else ResourceDecision.Block

            ResourceType.Image ->
                if (allowImages && firstParty) {
                    ResourceDecision.Allow
                } else {
                    transparentPng()
                }

            ResourceType.Media,
            ResourceType.Font,
            ResourceType.Iframe,
            ResourceType.WebSocket,
            ResourceType.EventStream -> ResourceDecision.Block

            ResourceType.Other -> firstPartyOnly
        }
    }

    fun isSiteHost(host: String): Boolean = host == siteHost || host.endsWith(".$siteHost")

    fun allowsMainFrameUrl(url: String): Boolean =
        url.toHttpUrlOrNull()?.let { isSiteHost(it.host.lowercase()) } ?: false

    private fun matches(host: String, domains: Set<String>): Boolean {
        var current = host
        while (true) {
            if (current in domains) return true
            val dot = current.indexOf('.')
            if (dot < 0) return false
            current = current.substring(dot + 1)
        }
    }

    private fun empty(mimeType: String): ResourceDecision.Placeholder =
        ResourceDecision.Placeholder(mimeType, ByteArray(0))

    private fun transparentPng(): ResourceDecision.Placeholder =
        ResourceDecision.Placeholder("image/png", TRANSPARENT_PNG)

    private companion object {
        val TRANSPARENT_PNG: ByteArray = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAACklEQVR4nGMAAQAABQAB" +
                "DQottAAAAABJRU5ErkJggg=="
        )
    }
}

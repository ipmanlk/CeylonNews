package xyz.navinda.ceylonnews.platform.browser

import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDecision
import xyz.navinda.ceylonnews.ingest.net.policy.ResourcePolicy
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceType
import xyz.navinda.ceylonnews.ingest.recipe.Browser

/** Only HTTP and HTTPS addresses reach the page loader. */
internal fun renderAddress(url: String): HttpUrl? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    return if (parsed.scheme == "http" || parsed.scheme == "https") parsed else null
}

internal fun isAllowedPageAddress(url: String): Boolean = renderAddress(url) != null

/** Publisher host used to separate cookie and storage state. */
internal fun renderPublisherHost(url: String): String? =
    renderAddress(url)?.host?.lowercase(Locale.ROOT)?.trimEnd('.')

/**
 * Builds the renderer's network policy. The packaged ad host list is always used;
 * the bundle's extra hosts are added on top of it.
 */
internal fun renderResourcePolicy(
    url: String,
    browser: Browser,
    extraAdHosts: Set<String>,
    onDecision: (ResourceType, ResourceDecision) -> Unit = { _, _ -> }
): ResourcePolicy? {
    val parsed = renderAddress(url) ?: return null
    val policy = try {
        ResourcePolicy(
            blockedHosts = BLOCKED_HOSTS + normalizeHosts(extraAdHosts),
            allowedScriptHosts = normalizeHosts(browser.allowScripts),
            allowedXhrHosts = normalizeHosts(browser.allowXhr),
            siteHost = parsed.host,
            allowImages = browser.images,
            onDecision = onDecision
        )
    } catch (_: IllegalArgumentException) {
        return null
    }
    return policy.takeIf { it.allowsMainFrameUrl(url) }
}

private fun normalizeHosts(hosts: Collection<String>): Set<String> =
    hosts.map { it.lowercase(Locale.ROOT).trimEnd('.') }
        .filter { it.isNotEmpty() }
        .toSet()

/** The origins the page scripts may run on: the publisher's host and everything under it. */
internal fun originRules(host: String): Set<String> =
    setOf("https://$host", "https://*.$host")

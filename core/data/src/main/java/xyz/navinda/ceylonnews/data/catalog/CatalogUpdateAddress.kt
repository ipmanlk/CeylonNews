package xyz.navinda.ceylonnews.data.catalog

import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import xyz.navinda.ceylonnews.ingest.http.PublicOnlyDns

internal const val CATALOG_UPDATE_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

private val IPV4_HOST = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")

/** A base address the updater may request, or null when its scheme or host is not allowed. */
internal fun normalizedCatalogAddress(raw: String, allowLocalHttp: Boolean): String? {
    val url = raw.trim().toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    if (url.query != null || url.fragment != null) return null
    val host = url.host
    val httpsAllowed = url.scheme == "https" &&
        !isCatalogLocalHost(host) &&
        !isCatalogPrivateIpLiteral(host)
    val localAllowed = url.scheme == "http" && allowLocalHttp && isCatalogLocalHost(host)
    if (!httpsAllowed && !localAllowed) return null
    return url.toString().trimEnd('/')
}

/** A client with no redirects, no cache and a plain browser user agent. */
internal fun catalogHttpClient(allowLocalHttp: Boolean): OkHttpClient =
    OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .dns(CatalogDns(allowLocalHttp))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val current = chain.request()
            val request = if (current.header("User-Agent") == null) {
                current.newBuilder()
                    .header("User-Agent", CATALOG_UPDATE_USER_AGENT)
                    .build()
            } else {
                current
            }
            chain.proceed(request)
        }
        .build()

internal fun isCatalogLocalHost(host: String): Boolean {
    val normalized = host.lowercase()
    return normalized == "localhost" ||
        normalized.endsWith(".localhost") ||
        normalized == "127.0.0.1" ||
        normalized == "::1" ||
        normalized == "10.0.2.2"
}

private fun isCatalogPrivateIpLiteral(host: String): Boolean {
    if (!IPV4_HOST.matches(host) && !host.contains(':')) return false
    val address = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return true
    if (address.isAnyLocalAddress || address.isLoopbackAddress ||
        address.isLinkLocalAddress || address.isSiteLocalAddress ||
        address.isMulticastAddress
    ) {
        return true
    }
    return address is Inet6Address &&
        (address.address[0].toInt() and 0xfe) == 0xfc
}

private class CatalogDns(
    private val allowLocalHttp: Boolean,
    private val delegate: Dns = Dns.SYSTEM
) : Dns {
    private val publicOnly = PublicOnlyDns(delegate)

    override fun lookup(hostname: String): List<InetAddress> =
        if (allowLocalHttp && isCatalogLocalHost(hostname)) {
            delegate.lookup(hostname)
        } else {
            publicOnly.lookup(hostname)
        }
}

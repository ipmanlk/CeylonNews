package xyz.navinda.ceylonnews.ingest.http

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns

/**
 * Resolves publisher hosts to public addresses only. A signed source names a
 * publisher domain, not an arbitrary network location; refusing private answers
 * stops a rebinding domain from reaching the device's local network.
 */
class PublicOnlyDns(private val delegate: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = delegate.lookup(hostname)
        val public = addresses.filter(InetAddress::isPublicAddress)
        if (public.isEmpty()) {
            throw UnknownHostException("$hostname resolves only to private addresses")
        }
        return public
    }
}

/** False for loopback, link-local, private, carrier-grade NAT and multicast space. */
internal fun InetAddress.isPublicAddress(): Boolean {
    if (isAnyLocalAddress || isLoopbackAddress || isLinkLocalAddress ||
        isSiteLocalAddress || isMulticastAddress
    ) {
        return false
    }
    val bytes = address
    return when (this) {
        is Inet4Address -> bytes.isPublicIpv4()
        is Inet6Address -> bytes.isPublicIpv6()
        else -> true
    }
}

private fun ByteArray.isPublicIpv4(): Boolean {
    if (size != 4) return false
    val first = this[0].toInt() and 0xff
    val second = this[1].toInt() and 0xff
    return when {
        first == 0 || first == 10 || first == 127 -> false
        first == 100 && second in 64..127 -> false
        first == 169 && second == 254 -> false
        first == 172 && second in 16..31 -> false
        first == 192 && second == 168 -> false
        first == 198 && second in 18..19 -> false
        first >= 224 -> false
        else -> true
    }
}

private fun ByteArray.isPublicIpv6(): Boolean {
    if (size != 16) return false
    val first = this[0].toInt() and 0xff
    // Unique local addresses (fc00::/7) are not covered by isSiteLocalAddress.
    if ((first and 0xfe) == 0xfc) return false
    // IPv4-mapped answers must follow the IPv4 rules.
    val mapped = take(10).all { it == 0.toByte() } &&
        this[10] == 0xff.toByte() && this[11] == 0xff.toByte()
    if (mapped) return copyOfRange(12, 16).isPublicIpv4()
    return true
}

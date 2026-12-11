package xyz.navinda.ceylonnews.ingest.http

import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicOnlyDnsTest {
    @Test
    fun `private and special addresses are rejected`() {
        listOf(
            "127.0.0.1",
            "10.0.0.1",
            "172.16.0.1",
            "192.168.1.10",
            "169.254.10.10",
            "100.64.0.1",
            "0.0.0.0",
            "224.0.0.1",
            "::1",
            "fe80::1",
            "fc00::1",
            "fd12:3456::1"
        ).forEach { value ->
            assertFalse(value, InetAddress.getByName(value).isPublicAddress())
        }
    }

    @Test
    fun `public addresses are kept`() {
        listOf("8.8.8.8", "1.1.1.1", "2606:4700:4700::1111").forEach { value ->
            assertTrue(value, InetAddress.getByName(value).isPublicAddress())
        }
    }

    @Test
    fun `lookup drops private answers and rejects a private-only host`() {
        val privateOnly = PublicOnlyDns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                listOf(InetAddress.getByName("127.0.0.1"))
        })
        val failure = runCatching { privateOnly.lookup("publisher.example") }
        assertTrue(failure.exceptionOrNull() is UnknownHostException)

        val mixed = PublicOnlyDns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(
                InetAddress.getByName("192.168.1.2"),
                InetAddress.getByName("8.8.8.8")
            )
        })
        assertEquals(
            listOf("8.8.8.8"),
            mixed.lookup("publisher.example").map(InetAddress::getHostAddress)
        )
    }
}

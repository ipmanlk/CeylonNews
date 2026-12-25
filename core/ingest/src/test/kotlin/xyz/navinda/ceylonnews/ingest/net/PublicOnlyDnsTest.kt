package xyz.navinda.ceylonnews.ingest.net

import java.net.InetAddress
import java.net.UnknownHostException
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Robots

class PublicOnlyDnsTest {
    private fun address(text: String): InetAddress = InetAddress.getByName(text)

    private class FixedDns(var answers: List<InetAddress>) : Dns {
        override fun lookup(hostname: String): List<InetAddress> = answers
    }

    @Test
    fun `private, loopback, link-local and carrier-grade IPv4 answers are refused`() {
        val blocked = listOf(
            "0.0.0.0",
            "10.0.0.1",
            "100.64.0.1",
            "127.0.0.1",
            "169.254.169.254",
            "172.16.0.1",
            "172.31.255.255",
            "192.168.1.1",
            "224.0.0.1"
        )
        blocked.forEach { text ->
            val dns = PublicOnlyDns(FixedDns(listOf(address(text))))
            try {
                dns.lookup("publisher.example")
                fail("expected $text to be refused")
            } catch (expected: UnknownHostException) {
                assertTrue(expected.message.orEmpty().contains("private"))
            }
        }
        val dns = PublicOnlyDns(
            FixedDns(
                listOf(
                    address("8.8.8.8"),
                    address("172.32.0.1"),
                    address("100.128.0.1")
                )
            )
        )
        assertEquals(3, dns.lookup("publisher.example").size)
    }

    @Test
    fun `private, link-local, mapped and unique-local IPv6 answers are refused`() {
        val blocked = listOf(
            "::",
            "::1",
            "fe80::1",
            "fc00::1",
            "fd12:3456::1",
            "::ffff:127.0.0.1",
            "ff02::1"
        )
        blocked.forEach { text ->
            val dns = PublicOnlyDns(FixedDns(listOf(address(text))))
            try {
                dns.lookup("publisher.example")
                fail("expected $text to be refused")
            } catch (expected: UnknownHostException) {
                assertTrue(expected.message.orEmpty().contains("private"))
            }
        }
        val dns = PublicOnlyDns(
            FixedDns(
                listOf(
                    address("2606:4700:4700::1111"),
                    address("::ffff:8.8.8.8")
                )
            )
        )
        assertEquals(2, dns.lookup("publisher.example").size)
    }

    @Test
    fun `a changing DNS answer is filtered on every lookup`() {
        val delegate = FixedDns(listOf(address("8.8.8.8")))
        val dns = PublicOnlyDns(delegate)

        assertEquals(1, dns.lookup("publisher.example").size)
        delegate.answers = listOf(address("93.184.216.34"), address("10.0.0.5"))
        val mixed = dns.lookup("publisher.example")
        assertEquals(listOf(address("93.184.216.34")), mixed)
        delegate.answers = listOf(address("10.0.0.5"))
        try {
            dns.lookup("publisher.example")
            fail("expected changed private answer to be refused")
        } catch (expected: UnknownHostException) {
            assertTrue(expected.message.orEmpty().contains("private"))
        }
    }

    @Test
    fun `fetcher reports a typed failure for a private answer`() = runBlocking {
        val clock = MutableClock()
        val wait = RecordingWait(clock)
        val fetcher = testFetcher(
            clock = clock,
            wait = wait,
            baseClient = trustedClient(PublicOnlyDns(FixedDns(listOf(address("10.0.0.5")))))
        )
        val site = testSite(domains = listOf("publisher.example"), robots = Robots(ignore = true))
        val result = fetcher.fetch(
            sourceId = "source",
            site = site,
            request = Fetch(url = "https://publisher.example/news"),
            lane = Lane.TAP,
            budget = RunBudget.unlimited()
        )

        assertTrue(result is FetchResult.Failed)
        val failed = result as FetchResult.Failed
        assertEquals(FailureKind.NETWORK, failed.kind)
        assertFalse(failed.detail.isNullOrEmpty())
    }
}

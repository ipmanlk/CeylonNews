package xyz.navinda.ceylonnews.ingest.net

import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.Security
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CompletableDeferred
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.x509.X509V3CertificateGenerator
import xyz.navinda.ceylonnews.ingest.recipe.HeaderValues
import xyz.navinda.ceylonnews.ingest.recipe.Robots
import xyz.navinda.ceylonnews.ingest.recipe.Site

internal class MutableClock(var nowMillis: Long = 1_700_000_000_000L) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = Instant.ofEpochMilli(nowMillis)

    fun advance(millis: Long) {
        nowMillis += millis
    }
}

internal class RecordingWait(private val clock: MutableClock) {
    val waits = mutableListOf<Long>()

    suspend fun wait(millis: Long) {
        waits += millis
        clock.advance(millis)
    }
}

/** Holds each wait until the test releases it, then advances virtual time. */
internal class DeferredWait(private val clock: MutableClock) {
    val waits = mutableListOf<Long>()
    private val pending = mutableListOf<CompletableDeferred<Unit>>()

    suspend fun wait(millis: Long) {
        waits += millis
        val gate = CompletableDeferred<Unit>()
        pending += gate
        try {
            gate.await()
            clock.advance(millis)
        } finally {
            pending -= gate
        }
    }

    fun pendingCount(): Int = pending.size

    fun releaseOne(): Boolean {
        val next = pending.firstOrNull() ?: return false
        next.complete(Unit)
        return true
    }
}

internal object LoopbackDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        listOf(InetAddress.getByName("127.0.0.1"))
}

internal val TrustAllManager = object : X509TrustManager {
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

internal object TestTls {
    @Suppress("DEPRECATION")
    val serverSocketFactory: SSLSocketFactory by lazy {
        if (Security.getProvider("BC") == null) {
            Security.addProvider(BouncyCastleProvider())
        }
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048)
        val keyPair = generator.generateKeyPair()
        val name = javax.security.auth.x500.X500Principal("CN=localhost")
        val certificateGenerator = X509V3CertificateGenerator()
        certificateGenerator.setSerialNumber(BigInteger.ONE)
        certificateGenerator.setIssuerDN(name)
        certificateGenerator.setSubjectDN(name)
        certificateGenerator.setNotBefore(Date(System.currentTimeMillis() - 3_600_000L))
        certificateGenerator.setNotAfter(Date(System.currentTimeMillis() + 86_400_000L * 30))
        certificateGenerator.setPublicKey(keyPair.public)
        certificateGenerator.setSignatureAlgorithm("SHA256withRSA")
        val certificate = certificateGenerator.generate(keyPair.private, "BC")
        val password = "test-password".toCharArray()
        val keyStore = KeyStore.getInstance("PKCS12")
        keyStore.load(null, null)
        keyStore.setKeyEntry("server", keyPair.private, password, arrayOf(certificate))
        val keyManagerFactory =
            KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keyManagerFactory.init(keyStore, password)
        val context = SSLContext.getInstance("TLS")
        context.init(keyManagerFactory.keyManagers, null, SecureRandom())
        context.socketFactory
    }
}

internal fun trustedClient(dns: Dns = LoopbackDns): OkHttpClient {
    val context = SSLContext.getInstance("TLS")
    context.init(null, arrayOf(TrustAllManager), SecureRandom())
    return OkHttpClient.Builder()
        .dns(dns)
        .sslSocketFactory(context.socketFactory, TrustAllManager)
        .hostnameVerifier { _, _ -> true }
        .build()
}

internal fun testSite(
    domains: List<String> = listOf("localhost"),
    hosts: List<String>? = null,
    headers: HeaderValues? = null,
    robots: Robots? = null
): Site = Site(
    domains = domains,
    hosts = hosts,
    headers = headers,
    robots = robots
)

internal fun freshRobotsStore(
    clock: MutableClock,
    host: String = "localhost"
): InMemoryRobotsStore = InMemoryRobotsStore().apply {
    kotlinx.coroutines.runBlocking {
        write(host, RobotsRecord(body = "", fetchedAt = clock.instant()))
    }
}

internal fun testFetcher(
    clock: MutableClock = MutableClock(),
    wait: RecordingWait = RecordingWait(clock),
    robotsStore: RobotsStore = freshRobotsStore(clock),
    pauseStore: HostPauseStore = InMemoryHostPauseStore(),
    botChecks: BotChecks = BotChecks(),
    limits: ResponseLimits = ResponseLimits(),
    baseClient: OkHttpClient = trustedClient()
): HttpFetcher {
    val scheduler = RequestScheduler(
        nowMillis = { clock.millis() },
        wait = { wait.wait(it) }
    )
    val robotsPolicy = RobotsPolicy(store = robotsStore, clock = clock)
    return HttpFetcher(
        baseClient = baseClient,
        clock = clock,
        wait = { wait.wait(it) },
        scheduler = scheduler,
        robotsPolicy = robotsPolicy,
        pauseStore = pauseStore,
        botChecks = botChecks,
        limits = limits
    )
}

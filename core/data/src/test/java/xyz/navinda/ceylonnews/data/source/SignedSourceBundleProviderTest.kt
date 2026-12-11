package xyz.navinda.ceylonnews.data.source

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import org.bouncycastle.jcajce.spec.MLDSAParameterSpec
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.config.SourceBundle
import xyz.navinda.ceylonnews.ingest.config.SourceBundleSignature

@RunWith(AndroidJUnit4::class)
@Config(sdk = [28])
class SignedSourceBundleProviderTest {
    private val server = MockWebServer()
    private val context: android.content.Context = ApplicationProvider.getApplicationContext()
    private val cryptoProvider = BouncyCastleProvider()
    private val keyPair = newKeyPair()
    private val clock = Clock { NOW }
    private val json = Json {
        encodeDefaults = true
        explicitNulls = false
    }
    private lateinit var verifier: SourceBundleSignature
    private lateinit var provider: SignedSourceBundleProvider

    @Before
    fun startServer() {
        OkHttp.initialize(context)
        server.start()
        val publicKey = Base64.getEncoder().encodeToString(keyPair.public.encoded)
        verifier = SourceBundleSignature(
            SourceBundleSignature.productionKeys + (TEST_KEY_ID to publicKey)
        )
        provider = SignedSourceBundleProvider(
            context,
            OkHttpClient(),
            clock,
            server.url("/").toString().trimEnd('/'),
            verifier
        )
    }

    @After
    fun stopServer() {
        server.close()
    }

    @Test
    fun `a blank endpoint keeps the packaged catalog and skips the network`() = runTest {
        val disabled = SignedSourceBundleProvider(
            context,
            OkHttpClient(),
            clock,
            "",
            verifier
        )

        val active = disabled.active()
        val updated = disabled.update(force = true)

        assertFalse(updated.getOrThrow())
        assertEquals(active.bundleVersion, disabled.active().bundleVersion)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `updates fetch the immutable signature for the payload digest`() = runTest {
        provider.reset()
        val first = provider.active()
        val signed = sign(first.copy(bundleVersion = first.bundleVersion + 1))
        server.enqueue(
            MockResponse.Builder()
                .addHeader("ETag", "\"new-bundle\"")
                .body(signed.first.decodeToString())
                .build()
        )
        server.enqueue(MockResponse.Builder().body(signed.second.decodeToString()).build())

        val result = provider.update(force = true)

        assertTrue(result.getOrThrow())
        assertEquals(first.bundleVersion + 1, provider.active().bundleVersion)
        assertEquals("/bundle.json", checkNotNull(server.takeRequest()).url.encodedPath)
        assertEquals(
            "/signatures/${sha256(signed.first)}.sig",
            checkNotNull(server.takeRequest()).url.encodedPath
        )
    }

    @Test
    fun `a bad signature leaves the active bundle and retries soon`() = runTest {
        provider.reset()
        val first = provider.active()
        val signed = sign(first.copy(bundleVersion = first.bundleVersion + 1))
        server.enqueue(MockResponse.Builder().body(signed.first.decodeToString()).build())
        server.enqueue(
            MockResponse.Builder()
                .body("${SourceBundleSignature.SIGNATURE_ALGORITHM}\n$TEST_KEY_ID\ninvalid\n")
                .build()
        )

        val result = provider.update(force = true)

        assertFalse(result.isSuccess)
        assertEquals(first.bundleVersion, provider.active().bundleVersion)
        assertFalse(provider.update().getOrThrow())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `not modified response keeps the signed cache and conditional validator`() = runTest {
        provider.reset()
        val first = provider.active()
        val signed = sign(first.copy(bundleVersion = first.bundleVersion + 1))
        server.enqueue(
            MockResponse.Builder()
                .addHeader("ETag", "\"new-bundle\"")
                .body(signed.first.decodeToString())
                .build()
        )
        server.enqueue(MockResponse.Builder().body(signed.second.decodeToString()).build())
        assertTrue(provider.update(force = true).getOrThrow())
        server.enqueue(MockResponse.Builder().code(304).build())

        assertFalse(provider.update(force = true).getOrThrow())

        server.takeRequest()
        server.takeRequest()
        val revalidationRequest = checkNotNull(server.takeRequest())
        assertEquals("\"new-bundle\"", revalidationRequest.headers["If-None-Match"])
        assertEquals(first.bundleVersion + 1, provider.active().bundleVersion)
    }

    @Test
    fun `an older cached bundle cannot shadow the packaged catalog`() = runTest {
        provider.reset()
        val packaged = provider.active()
        val older = packaged.copy(bundleVersion = packaged.bundleVersion - 1)
        val signed = sign(older)
        val directory = java.io.File(
            context.filesDir,
            "source_bundles/${older.bundleVersion}"
        ).apply { mkdirs() }
        java.io.File(directory, "bundle.json").writeBytes(signed.first)
        java.io.File(directory, "bundle.sig").writeBytes(signed.second)
        java.io.File(context.filesDir, "source_bundles/active_version")
            .writeText("${older.bundleVersion}\n", Charsets.US_ASCII)

        assertEquals(packaged.bundleVersion, provider.active().bundleVersion)
        provider.reset()
    }

    private fun sign(bundle: SourceBundle): Pair<ByteArray, ByteArray> {
        val payload = json.encodeToString(bundle.copy(keyId = TEST_KEY_ID))
            .toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance(
            SourceBundleSignature.SIGNATURE_ALGORITHM,
            cryptoProvider
        )
        signer.initSign(keyPair.private)
        signer.update(payload)
        val signature = Base64.getEncoder().encodeToString(signer.sign())
        val detached = "${SourceBundleSignature.SIGNATURE_ALGORITHM}\n$TEST_KEY_ID\n$signature\n"
        return payload to detached.toByteArray(Charsets.US_ASCII)
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("MLDSA", cryptoProvider)
        .apply { initialize(MLDSAParameterSpec.ml_dsa_65) }
        .generateKeyPair()

    private companion object {
        const val TEST_KEY_ID = "test-ml-dsa-1"
        const val NOW = 1_800_000_000_000L
    }
}

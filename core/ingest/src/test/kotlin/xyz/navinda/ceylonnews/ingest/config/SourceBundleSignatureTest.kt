package xyz.navinda.ceylonnews.ingest.config

import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.bouncycastle.jcajce.spec.MLDSAParameterSpec
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceBundleSignatureTest {
    private val provider = BouncyCastleProvider()
    private val keyPair = KeyPairGenerator.getInstance("MLDSA", provider).apply {
        initialize(MLDSAParameterSpec.ml_dsa_65)
    }.generateKeyPair()

    private val verifier = SourceBundleSignature(
        mapOf(TEST_KEY_ID to Base64.getEncoder().encodeToString(keyPair.public.encoded))
    )

    @Test
    fun `valid ML-DSA-65 signature returns a validated bundle`() {
        val bytes = payload()

        val bundle = verifier.verify(bytes, sign(bytes))

        assertEquals(7L, bundle.bundleVersion)
        assertEquals(TEST_KEY_ID, bundle.keyId)
        assertEquals("bbc", bundle.sources.single().id)
    }

    @Test
    fun `payload changes invalidate its signature`() {
        val signed = sign(payload())
        val changed = payload().toString(Charsets.UTF_8)
            .replace("BBC", "Other")
            .toByteArray()

        assertTrue(runCatching { verifier.verify(changed, signed) }.isFailure)
    }

    @Test
    fun `unknown key ids are rejected`() {
        val bytes = payload()
        val detached = sign(bytes).toString(Charsets.US_ASCII)
            .replace("\n$TEST_KEY_ID\n", "\ntest-2\n")

        assertTrue(runCatching { verifier.verify(bytes, detached.toByteArray()) }.isFailure)
    }

    @Test
    fun `non-65 ML-DSA public keys are rejected`() {
        val otherKeyPair = KeyPairGenerator.getInstance("MLDSA", provider).apply {
            initialize(MLDSAParameterSpec.ml_dsa_44)
        }.generateKeyPair()
        val otherVerifier = SourceBundleSignature(
            mapOf(TEST_KEY_ID to Base64.getEncoder().encodeToString(otherKeyPair.public.encoded))
        )

        assertTrue(runCatching { otherVerifier.verify(payload(), sign(payload())) }.isFailure)
    }

    @Test
    fun `unsupported signature algorithms are rejected`() {
        val bytes = payload()
        val detached = sign(bytes).toString(Charsets.US_ASCII)
            .replaceFirst(SIGNATURE_ALGORITHM, "ML-DSA-87")

        assertTrue(runCatching { verifier.verify(bytes, detached.toByteArray()) }.isFailure)
    }

    @Test
    fun `legacy ECDSA envelope is rejected`() {
        assertTrue(
            runCatching {
                verifier.verify(payload(), "prod-1\ninvalid\n".toByteArray())
            }.isFailure
        )
    }

    @Test
    fun `invalid schema is rejected after cryptographic verification`() {
        val bytes = payload().toString(Charsets.UTF_8)
            .replace("\"schema_version\": 1", "\"schema_version\": 2")
            .toByteArray()

        assertTrue(runCatching { verifier.verify(bytes, sign(bytes)) }.isFailure)
    }

    @Test
    fun `detached signature requires algorithm key id and signature`() {
        val bytes = payload()

        assertFalse(runCatching { verifier.verify(bytes, byteArrayOf()) }.isSuccess)
        assertFalse(runCatching { verifier.verify(bytes, "ML-DSA-65".toByteArray()) }.isSuccess)
        assertFalse(
            runCatching {
                verifier.verify(bytes, "ML-DSA-65\n$TEST_KEY_ID\n".toByteArray())
            }.isSuccess
        )
    }

    @Test
    fun `oversized detached signatures are rejected`() {
        assertTrue(
            runCatching {
                verifier.verify(payload(), ByteArray(SourceBundleSignature.MAX_SIGNATURE_BYTES + 1))
            }.isFailure
        )
    }

    private fun sign(bytes: ByteArray): ByteArray {
        val signer = Signature.getInstance(SIGNATURE_ALGORITHM, provider)
        signer.initSign(keyPair.private)
        signer.update(bytes)
        val encoded = Base64.getEncoder().encodeToString(signer.sign())
        return "$SIGNATURE_ALGORITHM\n$TEST_KEY_ID\n$encoded\n"
            .toByteArray(Charsets.US_ASCII)
    }

    private fun payload() = """
        {
          "schema_version": 1,
          "bundle_version": 7,
          "published_at": "2026-12-04T00:00:00Z",
          "key_id": "$TEST_KEY_ID",
          "sources": [{
            "id": "bbc",
            "name": "BBC",
            "revision": 1,
            "timezone": "Asia/Colombo",
            "languages": [{
              "language": "en",
              "discovery": {"type": "rss", "url": "https://example.com/feed"},
              "archive": {"type": "none", "reason": "fixture has no archive"}
            }]
          }]
        }
    """.trimIndent().toByteArray(Charsets.UTF_8)

    private companion object {
        const val TEST_KEY_ID = "test-ml-dsa-1"
        const val SIGNATURE_ALGORITHM = "ML-DSA-65"
    }
}

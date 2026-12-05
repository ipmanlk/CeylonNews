package xyz.navinda.ceylonnews.ingest.config

import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceBundleSignatureTest {
    private val keyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()

    private val verifier = SourceBundleSignature(
        mapOf("test-1" to Base64.getEncoder().encodeToString(keyPair.public.encoded))
    )

    @Test
    fun `valid signature returns a validated bundle`() {
        val bytes = payload()

        val bundle = verifier.verify(bytes, sign(bytes))

        assertEquals(7L, bundle.bundleVersion)
        assertEquals("test-1", bundle.keyId)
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
        val detached = sign(bytes).toString(Charsets.US_ASCII).replace("test-1", "test-2")

        assertTrue(runCatching { verifier.verify(bytes, detached.toByteArray()) }.isFailure)
    }

    @Test
    fun `invalid schema is rejected after cryptographic verification`() {
        val bytes = payload().toString(Charsets.UTF_8)
            .replace("\"schema_version\": 2", "\"schema_version\": 3")
            .toByteArray()

        assertTrue(runCatching { verifier.verify(bytes, sign(bytes)) }.isFailure)
    }

    @Test
    fun `detached signature requires its key id and signature`() {
        val bytes = payload()

        assertFalse(runCatching { verifier.verify(bytes, byteArrayOf()) }.isSuccess)
        assertFalse(runCatching { verifier.verify(bytes, "test-1".toByteArray()) }.isSuccess)
    }

    private fun sign(bytes: ByteArray): ByteArray {
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private)
        signer.update(bytes)
        val encoded = Base64.getEncoder().encodeToString(signer.sign())
        return "test-1\n$encoded\n".toByteArray(Charsets.US_ASCII)
    }

    private fun payload() = """
        {
          "schema_version": 2,
          "bundle_version": 7,
          "published_at": "2026-12-04T00:00:00Z",
          "key_id": "test-1",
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
}

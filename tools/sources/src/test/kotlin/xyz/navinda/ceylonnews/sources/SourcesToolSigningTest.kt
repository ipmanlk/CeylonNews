package xyz.navinda.ceylonnews.sources

import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Base64
import org.bouncycastle.jcajce.spec.MLDSAParameterSpec
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.BundleSignatureCheck
import xyz.navinda.ceylonnews.ingest.recipe.SignatureCheck

class SourcesToolSigningTest {
    private val provider = BouncyCastleProvider()

    @Test
    fun `sign command output verifies through the app signature seam`() {
        val keyPair = KeyPairGenerator.getInstance("MLDSA", provider).apply {
            initialize(MLDSAParameterSpec.ml_dsa_65)
        }.generateKeyPair()
        val directory = Files.createTempDirectory("source-signing-test")
        val bundleFile = directory.resolve("bundle.json")
        val signatureFile = directory.resolve("bundle.sig")
        val privateKeyFile = directory.resolve("private-key.pem")
        val keyId = "test-ml-dsa-1"
        val payload = payload(keyId)
        val privatePem = """
            -----BEGIN PRIVATE KEY-----
            ${Base64.getMimeEncoder(64, byteArrayOf(10)).encodeToString(keyPair.private.encoded)}
            -----END PRIVATE KEY-----
        """.trimIndent()
        Files.write(bundleFile, payload.toByteArray(Charsets.UTF_8))
        Files.writeString(privateKeyFile, privatePem)

        SourcesTool.main(
            arrayOf(
                "sign",
                bundleFile.toString(),
                signatureFile.toString(),
                privateKeyFile.toString(),
                keyId
            )
        )

        val publicKey = Base64.getEncoder().encodeToString(keyPair.public.encoded)
        val verified = BundleSignatureCheck.verify(
            Files.readAllBytes(bundleFile),
            Files.readAllBytes(signatureFile),
            mapOf(keyId to publicKey)
        )
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(Files.readAllBytes(bundleFile))
            .joinToString("") { "%02x".format(it) }
        val contentAddressedSignature = directory.resolve("signatures/$digest.sig")

        assertEquals(SignatureCheck.Valid(keyId), verified)
        assertTrue(Files.isRegularFile(contentAddressedSignature))
        assertTrue(
            Files.readAllBytes(
                signatureFile
            ).contentEquals(Files.readAllBytes(contentAddressedSignature))
        )
    }

    private fun payload(keyId: String) = """
        {
          "schema_version": 1,
          "bundle_version": 7,
          "published_at": "2000-01-01T00:00:00Z",
          "key_id": "$keyId",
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
    """.trimIndent()
}

package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.PrintStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import org.bouncycastle.jcajce.spec.MLDSAParameterSpec
import org.bouncycastle.jce.provider.BouncyCastleProvider
import xyz.navinda.ceylonnews.ingest.config.SourceBundleSignature
import xyz.navinda.ceylonnews.sources.BundleBuild

/** A throwaway ML-DSA-65 key pair for release tests, never the production key. */
internal class TestReleaseKey(
    val keyId: String = "source-tools-release-test",
    val keyPair: KeyPair = KeyPairGenerator.getInstance(
        "MLDSA",
        TestReleaseCrypto.provider
    ).apply {
        initialize(MLDSAParameterSpec.ml_dsa_65)
    }.generateKeyPair()
) {
    val trustedKeys: Map<String, String> = mapOf(
        keyId to Base64.getEncoder().encodeToString(keyPair.public.encoded)
    )

    fun sign(bytes: ByteArray): ByteArray {
        val signer = Signature.getInstance(
            SourceBundleSignature.SIGNATURE_ALGORITHM,
            TestReleaseCrypto.provider
        )
        signer.initSign(keyPair.private)
        signer.update(bytes)
        val detached = "${SourceBundleSignature.SIGNATURE_ALGORITHM}\n$keyId\n" +
            Base64.getEncoder().encodeToString(signer.sign()) + "\n"
        return detached.toByteArray(Charsets.US_ASCII)
    }
}

internal object TestReleaseCrypto {
    val provider = BouncyCastleProvider()

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}

/** Builds and signs a real bundle with a throwaway key, without running Gradle. */
internal class TestBundleSigner(
    private val sources: File,
    private val key: TestReleaseKey,
    private val out: PrintStream = System.out
) : BundleSigner {
    override fun sign(version: Int, publishedAt: String, directory: File): Boolean {
        val built = try {
            BundleBuild(sources).build(version, key.keyId, publishedAt)
        } catch (error: Exception) {
            out.println("test signer: ${error.message}")
            return false
        }
        return signBytes(built.text.toByteArray(Charsets.UTF_8), directory)
    }

    override fun signBytes(bytes: ByteArray, directory: File): Boolean {
        directory.mkdirs()
        val bundleFile = directory.resolve("bundle.json")
        bundleFile.writeBytes(bytes)
        val signature = key.sign(bytes)
        directory.resolve("bundle.sig").writeBytes(signature)
        val digest = TestReleaseCrypto.sha256(bytes)
        val contentSignature = directory.resolve("signatures/$digest.sig")
        contentSignature.parentFile.mkdirs()
        contentSignature.writeBytes(signature)
        return true
    }
}

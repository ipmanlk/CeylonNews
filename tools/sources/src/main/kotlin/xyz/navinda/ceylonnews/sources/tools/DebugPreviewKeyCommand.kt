package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.util.Base64
import org.bouncycastle.jcajce.spec.MLDSAParameterSpec
import org.bouncycastle.jce.provider.BouncyCastleProvider

private val DEBUG_KEY_ID = Regex("^[A-Za-z0-9._-]{1,64}$")

/**
 * Makes or reuses the throwaway post-quantum signing key pair used only for debug
 * preview bundles. The pair is generated with a normal secure random source under the
 * build directory, kept until that directory is removed, and its private half stays
 * readable only by the owner.
 */
internal class DebugPreviewKeyCommand(
    private val out: PrintStream = System.out,
    private val provider: BouncyCastleProvider = BouncyCastleProvider()
) {
    fun run(privatePath: String, publicPath: String, keyId: String): Boolean {
        val id = keyId.trim()
        if (!DEBUG_KEY_ID.matches(id)) {
            out.println(
                "FAIL preview-key: the key id may contain only letters, digits, dot, " +
                    "underscore or hyphen, up to 64 characters."
            )
            return false
        }
        val privateFile = File(privatePath).absoluteFile
        val publicFile = File(publicPath).absoluteFile
        if (privateFile.isFile && publicFile.isFile) {
            restrictToOwner(privateFile)
            out.println("Reusing the throwaway debug preview key at ${privateFile.path}.")
            out.println("Key id: $id")
            return true
        }
        val pair = try {
            KeyPairGenerator.getInstance("MLDSA", provider)
                .apply { initialize(MLDSAParameterSpec.ml_dsa_65, SecureRandom()) }
                .generateKeyPair()
        } catch (error: Exception) {
            out.println("FAIL preview-key: cannot make a key pair: ${error.message}")
            return false
        }
        privateFile.parentFile?.mkdirs()
        publicFile.parentFile?.mkdirs()
        privateFile.writeText(privatePem(pair.private.encoded), Charsets.US_ASCII)
        publicFile.writeText(publicPem(pair.public.encoded), Charsets.US_ASCII)
        restrictToOwner(privateFile)
        out.println("Wrote the throwaway debug preview key to ${privateFile.path}.")
        out.println("Key id: $id")
        return true
    }

    private fun privatePem(encoded: ByteArray): String =
        "-----BEGIN PRIVATE KEY-----\n" + wrap(encoded) + "-----END PRIVATE KEY-----\n"

    private fun publicPem(encoded: ByteArray): String =
        "-----BEGIN PUBLIC KEY-----\n" + wrap(encoded) + "-----END PUBLIC KEY-----\n"

    private fun wrap(encoded: ByteArray): String =
        Base64.getMimeEncoder(64, "\n".toByteArray(Charsets.US_ASCII))
            .encodeToString(encoded) + "\n"

    private fun restrictToOwner(file: File) {
        try {
            Files.setPosixFilePermissions(
                file.toPath(),
                PosixFilePermissions.fromString("rw-------")
            )
        } catch (error: UnsupportedOperationException) {
            out.println(
                "warning: this file system cannot restrict $file; set its permissions " +
                    "so only you can read it."
            )
        }
    }
}

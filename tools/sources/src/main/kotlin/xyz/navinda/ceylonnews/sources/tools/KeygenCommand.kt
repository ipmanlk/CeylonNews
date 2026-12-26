package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyPairGenerator
import java.util.Base64
import org.bouncycastle.jcajce.spec.MLDSAParameterSpec
import org.bouncycastle.jce.provider.BouncyCastleProvider

private val KEY_ID = Regex("^[A-Za-z0-9._-]{1,64}$")

/**
 * Makes one post-quantum key pair for the bundle. Only the public half is printed, so a
 * private key never appears in a terminal, a log or a transcript. The private file is
 * created for the owner alone and is never overwritten.
 */
internal class KeygenCommand(
    private val out: PrintStream = System.out,
    private val provider: BouncyCastleProvider = BouncyCastleProvider()
) {
    fun run(privatePath: String, keyId: String): Boolean {
        val id = keyId.trim()
        if (!KEY_ID.matches(id)) {
            out.println(
                "FAIL keygen: the key id may contain only letters, digits, dot, " +
                    "underscore or hyphen, up to 64 characters."
            )
            return false
        }
        val privateFile = File(privatePath).absoluteFile
        val publicFile = File(
            privateFile.parentFile,
            privateFile.nameWithoutExtension + "-public.pem"
        )
        listOf(privateFile, publicFile).firstOrNull(File::exists)?.let { existing ->
            out.println(
                "FAIL keygen: $existing already exists; a key file is never overwritten. " +
                    "Choose another path."
            )
            return false
        }
        val pair = try {
            KeyPairGenerator.getInstance("MLDSA", provider).apply {
                initialize(MLDSAParameterSpec.ml_dsa_65)
            }.generateKeyPair()
        } catch (error: Exception) {
            out.println("FAIL keygen: cannot make a key pair: ${error.message}")
            return false
        }
        privateFile.parentFile?.mkdirs()
        privateFile.writeText(privatePem(pair.private.encoded), Charsets.US_ASCII)
        publicFile.writeText(publicPem(pair.public.encoded), Charsets.US_ASCII)
        restrictToOwner(privateFile)
        out.println("Wrote the private key to ${privateFile.path} (readable only by you).")
        out.println("Wrote the public key to ${publicFile.path}.")
        out.println("Key id: $id")
        out.println(
            "Store the private key offline: two copies on separate media in separate " +
                "places. Send only the public key file to whoever builds the app. " +
                "Never copy the private key into the repository or a chat."
        )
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

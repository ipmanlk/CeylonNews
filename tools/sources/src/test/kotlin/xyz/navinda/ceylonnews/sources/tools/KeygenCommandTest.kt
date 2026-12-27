package xyz.navinda.ceylonnews.sources.tools

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeygenCommandTest {
    @Test
    fun `keygen writes both halves and prints only the public half`() {
        val directory = Files.createTempDirectory("keygen").toFile()
        val privateFile = directory.resolve("spare-key.pem")
        val result = run(privateFile.path, "ceylonnews-sources-spare-ml-dsa-65-v1")

        assertTrue(result.text, result.ok)
        assertTrue(privateFile.isFile)
        val publicFile = directory.resolve("spare-key-public.pem")
        assertTrue(publicFile.isFile)
        val privateBody = privateFile.readText()
            .replace("-----BEGIN PRIVATE KEY-----", "")
            .replace("-----END PRIVATE KEY-----", "")
            .filterNot(Char::isWhitespace)
        assertTrue(publicFile.readText().contains("-----BEGIN PUBLIC KEY-----"))
        assertFalse(publicFile.readText(), privateBody in publicFile.readText())
        assertFalse(result.text, privateBody in result.text)
        assertFalse(result.text, "BEGIN PRIVATE KEY" in result.text)
        assertTrue(result.text, "Key id: ceylonnews-sources-spare-ml-dsa-65-v1" in result.text)
        assertTrue(result.text, privateFile.path in result.text)
        assertTrue(result.text, publicFile.path in result.text)
        assertEquals(
            PosixFilePermissions.fromString("rw-------"),
            Files.getPosixFilePermissions(privateFile.toPath())
        )
    }

    @Test
    fun `keygen never overwrites an existing key file`() {
        val directory = Files.createTempDirectory("keygen").toFile()
        val privateFile = directory.resolve("spare-key.pem")
        privateFile.writeText("already here\n")
        val before = privateFile.readText()
        val result = run(privateFile.path, "spare")

        assertFalse(result.text, result.ok)
        assertTrue(result.text, "already exists" in result.text)
        assertTrue(privateFile.readText() == before)
        assertFalse(directory.resolve("spare-key-public.pem").exists())
    }

    @Test
    fun `keygen refuses a key id with spaces or punctuation`() {
        val directory = Files.createTempDirectory("keygen").toFile()
        val result = run(directory.resolve("spare-key.pem").path, "not a key/id")

        assertFalse(result.text, result.ok)
        assertTrue(result.text, "key id" in result.text)
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    private fun run(privatePath: String, keyId: String): Result {
        val bytes = ByteArrayOutputStream()
        val out = PrintStream(bytes, true, Charsets.UTF_8)
        val ok = KeygenCommand(out).run(privatePath, keyId)
        return Result(ok, bytes.toString(Charsets.UTF_8))
    }

    private data class Result(val ok: Boolean, val text: String)
}

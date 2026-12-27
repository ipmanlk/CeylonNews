package xyz.navinda.ceylonnews.sources

import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.util.Base64
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.bouncycastle.jce.provider.BouncyCastleProvider
import xyz.navinda.ceylonnews.ingest.recipe.BundleRead
import xyz.navinda.ceylonnews.ingest.recipe.BundleReader
import xyz.navinda.ceylonnews.ingest.recipe.BundleSignatureCheck
import xyz.navinda.ceylonnews.ingest.recipe.BundleTrustedKeys
import xyz.navinda.ceylonnews.sources.recipe.RecipeAuthoring

/** Validates and bundles the curated source configurations. */
object SourcesTool {
    private val provider = BouncyCastleProvider()

    private val json = Json {
        prettyPrint = true
        explicitNulls = false
        encodeDefaults = true
    }

    @JvmStatic
    fun main(args: Array<String>) {
        require(args.isNotEmpty()) { usage }
        when (args[0]) {
            "bundle" -> {
                require(args.size == 6) { usage }
                bundle(
                    File(args[1]),
                    File(args[2]),
                    args[3].toInt(),
                    args[4],
                    Instant.parse(args[5]).toString()
                )
            }

            "sign" -> {
                require(args.size == 5) { usage }
                sign(File(args[1]), File(args[2]), File(args[3]), args[4])
            }

            "verify-bundle" -> {
                require(args.size == 3 || args.size == 5) { usage }
                val spareKeyId = args.getOrNull(3) ?: System.getenv(SPARE_KEY_ID_ENV)
                val sparePublicKey = args.getOrNull(4) ?: System.getenv(SPARE_PUBLIC_KEY_ENV)
                verifyBundleSignature(
                    File(args[1]),
                    File(args[2]),
                    BundleTrustedKeys.keys(spareKeyId, sparePublicKey)
                )
            }

            "preview-key" -> {
                require(args.size == 4) { usage }
                require(
                    xyz.navinda.ceylonnews.sources.tools.DebugPreviewKeyCommand(System.out)
                        .run(args[1], args[2], args[3])
                ) { "The debug preview key could not be written" }
            }

            "show" -> {
                require(args.size == 3) { usage }
                show(File(args[1]), args[2])
            }

            "fixtures" -> {
                require(args.size == 3) { usage }
                TestFixtures.write(File(args[1]), File(args[2]))
            }

            else -> error(usage)
        }
    }

    private fun bundle(
        directory: File,
        output: File,
        version: Int,
        keyId: String,
        publishedAt: String
    ) {
        val built = BundleBuild(directory).build(version, keyId, publishedAt)
        output.parentFile?.mkdirs()
        output.writeText(built.text)
        built.warnings.forEach(::println)
        println("Built ${built.bundle.pipelines.size} pipelines into $output")
    }

    private fun sign(input: File, output: File, keyFile: File, keyId: String) {
        require(input.isFile) { "Bundle not found: $input" }
        require(keyFile.isFile) { "Signing key not found: $keyFile" }
        val keyIdInBundle = (json.parseToJsonElement(input.readText()) as? JsonObject)
            ?.get("key_id")
            ?.let { (it as? JsonPrimitive)?.contentOrNull }
        require(keyIdInBundle == keyId) { "Bundle key_id does not match signing key id" }
        val pem = keyFile.readText()
            .replace("-----BEGIN PRIVATE KEY-----", "")
            .replace("-----END PRIVATE KEY-----", "")
            .filterNot(Char::isWhitespace)
        val key = KeyFactory.getInstance(BundleSignatureCheck.ALGORITHM, provider)
            .generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)))
        val signer = Signature.getInstance(BundleSignatureCheck.ALGORITHM, provider)
        signer.initSign(key)
        signer.update(input.readBytes())
        val signature = Base64.getEncoder().encodeToString(signer.sign())
        output.parentFile?.mkdirs()
        val detached = "${BundleSignatureCheck.ALGORITHM}\n$keyId\n$signature\n"
        output.writeText(detached, StandardCharsets.US_ASCII)
        val digest = sha256(input.readBytes())
        val signatures = File(output.parentFile, "signatures")
        signatures.listFiles { file -> file.extension == "sig" }?.forEach(File::delete)
        val digestSignature = File(signatures, "$digest.sig")
        digestSignature.parentFile?.mkdirs()
        digestSignature.writeText(detached, StandardCharsets.US_ASCII)
        println("Signed $input into $output with key $keyId")
    }

    private fun verifyBundleSignature(
        bundleFile: File,
        signatureFile: File,
        trustedKeys: Map<String, String>
    ) {
        require(bundleFile.isFile) { "Bundle not found: $bundleFile" }
        require(signatureFile.isFile) { "Signature not found: $signatureFile" }
        val read = BundleReader(trustedKeys)
            .read(bundleFile.readBytes(), signatureFile.readBytes())
        when (read) {
            is BundleRead.Rejected -> {
                require(false) {
                    "Bundle signature refused: " + read.problems.joinToString("; ") { it.message }
                }
            }

            is BundleRead.Accepted -> {
                println(
                    "Verified bundle signature ${read.envelope.version} with key ${read.keyId}"
                )
            }
        }
    }

    private fun show(sourcesDirectory: File, pipeline: String) {
        val finished = RecipeAuthoring(sourcesDirectory).build(pipeline)
        println(json.encodeToString(JsonElement.serializer(), finished.recipe))
        println()
        println("origins:")
        for ((field, origin) in finished.origins) {
            println("  $field <- $origin")
        }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private val usage = """Usage:
        bundle <directory> <output> <version> <key-id> <published-at>
        sign <bundle> <signature-output> <ml-dsa-65-private-key-pem> <key-id>
        verify-bundle <bundle> <signature> [<spare-key-id> <spare-public-key>]
        preview-key <private> <public> <key-id>
        show <directory> <publisher/language>
        fixtures <directory> <resources-directory>
    """.trimIndent()

    private const val SPARE_KEY_ID_ENV = "SOURCE_BUNDLE_SPARE_KEY_ID"
    private const val SPARE_PUBLIC_KEY_ENV = "SOURCE_BUNDLE_SPARE_PUBLIC_KEY"
}

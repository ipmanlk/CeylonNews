package xyz.navinda.ceylonnews.ingest.config

import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Verifies the detached source-bundle signature before trusting its JSON. */
class SourceBundleSignature(private val trustedKeys: Map<String, String>) {
    fun verify(payload: ByteArray, detachedSignature: ByteArray): SourceBundle {
        require(payload.size in 1..MAX_BUNDLE_BYTES) { "source_bundle_size_invalid" }
        require(detachedSignature.size in 1..MAX_SIGNATURE_BYTES) {
            "source_signature_size_invalid"
        }
        val lines = detachedSignature.toString(Charsets.US_ASCII)
            .trim()
            .split('\n', limit = 2)
        require(lines.size == 2) { "source_signature_invalid" }
        val keyId = lines[0].trim()
        val encodedKey = trustedKeys[keyId] ?: error("source_signing_key_unknown")
        val publicKey = KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(Base64.getDecoder().decode(encodedKey))
        )
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initVerify(publicKey)
        signature.update(payload)
        require(signature.verify(Base64.getDecoder().decode(lines[1].trim()))) {
            "source_signature_mismatch"
        }
        val bundle = SourceBundleLoader.parse(payload.toString(Charsets.UTF_8))
        require(bundle.keyId == keyId) { "source_key_id_mismatch" }
        val errors = SourceValidator.validate(bundle)
        require(errors.isEmpty()) { errors.joinToString("\n") }
        return bundle
    }

    companion object {
        const val MAX_BUNDLE_BYTES = 2 * 1024 * 1024
        const val MAX_SIGNATURE_BYTES = 512

        val productionKeys = mapOf(
            "prod-1" to
                "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEAc4fHtOJ4q3jDnzmo6xQHSFeZ6pK1zP2NggfYVbmq3bzFZd2hraPT9Lt/UUwUrjOIedwj30zSrn6ILZxCYFrsw=="
        )
    }
}

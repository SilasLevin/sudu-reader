package com.sudu.reader.core.plugin.external

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

sealed class SignatureStatus {
    data object Unsigned : SignatureStatus()

    data class Verified(
        val signerFingerprint: String,
        val publicKeyBase64: String
    ) : SignatureStatus()

    data class Invalid(val reason: String) : SignatureStatus()
}

sealed class TofuDecision {
    data class AllowedNewSigned(val signerFingerprint: String) : TofuDecision()
    data object AllowedNewUnsigned : TofuDecision()
    data class AllowedUpdateSameSigner(
        val signerFingerprint: String,
        val isDowngrade: Boolean
    ) : TofuDecision()
    data class AllowedUpgradeUnsignedToSigned(
        val signerFingerprint: String,
        val isDowngrade: Boolean
    ) : TofuDecision()
    data class AllowedUpdateUnsigned(val isDowngrade: Boolean) : TofuDecision()
    data class RejectedSignerMismatch(
        val existingFingerprint: String,
        val incomingFingerprint: String?
    ) : TofuDecision()

    val isAllowed: Boolean
        get() = this !is RejectedSignerMismatch
}

/**
 * ECDSA (NIST P-256 / `SHA256withECDSA`) package signer/verifier and TOFU policy evaluator.
 *
 * Uses standard JCA APIs available natively from Android API 26+ and JDK 17 with zero external dependencies.
 */
object PluginSignatureVerifier {
    const val MANIFEST_ENTRY = "manifest.json"
    const val MAIN_DEX_ENTRY = "classes.dex"
    const val META_INF_PREFIX = "META-INF/"
    const val DIGEST_MANIFEST_ENTRY = "META-INF/manifest.sha256"
    const val PUBLIC_KEY_ENTRY = "META-INF/signer.pub"
    const val SIGNATURE_ENTRY = "META-INF/signature.sig"

    private const val EC_ALGORITHM = "EC"
    private const val EC_CURVE = "secp256r1"
    private const val SIGNATURE_ALGORITHM = "SHA256withECDSA"

    fun generateEcKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance(EC_ALGORITHM)
        generator.initialize(ECGenParameterSpec(EC_CURVE))
        return generator.generateKeyPair()
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    fun formatShortFingerprint(fullHexSha256: String): String {
        val clean = fullHexSha256.uppercase().take(16)
        return clean.chunked(2).joinToString(":")
    }

    /**
     * Produces the deterministic digest manifest covering every non-META-INF file in sorted path order.
     */
    fun buildCanonicalDigestManifest(entries: Map<String, ByteArray>): ByteArray {
        val payloadEntries = entries
            .filterKeys { !it.startsWith(META_INF_PREFIX) }
            .toSortedMap()
        val sb = StringBuilder()
        for ((path, content) in payloadEntries) {
            sb.append(sha256Hex(content)).append("  ").append(path).append('\n')
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun signDigestManifest(digestManifest: ByteArray, privateKey: PrivateKey): ByteArray {
        val sig = Signature.getInstance(SIGNATURE_ALGORITHM)
        sig.initSign(privateKey)
        sig.update(digestManifest)
        return sig.sign()
    }

    fun encodePublicKeyPem(publicKey: PublicKey): ByteArray {
        val base64 = Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte()))
            .encodeToString(publicKey.encoded)
        val pem = "-----BEGIN PUBLIC KEY-----\n$base64\n-----END PUBLIC KEY-----\n"
        return pem.toByteArray(Charsets.US_ASCII)
    }

    fun decodePublicKey(rawBytes: ByteArray): PublicKey {
        val text = rawBytes.toString(Charsets.US_ASCII).trim()
        val derBytes = if (text.contains("BEGIN PUBLIC KEY")) {
            val cleaned = text
                .lineSequence()
                .filterNot { it.startsWith("-----") }
                .joinToString("")
                .replace(Regex("\\s+"), "")
            Base64.getDecoder().decode(cleaned)
        } else {
            runCatching { Base64.getDecoder().decode(text.replace(Regex("\\s+"), "")) }
                .getOrElse { rawBytes }
        }
        val spec = X509EncodedKeySpec(derBytes)
        return KeyFactory.getInstance(EC_ALGORITHM).generatePublic(spec)
    }

    /**
     * Verifies signature metadata and payload integrity against all entries extracted from a `.suduplugin`.
     */
    fun verifyEntries(entries: Map<String, ByteArray>): SignatureStatus {
        val digestBytes = entries[DIGEST_MANIFEST_ENTRY]
        val pubKeyBytes = entries[PUBLIC_KEY_ENTRY]
        val sigBytes = entries[SIGNATURE_ENTRY]

        if (digestBytes == null && pubKeyBytes == null && sigBytes == null) {
            return SignatureStatus.Unsigned
        }
        if (digestBytes == null || pubKeyBytes == null || sigBytes == null) {
            return SignatureStatus.Invalid("Incomplete signature metadata under META-INF/")
        }

        // 1. Parse and verify ECDSA signature over the exact digest manifest bytes.
        val publicKey = runCatching { decodePublicKey(pubKeyBytes) }
            .getOrElse { return SignatureStatus.Invalid("Invalid signer public key: ${it.message}") }

        val sigValid = runCatching {
            val verifier = Signature.getInstance(SIGNATURE_ALGORITHM)
            verifier.initVerify(publicKey)
            verifier.update(digestBytes)
            verifier.verify(sigBytes)
        }.getOrElse {
            return SignatureStatus.Invalid("Signature verification error: ${it.message}")
        }
        if (!sigValid) {
            return SignatureStatus.Invalid("Cryptographic signature does not match manifest.sha256")
        }

        // 2. Verify that manifest.sha256 covers the exact 1-to-1 set of non-META-INF entries with matching digests.
        val expectedEntries = parseDigestManifest(digestBytes)
            ?: return SignatureStatus.Invalid("Malformed META-INF/manifest.sha256 format")

        val actualPayloadPaths = entries.keys.filterNot { it.startsWith(META_INF_PREFIX) }.toSet()
        if (expectedEntries.keys != actualPayloadPaths) {
            val missing = expectedEntries.keys - actualPayloadPaths
            val extra = actualPayloadPaths - expectedEntries.keys
            return SignatureStatus.Invalid(
                "Signed file set mismatch (missing=${missing.size}, unexpected=${extra.size})"
            )
        }

        for ((path, expectedHash) in expectedEntries) {
            val actualContent = entries[path]
                ?: return SignatureStatus.Invalid("Signed entry missing: $path")
            val actualHash = sha256Hex(actualContent)
            if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                return SignatureStatus.Invalid("File digest mismatch for '$path'")
            }
        }

        val encodedPubKey = publicKey.encoded
        val fingerprint = sha256Hex(encodedPubKey)
        val pubBase64 = Base64.getEncoder().encodeToString(encodedPubKey)
        return SignatureStatus.Verified(
            signerFingerprint = fingerprint,
            publicKeyBase64 = pubBase64
        )
    }

    fun evaluateTofu(
        existing: InstalledExternalPlugin?,
        incomingSignature: SignatureStatus,
        incomingVersionCode: Int
    ): TofuDecision {
        val incomingFingerprint = (incomingSignature as? SignatureStatus.Verified)?.signerFingerprint

        if (existing == null) {
            return if (incomingFingerprint != null) {
                TofuDecision.AllowedNewSigned(incomingFingerprint)
            } else {
                TofuDecision.AllowedNewUnsigned
            }
        }

        val isDowngrade = incomingVersionCode < existing.manifest.versionCode
        val existingFingerprint = existing.signerFingerprint

        return when {
            existingFingerprint != null && incomingFingerprint == existingFingerprint -> {
                TofuDecision.AllowedUpdateSameSigner(
                    signerFingerprint = incomingFingerprint,
                    isDowngrade = isDowngrade
                )
            }
            existingFingerprint != null -> {
                // Hard TOFU protection: a signed plugin can never be overwritten by an unsigned
                // package or a package signed by a different key without explicit uninstall.
                TofuDecision.RejectedSignerMismatch(
                    existingFingerprint = existingFingerprint,
                    incomingFingerprint = incomingFingerprint
                )
            }
            incomingFingerprint != null -> {
                TofuDecision.AllowedUpgradeUnsignedToSigned(
                    signerFingerprint = incomingFingerprint,
                    isDowngrade = isDowngrade
                )
            }
            else -> {
                TofuDecision.AllowedUpdateUnsigned(isDowngrade = isDowngrade)
            }
        }
    }

    private fun parseDigestManifest(bytes: ByteArray): Map<String, String>? {
        val text = bytes.toString(Charsets.UTF_8)
        val result = linkedMapOf<String, String>()
        for (line in text.lineSequence()) {
            if (line.isEmpty()) continue
            val sepIdx = line.indexOf("  ")
            if (sepIdx != 64 || sepIdx + 2 >= line.length) return null
            val hash = line.substring(0, 64)
            if (!hash.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            val path = line.substring(66)
            if (path.isBlank() || result.containsKey(path)) return null
            result[path] = hash.lowercase()
        }
        return result.takeIf { it.isNotEmpty() }
    }
}

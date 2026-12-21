package org.feyrel.calendar.crypto

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

open class CryptoException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class AuthenticationFailed(message: String, cause: Throwable? = null) : CryptoException(message, cause)
    class MalformedEnvelope(message: String, cause: Throwable? = null) : CryptoException(message, cause)
    class UnsupportedVersion(message: String) : CryptoException(message)
    class PayloadTooLarge(message: String) : CryptoException(message)
    class WrongPassphrase(message: String = "Wrong passphrase or corrupted vault") : CryptoException(message)
}

/**
 * Application namespaces are bound into HKDF info and AAD so envelopes from one app
 * (e.g. Notes) can never be decrypted by, or replayed into, another (e.g. Calendar).
 */
object Namespaces {
    const val CALENDAR = "feyrel-calendar"
    const val NOTES = "feyrel-notes"
    const val SCANNER = "feyrel-scanner"
}

/** Object classes that may be encrypted. Each gets its own derived subkey. */
enum class CryptoPurpose(val id: String) {
    WRAP("wrap"), // key-encryption key wrapping the data key (never stored)
    VERIFIER("verifier"),
    INDEX("index"),
    BATCH("batch"),
    SNAPSHOT("snapshot"),
    BACKUP("backup"),
}

/**
 * Versioned authenticated envelope, binary:
 *
 *   "FCC1" (4) | formatVersion (1) | nonce (12) | AES-256-GCM ciphertext + tag
 *
 * The namespace, vault ID, purpose and object path are NOT transmitted; they are
 * reconstructed by the opener and bound as associated data. Moving a valid envelope
 * to another path, purpose, vault or app therefore fails authentication.
 */
object EnvelopeCodec {

    val MAGIC: ByteArray = byteArrayOf('F'.code.toByte(), 'C'.code.toByte(), 'C'.code.toByte(), '1'.code.toByte())
    private const val MAGIC_TEXT = "FCC1"
    const val FORMAT_VERSION = 1
    const val CIPHER = "AES-256-GCM"
    const val GCM_TAG_BITS = 128
    const val GCM_TAG_BYTES = 16
    const val GCM_NONCE_BYTES = 12
    const val KEY_BYTES = 32
    const val HEADER_BYTES = 5
    const val MAX_PLAINTEXT_BYTES = 16 * 1024 * 1024
    const val MAX_ENVELOPE_BYTES = MAX_PLAINTEXT_BYTES + HEADER_BYTES + GCM_NONCE_BYTES + GCM_TAG_BYTES
    const val FIRST_BYTE = 0
    const val VERSION_OFFSET = 4
    const val NONCE_OFFSET = 5
    const val CIPHERTEXT_OFFSET = HEADER_BYTES + GCM_NONCE_BYTES

    /** Domain separation: every contextual field is authenticated but never sent in clear. */
    fun aadFor(namespace: String, vaultId: String, purpose: CryptoPurpose, objectPath: String): ByteArray {
        listOf(namespace, vaultId, purpose.id, objectPath).forEach {
            require(it.isNotBlank() && !it.contains('|')) { "Envelope context components must be non-empty and contain no '|'" }
        }
        return "$MAGIC_TEXT|v$FORMAT_VERSION|$namespace|$vaultId|${purpose.id}|$objectPath".toByteArray(Charsets.UTF_8)
    }

    fun seal(
        plaintext: ByteArray,
        key: ByteArray,
        namespace: String,
        vaultId: String,
        purpose: CryptoPurpose,
        objectPath: String,
        nonce: ByteArray = KeyDerivation.randomBytes(GCM_NONCE_BYTES),
    ): ByteArray {
        requireKey(key)
        require(nonce.size == GCM_NONCE_BYTES) { "GCM nonce must be $GCM_NONCE_BYTES bytes" }
        if (plaintext.size > MAX_PLAINTEXT_BYTES) {
            throw CryptoException.PayloadTooLarge("Plaintext exceeds ${MAX_PLAINTEXT_BYTES / (1024 * 1024)} MiB limit")
        }
        val aad = aadFor(namespace, vaultId, purpose, objectPath)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(CIPHERTEXT_OFFSET + ciphertext.size)
            .put(MAGIC)
            .put(FORMAT_VERSION.toByte())
            .put(nonce)
            .put(ciphertext)
            .array()
    }

    fun open(
        envelope: ByteArray,
        key: ByteArray,
        namespace: String,
        vaultId: String,
        purpose: CryptoPurpose,
        objectPath: String,
    ): ByteArray {
        requireKey(key)
        if (envelope.size > MAX_ENVELOPE_BYTES) {
            throw CryptoException.PayloadTooLarge("Envelope exceeds maximum size")
        }
        if (envelope.size < CIPHERTEXT_OFFSET + GCM_TAG_BYTES) {
            throw CryptoException.MalformedEnvelope("Envelope is too short")
        }
        if (!envelope.copyOfRange(FIRST_BYTE, VERSION_OFFSET).contentEquals(MAGIC)) {
            throw CryptoException.MalformedEnvelope("Not an FCC envelope (magic mismatch)")
        }
        val version = envelope[VERSION_OFFSET].toInt() and 0xFF
        if (version != FORMAT_VERSION) {
            throw CryptoException.UnsupportedVersion("Unsupported envelope format version $version (expected $FORMAT_VERSION)")
        }
        val nonce = envelope.copyOfRange(NONCE_OFFSET, CIPHERTEXT_OFFSET)
        val aad = aadFor(namespace, vaultId, purpose, objectPath)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        try {
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            cipher.updateAAD(aad)
            return cipher.doFinal(envelope, CIPHERTEXT_OFFSET, envelope.size - CIPHERTEXT_OFFSET)
        } catch (e: GeneralSecurityException) {
            // AEADBadTagException: tampering, wrong key, or replay into a different context
            throw CryptoException.AuthenticationFailed(
                "Envelope authentication failed (tampered, wrong key, or wrong context)",
                e,
            )
        }
    }

    private fun requireKey(key: ByteArray) {
        require(key.size == KEY_BYTES) { "AES-256 key must be $KEY_BYTES bytes" }
    }
}

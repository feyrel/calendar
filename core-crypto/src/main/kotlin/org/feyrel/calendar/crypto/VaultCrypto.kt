package org.feyrel.calendar.crypto

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class KdfParams(
    val algo: String = "Argon2id",
    val version: Int = 19,
    val memoryKiB: Int,
    val iterations: Int,
    val parallelism: Int,
    val saltB64: String,
)

/**
 * Public, unencrypted vault descriptor stored remotely as `vault.json`.
 * It carries only key-derivation parameters, the wrapped data key and a verifier —
 * never any calendar data, names or metadata.
 */
@Serializable
data class VaultDescriptor(
    val magic: String = VAULT_MAGIC,
    val formatVersion: Int = VAULT_FORMAT_VERSION,
    val namespace: String,
    val vaultId: String,
    val kdf: KdfParams,
    val wrappedDekB64: String,
    val verifierB64: String,
) {
    companion object {
        const val VAULT_MAGIC = "FCV1"
        const val VAULT_FORMAT_VERSION = 1
        const val MAX_DESCRIPTOR_CHARS = 16 * 1024
    }
}

/**
 * Envelope-encryption vault:
 *
 *   passphrase --Argon2id(salt)--> HKDF --> KEK --AES-256-GCM wraps--> DEK (random, 256-bit)
 *   DEK --HKDF-SHA256(vaultId, "namespace:v1:purpose")--> purpose-bound subkeys
 *
 * Changing the passphrase re-wraps the DEK only; remote data is never re-encrypted.
 * The DEK can be retained locally under Android Keystore wrapping so background sync
 * does not need the passphrase.
 */
class VaultCrypto private constructor(
    val descriptor: VaultDescriptor,
    private val dek: ByteArray,
) {
    private val subkeys = ConcurrentHashMap<CryptoPurpose, ByteArray>()
    private val lock = Any()
    @Volatile
    private var destroyed = false

    val namespace: String get() = descriptor.namespace
    val vaultId: String get() = descriptor.vaultId

    fun seal(plaintext: ByteArray, purpose: CryptoPurpose, objectPath: String): ByteArray = synchronized(lock) {
        check(!destroyed) { "VaultCrypto has been destroyed" }
        EnvelopeCodec.seal(plaintext, keyForLocked(purpose), namespace, vaultId, purpose, objectPath)
    }

    fun open(envelope: ByteArray, purpose: CryptoPurpose, objectPath: String): ByteArray = synchronized(lock) {
        check(!destroyed) { "VaultCrypto has been destroyed" }
        EnvelopeCodec.open(envelope, keyForLocked(purpose), namespace, vaultId, purpose, objectPath)
    }

    fun exportDescriptorJson(): String = json.encodeToString(descriptor)

    /** Returns a copy of the 256-bit DEK for platform-protected local storage (e.g. Android Keystore). */
    fun exportDekCopy(): ByteArray = synchronized(lock) {
        check(!destroyed) { "VaultCrypto has been destroyed" }
        dek.copyOf()
    }

    /** Returns a new vault sharing the same DEK/vaultId but wrapped under a new passphrase. */
    fun changePassphrase(newPassphrase: CharArray, profile: KeyDerivation.Argon2Profile): VaultCrypto {
        val dekCopy = exportDekCopy()
        val salt = KeyDerivation.randomSalt()
        val kek = deriveKek(newPassphrase, salt, profile, descriptor.vaultId, descriptor.namespace)
        try {
            val wrapped = EnvelopeCodec.seal(dekCopy, kek, namespace, vaultId, CryptoPurpose.WRAP, OBJECT_PATH_DEK)
            val newDescriptor = descriptor.copy(
                kdf = KdfParams(
                    memoryKiB = profile.memoryKiB,
                    iterations = profile.iterations,
                    parallelism = profile.parallelism,
                    saltB64 = KeyDerivation.b64Encode(salt),
                ),
                wrappedDekB64 = KeyDerivation.b64Encode(wrapped),
            )
            return VaultCrypto(newDescriptor, dekCopy.copyOf())
        } finally {
            java.util.Arrays.fill(kek, 0)
            java.util.Arrays.fill(dekCopy, 0)
        }
    }

    /** Zeroes retained key material. The instance must not be used afterwards. */
    fun destroy() {
        synchronized(lock) {
            destroyed = true
            subkeys.values.forEach { java.util.Arrays.fill(it, 0) }
            subkeys.clear()
            java.util.Arrays.fill(dek, 0)
        }
    }

    private fun keyForLocked(purpose: CryptoPurpose): ByteArray =
        subkeys[purpose] ?: KeyDerivation.subkey(dek, vaultId, purpose.id, namespace).also { subkeys[purpose] = it }

    companion object {
        const val OBJECT_PATH_DEK = "dek"
        const val OBJECT_PATH_VERIFIER = "verifier"
        private val VERIFIER_PLAINTEXT = "FEYREL-CALENDAR-VAULT-VERIFIER-v1".toByteArray(Charsets.UTF_8)
        private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }

        /** Creates a brand-new vault with a fresh random DEK. */
        fun create(
            namespace: String,
            passphrase: CharArray,
            profile: KeyDerivation.Argon2Profile = KeyDerivation.DEFAULT_PROFILE,
        ): VaultCrypto {
            val dek = KeyDerivation.randomBytes(EnvelopeCodec.KEY_BYTES)
            val salt = KeyDerivation.randomSalt()
            val vaultId = "v-" + KeyDerivation.b64Encode(KeyDerivation.randomBytes(12))
            val kek = deriveKek(passphrase, salt, profile, vaultId, namespace)
            try {
                val wrapped = EnvelopeCodec.seal(dek, kek, namespace, vaultId, CryptoPurpose.WRAP, OBJECT_PATH_DEK)
                val verifierKey = KeyDerivation.subkey(dek, vaultId, CryptoPurpose.VERIFIER.id, namespace)
                val verifier = try {
                    EnvelopeCodec.seal(VERIFIER_PLAINTEXT, verifierKey, namespace, vaultId, CryptoPurpose.VERIFIER, OBJECT_PATH_VERIFIER)
                } finally {
                    java.util.Arrays.fill(verifierKey, 0)
                }
                val descriptor = VaultDescriptor(
                    namespace = namespace,
                    vaultId = vaultId,
                    kdf = KdfParams(
                        memoryKiB = profile.memoryKiB,
                        iterations = profile.iterations,
                        parallelism = profile.parallelism,
                        saltB64 = KeyDerivation.b64Encode(salt),
                    ),
                    wrappedDekB64 = KeyDerivation.b64Encode(wrapped),
                    verifierB64 = KeyDerivation.b64Encode(verifier),
                )
                return VaultCrypto(descriptor, dek)
            } finally {
                java.util.Arrays.fill(kek, 0)
            }
        }

        /** Validates descriptor structure and KDF bounds without deriving keys (safe on untrusted input). */
        fun parseDescriptor(raw: String, expectedNamespace: String): VaultDescriptor {
            if (raw.length > VaultDescriptor.MAX_DESCRIPTOR_CHARS) {
                throw CryptoException.MalformedEnvelope("vault.json exceeds maximum size")
            }
            val descriptor = try {
                json.decodeFromString<VaultDescriptor>(raw)
            } catch (e: Exception) {
                throw CryptoException.MalformedEnvelope("vault.json is not a valid vault descriptor", e)
            }
            if (descriptor.magic != VaultDescriptor.VAULT_MAGIC) {
                throw CryptoException.MalformedEnvelope("vault.json magic mismatch")
            }
            if (descriptor.formatVersion != VaultDescriptor.VAULT_FORMAT_VERSION) {
                throw CryptoException.UnsupportedVersion(
                    "Unsupported vault format version ${descriptor.formatVersion}",
                )
            }
            if (descriptor.namespace != expectedNamespace) {
                throw CryptoException.MalformedEnvelope("vault.json belongs to a different application namespace")
            }
            if (descriptor.vaultId.isBlank() || descriptor.vaultId.contains('|')) {
                throw CryptoException.MalformedEnvelope("vault.json has an invalid vault id")
            }
            val kdf = descriptor.kdf
            if (kdf.algo != "Argon2id" || kdf.version != 19) {
                throw CryptoException.UnsupportedVersion("vault.json uses an unsupported KDF (${kdf.algo} v${kdf.version})")
            }
            // Enforce bounded parameters BEFORE any memory is allocated (DoS protection).
            if (kdf.memoryKiB !in KeyDerivation.MIN_MEMORY_KIB..KeyDerivation.MAX_MEMORY_KIB ||
                kdf.iterations !in KeyDerivation.MIN_ITERATIONS..KeyDerivation.MAX_ITERATIONS ||
                kdf.parallelism !in KeyDerivation.MIN_PARALLELISM..KeyDerivation.MAX_PARALLELISM
            ) {
                throw CryptoException.MalformedEnvelope("vault.json KDF parameters are outside permitted bounds")
            }
            val salt = try {
                KeyDerivation.b64Decode(kdf.saltB64)
            } catch (e: IllegalArgumentException) {
                throw CryptoException.MalformedEnvelope("vault.json salt is not valid base64url", e)
            }
            if (salt.size !in 8..64) {
                throw CryptoException.MalformedEnvelope("vault.json salt has invalid length")
            }
            try {
                KeyDerivation.b64Decode(descriptor.wrappedDekB64)
            } catch (e: IllegalArgumentException) {
                throw CryptoException.MalformedEnvelope("vault.json wrapped data key is not valid base64url", e)
            }
            try {
                KeyDerivation.b64Decode(descriptor.verifierB64)
            } catch (e: IllegalArgumentException) {
                throw CryptoException.MalformedEnvelope("vault.json verifier is not valid base64url", e)
            }
            return descriptor
        }

        /** Unlocks a vault from its public descriptor and the user passphrase. */
        fun unlock(descriptorJson: String, passphrase: CharArray, expectedNamespace: String): VaultCrypto {
            val descriptor = parseDescriptor(descriptorJson, expectedNamespace)
            val salt = KeyDerivation.b64Decode(descriptor.kdf.saltB64)
            val profile = KeyDerivation.Argon2Profile(
                memoryKiB = descriptor.kdf.memoryKiB,
                iterations = descriptor.kdf.iterations,
                parallelism = descriptor.kdf.parallelism,
            )
            val kek = deriveKek(passphrase, salt, profile, descriptor.vaultId, descriptor.namespace)
            try {
                val wrapped = KeyDerivation.b64Decode(descriptor.wrappedDekB64)
                val dek = try {
                    EnvelopeCodec.open(wrapped, kek, descriptor.namespace, descriptor.vaultId, CryptoPurpose.WRAP, OBJECT_PATH_DEK)
                } catch (e: CryptoException.AuthenticationFailed) {
                    throw CryptoException.WrongPassphrase()
                } catch (e: CryptoException.MalformedEnvelope) {
                    throw CryptoException.MalformedEnvelope("vault.json wrapped data key is malformed", e)
                }
                if (dek.size != EnvelopeCodec.KEY_BYTES) {
                    java.util.Arrays.fill(dek, 0)
                    throw CryptoException.MalformedEnvelope("vault.json wrapped data key has invalid length")
                }
                return try {
                    fromDek(descriptor, dek)
                } finally {
                    java.util.Arrays.fill(dek, 0)
                }
            } finally {
                java.util.Arrays.fill(kek, 0)
            }
        }

        /** Restores a vault from a locally retained DEK, verifying it against the remote verifier. */
        fun fromDek(descriptor: VaultDescriptor, dek: ByteArray): VaultCrypto {
            if (dek.size != EnvelopeCodec.KEY_BYTES) {
                throw CryptoException.MalformedEnvelope("Retained data key has invalid length")
            }
            val verifier = try {
                KeyDerivation.b64Decode(descriptor.verifierB64)
            } catch (e: IllegalArgumentException) {
                throw CryptoException.MalformedEnvelope("vault.json verifier is not valid base64url", e)
            }
            val verifierKey = KeyDerivation.subkey(dek, descriptor.vaultId, CryptoPurpose.VERIFIER.id, descriptor.namespace)
            try {
                val plain = EnvelopeCodec.open(
                    verifier, verifierKey, descriptor.namespace, descriptor.vaultId, CryptoPurpose.VERIFIER, OBJECT_PATH_VERIFIER,
                )
                if (!plain.contentEquals(VERIFIER_PLAINTEXT)) {
                    throw CryptoException.AuthenticationFailed("Vault verifier mismatch")
                }
            } catch (e: CryptoException.AuthenticationFailed) {
                throw CryptoException.AuthenticationFailed("Retained data key does not match the remote vault")
            } finally {
                java.util.Arrays.fill(verifierKey, 0)
            }
            return VaultCrypto(descriptor, dek.copyOf())
        }

        private fun deriveKek(
            passphrase: CharArray,
            salt: ByteArray,
            profile: KeyDerivation.Argon2Profile,
            vaultId: String,
            namespace: String,
        ): ByteArray {
            val argon = KeyDerivation.deriveMasterKey(passphrase, salt, profile)
            return try {
                // Never use raw KDF output directly as an AES key.
                KeyDerivation.hkdfSha256(
                    ikm = argon,
                    salt = vaultId.toByteArray(Charsets.UTF_8),
                    info = "$namespace:v1:kek-wrap".toByteArray(Charsets.UTF_8),
                    outputBytes = 32,
                )
            } finally {
                java.util.Arrays.fill(argon, 0)
            }
        }

        fun sha256Hex(input: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(input).joinToString("") { "%02x".format(it) }

        fun b64Encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}

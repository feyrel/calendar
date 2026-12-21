package org.feyrel.calendar.crypto

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class EncryptedBackupFile(
    val magic: String = MAGIC,
    val formatVersion: Int = FORMAT_VERSION,
    val vault: VaultDescriptor,
    val payloadB64: String,
) {
    companion object {
        const val MAGIC = "FCB1"
        const val FORMAT_VERSION = 1
        const val OBJECT_PATH = "backup.json"
        const val MAX_BACKUP_FILE_CHARS = 24 * 1024 * 1024
    }
}

/**
 * Encrypts and authenticates local backup payloads using the existing [VaultCrypto]
 * (Argon2id + HKDF-SHA256 + AES-256-GCM) with dedicated [CryptoPurpose.BACKUP] key separation.
 * No plaintext temporary files are created; encryption happens strictly in memory.
 */
object EncryptedBackupCodec {

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = false
    }

    private val ENCRYPTED_BACKUP_PREFIX_RE = Regex("""^\{\s*"magic"\s*:\s*"${EncryptedBackupFile.MAGIC}"""")

    fun isEncryptedBackup(content: String): Boolean {
        val head = content.trimStart().take(128)
        return ENCRYPTED_BACKUP_PREFIX_RE.containsMatchIn(head)
    }

    fun encrypt(
        plaintextUtf8: String,
        passphrase: CharArray,
        namespace: String = Namespaces.CALENDAR,
        profile: KeyDerivation.Argon2Profile = KeyDerivation.DEFAULT_PROFILE,
    ): String {
        require(passphrase.size >= 8) { "Backup passphrase must be at least 8 characters" }
        val vault = VaultCrypto.create(namespace, passphrase, profile)
        try {
            val sealed = vault.seal(
                plaintext = plaintextUtf8.toByteArray(Charsets.UTF_8),
                purpose = CryptoPurpose.BACKUP,
                objectPath = EncryptedBackupFile.OBJECT_PATH,
            )
            val file = EncryptedBackupFile(
                vault = vault.descriptor,
                payloadB64 = KeyDerivation.b64Encode(sealed),
            )
            return json.encodeToString(file)
        } finally {
            vault.destroy()
        }
    }

    fun decrypt(
        encryptedJson: String,
        passphrase: CharArray,
        expectedNamespace: String = Namespaces.CALENDAR,
    ): String {
        if (encryptedJson.length > EncryptedBackupFile.MAX_BACKUP_FILE_CHARS) {
            throw CryptoException.PayloadTooLarge("Encrypted backup exceeds maximum permitted size")
        }
        val parsed = try {
            json.decodeFromString<EncryptedBackupFile>(encryptedJson)
        } catch (e: Exception) {
            throw CryptoException.MalformedEnvelope("Backup file is not a valid encrypted backup", e)
        }
        if (parsed.magic != EncryptedBackupFile.MAGIC) {
            throw CryptoException.MalformedEnvelope("Encrypted backup magic mismatch")
        }
        if (parsed.formatVersion != EncryptedBackupFile.FORMAT_VERSION) {
            throw CryptoException.UnsupportedVersion("Unsupported encrypted backup version ${parsed.formatVersion}")
        }
        val descriptorJson = json.encodeToString(parsed.vault)
        val vault = VaultCrypto.unlock(descriptorJson, passphrase, expectedNamespace)
        try {
            val sealed = try {
                KeyDerivation.b64Decode(parsed.payloadB64)
            } catch (e: IllegalArgumentException) {
                throw CryptoException.MalformedEnvelope("Encrypted backup payload is not valid base64url", e)
            }
            val plain = vault.open(sealed, CryptoPurpose.BACKUP, EncryptedBackupFile.OBJECT_PATH)
            return plain.toString(Charsets.UTF_8)
        } finally {
            vault.destroy()
        }
    }
}

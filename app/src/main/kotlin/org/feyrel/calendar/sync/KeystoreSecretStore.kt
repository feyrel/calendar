package org.feyrel.calendar.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Protects locally retained sync secrets (provider credential and vault DEK) using an
 * Android Keystore AES-256-GCM key. Never logs secret material.
 */
class KeystoreSecretStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val keyLock = Any()

    fun saveSecrets(connectionSecret: String?, vaultDek: ByteArray) {
        val encSecret = connectionSecret?.let { secret ->
            val bytes = secret.toByteArray(Charsets.UTF_8)
            try {
                encrypt(bytes, KEY_CONNECTION_SECRET)
            } finally {
                java.util.Arrays.fill(bytes, 0)
            }
        }
        val encDek = encrypt(vaultDek, KEY_VAULT_DEK)
        prefs.edit().apply {
            if (encSecret == null) remove(KEY_CONNECTION_SECRET) else putString(KEY_CONNECTION_SECRET, encSecret)
            putString(KEY_VAULT_DEK, encDek)
        }.commit()
    }

    fun loadConnectionSecret(): String? {
        val raw = prefs.getString(KEY_CONNECTION_SECRET, null) ?: return null
        return runCatching {
            val plain = decrypt(raw, KEY_CONNECTION_SECRET)
            try {
                plain.toString(Charsets.UTF_8)
            } finally {
                java.util.Arrays.fill(plain, 0)
            }
        }.getOrNull()
    }

    fun loadVaultDek(): ByteArray? {
        val raw = prefs.getString(KEY_VAULT_DEK, null) ?: return null
        return runCatching { decrypt(raw, KEY_VAULT_DEK) }.getOrNull()
    }

    fun clearAll() {
        synchronized(keyLock) {
            prefs.edit().clear().commit()
            runCatching {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                if (ks.containsAlias(KEY_ALIAS)) {
                    ks.deleteEntry(KEY_ALIAS)
                }
            }
        }
    }

    private fun getOrCreateKey(): SecretKey = synchronized(keyLock) {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        generator.generateKey()
    }

    private fun encrypt(plaintext: ByteArray, aadKey: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(aadKey.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String, aadKey: String): ByteArray {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        require(combined.size > GCM_IV_BYTES) { "Corrupted Keystore secret blob" }
        val iv = combined.copyOfRange(0, GCM_IV_BYTES)
        val key = getOrCreateKey()
        val spec = GCMParameterSpec(GCM_TAG_BITS, iv)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, spec)
            cipher.updateAAD(aadKey.toByteArray(Charsets.UTF_8))
            cipher.doFinal(combined, GCM_IV_BYTES, combined.size - GCM_IV_BYTES)
        } catch (_: Exception) {
            // Backward-compatible fallback for secrets encrypted before AAD binding was added.
            val legacyCipher = Cipher.getInstance(TRANSFORMATION)
            legacyCipher.init(Cipher.DECRYPT_MODE, key, spec)
            legacyCipher.doFinal(combined, GCM_IV_BYTES, combined.size - GCM_IV_BYTES)
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "org.feyrel.calendar.sync.master_wrap_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val PREFS_NAME = "feyrel_calendar_keystore_secrets"
        private const val KEY_CONNECTION_SECRET = "webdav_pass_gcm"
        private const val KEY_VAULT_DEK = "vault_dek_gcm"
    }
}

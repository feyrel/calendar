package org.feyrel.calendar.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

class CryptoTest {

    private val profile = KeyDerivation.TEST_PROFILE
    private val passphrase = "correct horse battery staple".toCharArray()

    private fun assertThrows(expected: Class<out Throwable>, block: () -> Unit): Throwable {
        try {
            block()
        } catch (e: Throwable) {
            val cause = e as? CryptoException ?: e
            assertTrue("expected ${expected.simpleName} but got ${cause.javaClass.simpleName}: ${cause.message}", expected.isInstance(cause))
            return cause
        }
        fail("expected ${expected.simpleName} but nothing was thrown")
        throw AssertionError()
    }

    @Test
    fun `hkdf sha256 matches RFC 5869 test case 1`() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = ByteArray(13) { it.toByte() }
        val info = byteArrayOf(0xf0.toByte(), 0xf1.toByte(), 0xf2.toByte(), 0xf3.toByte(), 0xf4.toByte(), 0xf5.toByte(), 0xf6.toByte(), 0xf7.toByte(), 0xf8.toByte(), 0xf9.toByte())
        val okm = KeyDerivation.hkdfSha256(ikm, salt, info, 42)
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            okm.joinToString("") { "%02x".format(it) },
        )
    }

    @Test
    fun `argon2id profile bounds are enforced`() {
        assertThrows(IllegalArgumentException::class.java) { KeyDerivation.deriveMasterKey(passphrase, ByteArray(16), KeyDerivation.Argon2Profile(1024, 3, 1)) }
        assertThrows(IllegalArgumentException::class.java) { KeyDerivation.deriveMasterKey(passphrase, ByteArray(16), KeyDerivation.Argon2Profile(32768, 99, 1)) }
        assertThrows(IllegalArgumentException::class.java) { KeyDerivation.deriveMasterKey(passphrase, ByteArray(16), KeyDerivation.Argon2Profile(32768, 3, 64)) }
    }

    @Test
    fun `envelope round trip and unique nonces`() {
        val key = KeyDerivation.randomBytes(32)
        val plain = "secret event: Dentist tomorrow".toByteArray()
        val a = EnvelopeCodec.seal(plain, key, Namespaces.CALENDAR, "v1", CryptoPurpose.BATCH, "batches/abc")
        val b = EnvelopeCodec.seal(plain, key, Namespaces.CALENDAR, "v1", CryptoPurpose.BATCH, "batches/abc")
        assertFalse(a.contentEquals(b)) // fresh random nonce per operation
        assertArrayEquals(plain, EnvelopeCodec.open(a, key, Namespaces.CALENDAR, "v1", CryptoPurpose.BATCH, "batches/abc"))
        // Header layout: magic + version + nonce, no plaintext or context leaked in clear
        assertEquals("FCC1", a.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        assertEquals(1, a[4].toInt())
        assertFalse(a.toString(Charsets.ISO_8859_1).contains("Dentist"))
    }

    @Test
    fun `envelope rejects tampering wrong key and replay into another context`() {
        val key = KeyDerivation.randomBytes(32)
        val sealed = EnvelopeCodec.seal("x".toByteArray(), key, Namespaces.CALENDAR, "v1", CryptoPurpose.INDEX, "index")

        val tampered = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0x01).toByte() }
        assertThrows(CryptoException.AuthenticationFailed::class.java) {
            EnvelopeCodec.open(tampered, key, Namespaces.CALENDAR, "v1", CryptoPurpose.INDEX, "index")
        }
        assertThrows(CryptoException.AuthenticationFailed::class.java) {
            EnvelopeCodec.open(sealed, KeyDerivation.randomBytes(32), Namespaces.CALENDAR, "v1", CryptoPurpose.INDEX, "index")
        }
        // Same key material cannot be replayed into a different path, purpose, vault or app namespace
        assertThrows(CryptoException.AuthenticationFailed::class.java) {
            EnvelopeCodec.open(sealed, key, Namespaces.CALENDAR, "v1", CryptoPurpose.INDEX, "index2")
        }
        assertThrows(CryptoException.AuthenticationFailed::class.java) {
            EnvelopeCodec.open(sealed, key, Namespaces.CALENDAR, "v1", CryptoPurpose.SNAPSHOT, "index")
        }
        assertThrows(CryptoException.AuthenticationFailed::class.java) {
            EnvelopeCodec.open(sealed, key, Namespaces.CALENDAR, "v2", CryptoPurpose.INDEX, "index")
        }
        assertThrows(CryptoException.AuthenticationFailed::class.java) {
            EnvelopeCodec.open(sealed, key, Namespaces.NOTES, "v1", CryptoPurpose.INDEX, "index")
        }
    }

    @Test
    fun `envelope rejects malformed plaintext and unsupported versions`() {
        val key = KeyDerivation.randomBytes(32)
        val ctx = { data: ByteArray -> EnvelopeCodec.open(data, key, Namespaces.CALENDAR, "v1", CryptoPurpose.INDEX, "index") }

        assertThrows(CryptoException.MalformedEnvelope::class.java) { ctx("BEGIN:VCALENDAR".toByteArray()) }
        assertThrows(CryptoException.MalformedEnvelope::class.java) { ctx("{\"events\":[]}".toByteArray()) }
        assertThrows(CryptoException.MalformedEnvelope::class.java) { ctx(ByteArray(10)) }

        for (badVersion in listOf(0, 2, 255)) {
            val future = EnvelopeCodec.seal("x".toByteArray(), key, Namespaces.CALENDAR, "v1", CryptoPurpose.INDEX, "index")
            future[EnvelopeCodec.VERSION_OFFSET] = badVersion.toByte()
            assertThrows(CryptoException.UnsupportedVersion::class.java) { ctx(future) }
        }
    }

    @Test
    fun `vault create unlock round trip and wrong passphrase`() {
        val vault = VaultCrypto.create(Namespaces.CALENDAR, passphrase, profile)
        val descriptorJson = vault.exportDescriptorJson()

        // Public descriptor must not contain the passphrase or any key material in clear
        assertFalse(descriptorJson.contains(String(passphrase)))
        assertTrue(descriptorJson.contains("\"algo\":\"Argon2id\""))

        val reopened = VaultCrypto.unlock(descriptorJson, passphrase, Namespaces.CALENDAR)
        val sealed = vault.seal("Dentist 15:00".toByteArray(), CryptoPurpose.BATCH, "batches/aa")
        assertArrayEquals("Dentist 15:00".toByteArray(), reopened.open(sealed, CryptoPurpose.BATCH, "batches/aa"))

        assertThrows(CryptoException.WrongPassphrase::class.java) {
            VaultCrypto.unlock(descriptorJson, "wrong pass".toCharArray(), Namespaces.CALENDAR)
        }
        assertThrows(CryptoException.MalformedEnvelope::class.java) {
            VaultCrypto.unlock(descriptorJson, passphrase, Namespaces.NOTES)
        }
    }

    @Test
    fun `passphrase change re-wraps the data key without re-encrypting data`() {
        val original = VaultCrypto.create(Namespaces.CALENDAR, passphrase, profile)
        val sealed = original.seal("top secret".toByteArray(), CryptoPurpose.SNAPSHOT, "snapshots/s1")

        val rotated = original.changePassphrase("new passphrase".toCharArray(), profile)
        val reopenedNew = VaultCrypto.unlock(rotated.exportDescriptorJson(), "new passphrase".toCharArray(), Namespaces.CALENDAR)
        assertArrayEquals("top secret".toByteArray(), reopenedNew.open(sealed, CryptoPurpose.SNAPSHOT, "snapshots/s1"))

        assertThrows(CryptoException.WrongPassphrase::class.java) {
            VaultCrypto.unlock(rotated.exportDescriptorJson(), passphrase, Namespaces.CALENDAR)
        }
    }

    @Test
    fun `retained data key is verified against the remote verifier`() {
        val vault = VaultCrypto.create(Namespaces.CALENDAR, passphrase, profile)
        val dek = KeyDerivation.randomBytes(32) // wrong DEK
        assertThrows(CryptoException.AuthenticationFailed::class.java) {
            VaultCrypto.fromDek(vault.descriptor, dek)
        }
    }

    @Test
    fun `hostile vault descriptor is rejected before allocating memory`() {
        val vault = VaultCrypto.create(Namespaces.CALENDAR, passphrase, profile)

        val hugeMemory = vault.exportDescriptorJson()
            .replace("\"memoryKiB\":${profile.memoryKiB}", "\"memoryKiB\":2147483647")
        assertThrows(CryptoException.MalformedEnvelope::class.java) {
            VaultCrypto.unlock(hugeMemory, passphrase, Namespaces.CALENDAR)
        }

        val futureVersion = vault.exportDescriptorJson().replace("\"formatVersion\":1", "\"formatVersion\":2")
        assertThrows(CryptoException.UnsupportedVersion::class.java) {
            VaultCrypto.unlock(futureVersion, passphrase, Namespaces.CALENDAR)
        }

        val unknownKdf = vault.exportDescriptorJson().replace("\"algo\":\"Argon2id\"", "\"algo\":\"PlainMD5\"")
        assertThrows(CryptoException.UnsupportedVersion::class.java) {
            VaultCrypto.unlock(unknownKdf, passphrase, Namespaces.CALENDAR)
        }

        val unknownField = vault.exportDescriptorJson().replaceFirst("{", "{\"extra\":1,")
        assertThrows(CryptoException.MalformedEnvelope::class.java) {
            VaultCrypto.unlock(unknownField, passphrase, Namespaces.CALENDAR)
        }
    }

    @Test
    fun `vault ids are unique and subkeys are purpose separated`() {
        val a = VaultCrypto.create(Namespaces.CALENDAR, passphrase, profile)
        val b = VaultCrypto.create(Namespaces.CALENDAR, passphrase, profile)
        assertNotEquals(a.vaultId, b.vaultId)

        val master = KeyDerivation.randomBytes(32)
        val kIndex = KeyDerivation.subkey(master, "v1", CryptoPurpose.INDEX.id)
        val kBatch = KeyDerivation.subkey(master, "v1", CryptoPurpose.BATCH.id)
        assertFalse(kIndex.contentEquals(kBatch))
        assertEquals(32, Base64.getUrlDecoder().decode(KeyDerivation.b64Encode(master)).size)
    }

    @Test
    fun `encrypted backup round trip rejects wrong passphrase tampering and wrong namespace`() {
        val secretJson = "{\"calendars\":[{\"name\":\"Confidential\"}],\"events\":[{\"title\":\"Doctor Visit\"}]}"
        val enc = EncryptedBackupCodec.encrypt(secretJson, passphrase, Namespaces.CALENDAR, profile)

        assertTrue(EncryptedBackupCodec.isEncryptedBackup(enc))
        assertFalse(enc.contains("Confidential"))
        assertFalse(enc.contains("Doctor Visit"))
        assertFalse(enc.contains(String(passphrase)))

        val restored = EncryptedBackupCodec.decrypt(enc, passphrase, Namespaces.CALENDAR)
        assertEquals(secretJson, restored)

        assertThrows(CryptoException.WrongPassphrase::class.java) {
            EncryptedBackupCodec.decrypt(enc, "wrong-backup-pass".toCharArray(), Namespaces.CALENDAR)
        }
        assertThrows(CryptoException.MalformedEnvelope::class.java) {
            EncryptedBackupCodec.decrypt(enc, passphrase, Namespaces.NOTES)
        }
        val tampered = enc.replaceFirst("\"payloadB64\":\"", "\"payloadB64\":\"AA")
        assertThrows(CryptoException::class.java) {
            EncryptedBackupCodec.decrypt(tampered, passphrase, Namespaces.CALENDAR)
        }
    }

    @Test
    fun `destroyed vault rejects further cryptographic operations and subkeys isolate namespaces`() {
        val vault = VaultCrypto.create(Namespaces.CALENDAR, passphrase, profile)
        vault.destroy()
        assertThrows(IllegalStateException::class.java) {
            vault.seal("hello".toByteArray(), CryptoPurpose.BATCH, "batches/b1.enc")
        }
        assertThrows(IllegalStateException::class.java) {
            vault.exportDekCopy()
        }

        val master = KeyDerivation.randomBytes(32)
        val calKey = KeyDerivation.subkey(master, "v1", CryptoPurpose.INDEX.id, Namespaces.CALENDAR)
        val notesKey = KeyDerivation.subkey(master, "v1", CryptoPurpose.INDEX.id, Namespaces.NOTES)
        assertFalse(calKey.contentEquals(notesKey))

        assertTrue(EncryptedBackupCodec.isEncryptedBackup("{\n  \"magic\": \"FCB1\",\n  \"formatVersion\": 1\n}"))
        assertFalse(EncryptedBackupCodec.isEncryptedBackup("{\"events\":[{\"title\":\"\\\"magic\\\":\\\"FCB1\\\"\"}]}"))
    }
}

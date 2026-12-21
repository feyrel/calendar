package org.feyrel.calendar

import org.feyrel.calendar.crypto.EncryptedBackupCodec
import org.feyrel.calendar.crypto.EncryptedBackupFile
import org.feyrel.calendar.crypto.KeyDerivation
import org.feyrel.calendar.model.BackupCodec
import org.feyrel.calendar.ui.readBackupStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupStreamTest {
    @Test
    fun acceptsEncryptedBackupLargerThanPlaintextLimit() {
        val passphrase = "test only".toCharArray()
        val payload = "a".repeat(12 * 1024 * 1024)
        val file = EncryptedBackupCodec.encrypt(payload, passphrase, profile = KeyDerivation.TEST_PROFILE)
        assertTrue(file.length > BackupCodec.MAX_BACKUP_BYTES)
        val content = readBackupStream(file.byteInputStream(), "Too large")
        assertTrue(EncryptedBackupCodec.isEncryptedBackup(content))
        assertEquals(payload, EncryptedBackupCodec.decrypt(content, passphrase))
    }

    @Test
    fun rejectsFilesBeyondTheEnvelopeLimit() {
        val stream = ByteArray(EncryptedBackupFile.MAX_BACKUP_FILE_CHARS + 1).inputStream()
        val error = assertThrows(IllegalArgumentException::class.java) {
            readBackupStream(stream, "Too large")
        }
        assertEquals("Too large", error.message)
    }
}

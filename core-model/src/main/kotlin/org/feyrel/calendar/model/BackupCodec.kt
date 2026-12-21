package org.feyrel.calendar.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class LocalBackupBundle(
    val formatVersion: Int = CURRENT_VERSION,
    val appNamespace: String = "feyrel-calendar",
    val exportedAtUtc: Long,
    val calendars: List<CalendarAccount>,
    val events: List<CalendarEvent>,
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

object BackupCodec {
    const val MAX_BACKUP_BYTES = 16 * 1024 * 1024 // 16 MiB

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = false
        encodeDefaults = true
    }

    fun encode(bundle: LocalBackupBundle): String = json.encodeToString(bundle)

    fun decode(content: String): LocalBackupBundle {
        val byteLen = content.toByteArray(Charsets.UTF_8).size
        require(byteLen <= MAX_BACKUP_BYTES) { "Backup file exceeds maximum size limit (${MAX_BACKUP_BYTES / (1024 * 1024)} MiB)" }
        val bundle = json.decodeFromString<LocalBackupBundle>(content)
        require(bundle.appNamespace == "feyrel-calendar") { "Unsupported backup namespace: ${bundle.appNamespace}" }
        require(bundle.formatVersion == LocalBackupBundle.CURRENT_VERSION) {
            "Unsupported backup format version: ${bundle.formatVersion}"
        }
        return bundle
    }
}

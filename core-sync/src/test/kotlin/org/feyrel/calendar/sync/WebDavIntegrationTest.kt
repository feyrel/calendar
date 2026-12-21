package org.feyrel.calendar.sync

import kotlinx.coroutines.test.runTest
import org.feyrel.calendar.crypto.CryptoException
import org.feyrel.calendar.crypto.KeyDerivation
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

/**
 * End-to-end integration test against the containerized Apache WebDAV server (docker-compose service `webdav-test`).
 * Runs automatically when WEBDAV_TEST_URL is set and reachable (as configured in docker-compose.yml).
 */
class WebDavIntegrationTest {

    private fun testProvider(namespacePath: String, passwordOverride: String? = null): WebDavStorageProvider? {
        val url = System.getenv("WEBDAV_TEST_URL")?.takeIf { it.isNotBlank() } ?: return null
        val user = System.getenv("WEBDAV_TEST_USER") ?: "testuser"
        val pass = passwordOverride ?: System.getenv("WEBDAV_TEST_PASS") ?: "testpass"
        return WebDavStorageProvider(
            WebDavConfig(
                baseUrl = url,
                username = user,
                password = pass,
                remoteNamespacePath = namespacePath,
                allowInsecureHttpForTests = true, // Isolated test-only flag; never enabled in release
            )
        )
    }

    @Test
    fun `two clients sync encrypted data via real containerized WebDAV server with strong ETags`() = runTest {
        val runNs = "it-${UUID.randomUUID().toString().take(8)}"
        val provider = testProvider(runNs)
        assumeTrue("Skipping WebDAV integration test (WEBDAV_TEST_URL not configured)", provider != null)
        val dav = provider!!

        // Verify capability probe detects strong ETag + If-Match on Apache mod_dav
        val caps = try {
            dav.probeCapabilities()
        } catch (e: SyncException.NetworkFailure) {
            assumeTrue("Skipping WebDAV integration test (webdav-test container not running): ${e.message}", false)
            return@runTest
        }
        assertTrue("WebDAV server must be reachable", caps.reachable)
        assertTrue("Expected strong ETag support: ${caps.details}", caps.supportsStrongEtag)
        assertTrue("Expected conditional If-Match support: ${caps.details}", caps.supportsConditionalPut)

        val engine = EncryptedSyncEngine()
        val pass = "integration-test-passphrase".toCharArray()
        val profile = KeyDerivation.TEST_PROFILE

        val storeA = InMemoryLocalStore("phone-A")
        val storeB = InMemoryLocalStore("tablet-B")

        val initA = engine.initializeOrJoinVault(dav, pass, profile)
        assertTrue(initA.createdNewVault)

        storeA.putLocalCalendar(CalendarAccount("cal-personal", "Personal Secret", 0xFF7AA2F7, isDefault = true))
        storeA.putLocalEvent(
            CalendarEvent(
                id = "evt-dav-1",
                calendarId = "cal-personal",
                title = "Cardiologist Appointment",
                description = "Bring ECG results",
                location = "Heart Clinic Floor 4",
                allDay = false,
                startEpochMillis = 1_796_210_000_000L,
                endEpochMillis = 1_796_213_600_000L,
                startDateIso = "2026-12-02",
                endDateIso = "2026-12-02",
                startLocalTimeIso = "16:00",
                durationMinutes = 60,
                zoneId = "Europe/Berlin",
            )
        )

        val resA1 = engine.sync(dav, initA.vault, storeA, "phone-A", SyncLocalState())
        assertEquals(1, resA1.pushedCalendars)
        assertEquals(1, resA1.pushedEvents)

        // Inspect EVERY file stored on the real WebDAV server — assert opaque filenames & zero readable plaintext!
        val rootFiles = dav.listFiles("")
        val batchFiles = dav.listFiles(EncryptedSyncEngine.BATCHES_DIR)
        assertTrue("Expected vault.json and index.enc on WebDAV", rootFiles.any { it.endsWith("vault.json") })
        assertTrue("Expected encrypted batch on WebDAV", batchFiles.isNotEmpty())
        for (remotePath in rootFiles + batchFiles) {
            assertFalse("Device ID leaked in WebDAV path $remotePath", remotePath.contains("phone-A") || remotePath.contains("phoneA"))
            val raw = dav.get(remotePath)!!.bytes.toString(Charsets.ISO_8859_1)
            assertFalse("Leaked event title in $remotePath", raw.contains("Cardiologist"))
            assertFalse("Leaked description in $remotePath", raw.contains("ECG"))
            assertFalse("Leaked location in $remotePath", raw.contains("Heart Clinic"))
            assertFalse("Leaked calendar name in $remotePath", raw.contains("Personal Secret"))
        }

        // Wrong WebDAV HTTP password must fail with AuthenticationFailed
        val badAuthDav = testProvider(runNs, passwordOverride = "wrong-http-pass")!!
        try {
            badAuthDav.get(EncryptedSyncEngine.VAULT_FILE)
            fail("Expected AuthenticationFailed for wrong WebDAV password")
        } catch (_: SyncException.AuthenticationFailed) {
            // expected
        }

        // Wrong vault encryption passphrase must fail with WrongPassphrase
        try {
            engine.initializeOrJoinVault(dav, "wrong-vault-pass".toCharArray(), profile)
            fail("Expected WrongPassphrase")
        } catch (_: CryptoException.WrongPassphrase) {
            // expected
        }

        // Tablet B joins and receives decrypted event
        val initB = engine.initializeOrJoinVault(dav, pass, profile)
        assertFalse(initB.createdNewVault)
        val resB1 = engine.sync(dav, initB.vault, storeB, "tablet-B", SyncLocalState())
        assertEquals(1, resB1.pulledCalendars)
        assertEquals(1, resB1.pulledEvents)
        assertEquals("Cardiologist Appointment", storeB.events["evt-dav-1"]?.title)

        // Offline edits to DIFFERENT events merge cleanly with zero conflicts
        storeA.putLocalEvent(
            CalendarEvent(
                id = "evt-only-A",
                calendarId = "cal-personal",
                title = "Dentist Followup",
                allDay = false,
                startEpochMillis = 1_796_300_000_000L,
                endEpochMillis = 1_796_303_600_000L,
                startDateIso = "2026-12-03",
                endDateIso = "2026-12-03",
                startLocalTimeIso = "10:00",
                durationMinutes = 60,
                zoneId = "Europe/Berlin",
            )
        )
        storeB.putLocalEvent(
            CalendarEvent(
                id = "evt-only-B",
                calendarId = "cal-personal",
                title = "Pharmacy Pickup",
                allDay = false,
                startEpochMillis = 1_796_310_000_000L,
                endEpochMillis = 1_796_313_600_000L,
                startDateIso = "2026-12-03",
                endDateIso = "2026-12-03",
                startLocalTimeIso = "13:00",
                durationMinutes = 60,
                zoneId = "Europe/Berlin",
            )
        )
        val resADiff = engine.sync(dav, initA.vault, storeA, "phone-A", resA1.newState)
        val resBDiff = engine.sync(dav, initB.vault, storeB, "tablet-B", resB1.newState)
        assertEquals(0, resBDiff.conflictsDetected)
        assertEquals("Dentist Followup", storeB.events["evt-only-A"]?.title)
        val resACatchup = engine.sync(dav, initA.vault, storeA, "phone-A", resADiff.newState)
        assertEquals("Pharmacy Pickup", storeA.events["evt-only-B"]?.title)
        // Repeated no-op sync pushes/pulls zero entities
        val resANoop = engine.sync(dav, initA.vault, storeA, "phone-A", resACatchup.newState)
        assertEquals(0, resANoop.pushedEvents)
        assertEquals(0, resANoop.pulledEvents)

        // Fresh install (Device C) recovers full encrypted state from real WebDAV
        val storeC = InMemoryLocalStore("fresh-C")
        val initC = engine.initializeOrJoinVault(dav, pass, profile)
        assertFalse(initC.createdNewVault)
        val resC = engine.sync(dav, initC.vault, storeC, "fresh-C", SyncLocalState())
        assertEquals(3, resC.pulledEvents)
        assertEquals("Dentist Followup", storeC.events["evt-only-A"]?.title)
        assertEquals("Pharmacy Pickup", storeC.events["evt-only-B"]?.title)

        // Concurrent edits on SAME event -> B detects conflict and preserves both versions
        storeA.putLocalEvent(storeA.events["evt-dav-1"]!!.copy(title = "Cardiologist @ 16:30"))
        storeB.putLocalEvent(storeB.events["evt-dav-1"]!!.copy(title = "Cardiologist @ 17:00"))
        val resA2 = engine.sync(dav, initA.vault, storeA, "phone-A", resANoop.newState)
        assertEquals(1, resA2.pushedEvents)

        val resB2 = engine.sync(dav, initB.vault, storeB, "tablet-B", resBDiff.newState)
        assertEquals(1, resB2.conflictsDetected)
        assertEquals("Cardiologist @ 17:00", storeB.events["evt-dav-1"]?.title)
        assertTrue(storeB.conflicts.single().remotePayloadJson.contains("Cardiologist @ 16:30"))

        // Tampering with index.enc on real WebDAV server causes safe AuthenticationFailed
        val validIndex = dav.get(EncryptedSyncEngine.INDEX_FILE)!!
        val tampered = validIndex.bytes.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0x5A).toByte() }
        assertTrue(dav.putIfMatch(EncryptedSyncEngine.INDEX_FILE, tampered, validIndex.etag!!) is PutResult.Success)
        try {
            engine.sync(dav, initA.vault, storeA, "phone-A", resA2.newState)
            fail("Expected AuthenticationFailed on tampered WebDAV index.enc")
        } catch (_: CryptoException.AuthenticationFailed) {
            // expected
        }
    }
}

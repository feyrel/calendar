package org.feyrel.calendar.sync

import kotlinx.coroutines.test.runTest
import org.feyrel.calendar.crypto.CryptoException
import org.feyrel.calendar.crypto.KeyDerivation
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.SyncConflict
import org.feyrel.calendar.model.VectorClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class InMemoryLocalStore(private val deviceId: String) : LocalSyncStore {
    val calendars = linkedMapOf<String, CalendarAccount>()
    val events = linkedMapOf<String, CalendarEvent>()
    val dirtyCalendarIds = linkedSetOf<String>()
    val dirtyEventIds = linkedSetOf<String>()
    val conflicts = mutableListOf<SyncConflict>()

    fun putLocalCalendar(cal: CalendarAccount) {
        val prev = calendars[cal.id]
        val next = cal.copy(vectorClock = VectorClock.increment(prev?.vectorClock ?: cal.vectorClock, deviceId))
        calendars[cal.id] = next
        dirtyCalendarIds += cal.id
    }

    fun putLocalEvent(evt: CalendarEvent) {
        val prev = events[evt.id]
        val next = evt.copy(vectorClock = VectorClock.increment(prev?.vectorClock ?: evt.vectorClock, deviceId))
        events[evt.id] = next
        dirtyEventIds += evt.id
    }

    fun deleteLocalEvent(eventId: String) {
        val prev = events[eventId] ?: return
        events[eventId] = prev.copy(
            deleted = true,
            deletedAtUtc = System.currentTimeMillis(),
            vectorClock = VectorClock.increment(prev.vectorClock, deviceId),
        )
        dirtyEventIds += eventId
    }

    override suspend fun getAllCalendars(): List<CalendarAccount> = calendars.values.toList()
    override suspend fun getAllEvents(): List<CalendarEvent> = events.values.toList()
    override suspend fun getCalendarsByIds(ids: List<String>): List<CalendarAccount> = ids.mapNotNull(calendars::get)
    override suspend fun getDirtyCalendars(): List<CalendarAccount> = dirtyCalendarIds.mapNotNull { calendars[it] }
    override suspend fun getEventsByIds(ids: List<String>): List<CalendarEvent> = ids.mapNotNull(events::get)
    override suspend fun getDirtyEvents(): List<CalendarEvent> = dirtyEventIds.mapNotNull { events[it] }

    override suspend fun applyRemoteCalendar(calendar: CalendarAccount) {
        calendars[calendar.id] = calendar
        dirtyCalendarIds.remove(calendar.id)
    }

    override suspend fun applyRemoteEvent(event: CalendarEvent) {
        events[event.id] = event
        dirtyEventIds.remove(event.id)
    }

    override suspend fun markSyncedClean(calendars: List<CalendarAccount>, events: List<CalendarEvent>) {
        calendars.filter { this.calendars[it.id]?.vectorClock == it.vectorClock }.forEach { dirtyCalendarIds.remove(it.id) }
        events.filter { this.events[it.id]?.vectorClock == it.vectorClock }.forEach { dirtyEventIds.remove(it.id) }
    }

    override suspend fun applyMergedCalendar(calendar: CalendarAccount) {
        calendars[calendar.id] = calendar
        dirtyCalendarIds += calendar.id
    }

    override suspend fun applyMergedEvent(event: CalendarEvent) {
        events[event.id] = event
        dirtyEventIds += event.id
    }

    override suspend fun hasUnresolvedConflicts(): Boolean = conflicts.any { !it.resolved }

    override suspend fun recordConflict(conflict: SyncConflict) {
        if (conflicts.none { it.id == conflict.id }) conflicts += conflict
    }
}

class SyncEngineTest {

    @Test
    fun `returning device recovers compacted edits even with a newer active batch`() = runTest {
        val provider = InMemoryStorageProvider()
        val engine = EncryptedSyncEngine(compactionBatchThreshold = 2)
        val vault = engine.initializeOrJoinVault(provider, pass, profile).vault
        val writer = InMemoryLocalStore("writer")
        val reader = InMemoryLocalStore("reader")
        writer.putLocalEvent(sampleEvent("one", "First"))
        val first = engine.sync(provider, vault, writer, "writer", SyncLocalState()).newState
        val observed = engine.sync(provider, vault, reader, "reader", SyncLocalState()).newState
        writer.putLocalEvent(sampleEvent("two", "Compacted"))
        val compacted = engine.sync(provider, vault, writer, "writer", first)
        assertTrue(compacted.compactedSnapshot)
        writer.putLocalEvent(sampleEvent("three", "After snapshot"))
        engine.sync(provider, vault, writer, "writer", compacted.newState)
        engine.sync(provider, vault, reader, "reader", observed)
        assertEquals(writer.events, reader.events)
    }

    private val profile = KeyDerivation.TEST_PROFILE
    private val pass = "ultra-secret-sync-passphrase".toCharArray()

    private fun sampleEvent(id: String, title: String, calId: String = "cal-1") = CalendarEvent(
        id = id,
        calendarId = calId,
        title = title,
        description = "Confidential note for $title",
        location = "Private Room 42",
        allDay = false,
        startEpochMillis = 1_796_200_000_000L,
        endEpochMillis = 1_796_203_600_000L,
        startDateIso = "2026-12-02",
        endDateIso = "2026-12-02",
        startLocalTimeIso = "15:00",
        durationMinutes = 60,
        zoneId = "Europe/Berlin",
    )

    @Test
    fun `two clients sync encrypted events deletions and verify zero plaintext on remote`() = runTest {
        val provider = InMemoryStorageProvider(strongEtags = true)
        val engine = EncryptedSyncEngine()

        val storeA = InMemoryLocalStore("dev-A")
        val storeB = InMemoryLocalStore("dev-B")

        val initA = engine.initializeOrJoinVault(provider, pass, profile)
        assertTrue(initA.createdNewVault)

        storeA.putLocalCalendar(CalendarAccount("cal-1", "Secret Medical", 0xFF7AA2F7, isDefault = true))
        storeA.putLocalEvent(sampleEvent("evt-1", "Oncology Followup"))

        val resA1 = engine.sync(provider, initA.vault, storeA, "dev-A", SyncLocalState())
        assertEquals(1, resA1.pushedCalendars)
        assertEquals(1, resA1.pushedEvents)

        // Verify ZERO readable calendar payload AND opaque filenames (no device IDs) on remote
        for ((path, bytes) in provider.rawFilesSnapshot()) {
            assertFalse("Device ID leaked in remote path $path", path.contains("dev-A") || path.contains("devA"))
            val text = bytes.toString(Charsets.ISO_8859_1)
            assertFalse("Plaintext title leaked in $path", text.contains("Oncology"))
            assertFalse("Plaintext calendar leaked in $path", text.contains("Secret Medical"))
            assertFalse("Plaintext location leaked in $path", text.contains("Private Room 42"))
        }

        // Device B joins with same passphrase
        val initB = engine.initializeOrJoinVault(provider, pass, profile)
        assertFalse(initB.createdNewVault)
        val resB1 = engine.sync(provider, initB.vault, storeB, "dev-B", SyncLocalState())
        assertEquals(1, resB1.pulledCalendars)
        assertEquals(1, resB1.pulledEvents)
        assertEquals("Oncology Followup", storeB.events["evt-1"]?.title)

        // Device B deletes the event; Device A receives tombstone
        storeB.deleteLocalEvent("evt-1")
        val resB2 = engine.sync(provider, initB.vault, storeB, "dev-B", resB1.newState)
        assertEquals(1, resB2.pushedEvents)

        val resA2 = engine.sync(provider, initA.vault, storeA, "dev-A", resA1.newState)
        assertEquals(1, resA2.pulledEvents)
        assertTrue(storeA.events["evt-1"]?.deleted == true)
    }

    @Test
    fun `concurrent edits and edit vs delete preserve conflicts without silent data loss`() = runTest {
        val provider = InMemoryStorageProvider()
        val engine = EncryptedSyncEngine()
        val storeA = InMemoryLocalStore("dev-A")
        val storeB = InMemoryLocalStore("dev-B")

        val vA = engine.initializeOrJoinVault(provider, pass, profile).vault
        storeA.putLocalEvent(sampleEvent("evt-shared", "Original Meeting"))
        val sA1 = engine.sync(provider, vA, storeA, "dev-A", SyncLocalState()).newState

        val vB = engine.initializeOrJoinVault(provider, pass, profile).vault
        val sB1 = engine.sync(provider, vB, storeB, "dev-B", SyncLocalState()).newState
        assertEquals("Original Meeting", storeB.events["evt-shared"]?.title)

        // Both edit offline concurrently
        storeA.putLocalEvent(storeA.events["evt-shared"]!!.copy(title = "Meeting Room A"))
        storeB.putLocalEvent(storeB.events["evt-shared"]!!.copy(title = "Meeting Room B"))

        // A pushes first, then B syncs -> B detects conflict and preserves local without silent overwrite
        engine.sync(provider, vA, storeA, "dev-A", sA1)
        val outB = engine.sync(provider, vB, storeB, "dev-B", sB1)
        assertEquals(1, outB.conflictsDetected)
        assertEquals(1, storeB.conflicts.size)
        assertEquals("Meeting Room B", storeB.events["evt-shared"]?.title)
        assertTrue(storeB.conflicts.single().remotePayloadJson.contains("Meeting Room A"))
    }

    @Test
    fun `wrong passphrase tampered payload weak etag and rollback all fail safely`() = runTest {
        val provider = InMemoryStorageProvider()
        val engine = EncryptedSyncEngine()
        val storeA = InMemoryLocalStore("dev-A")
        val vA = engine.initializeOrJoinVault(provider, pass, profile).vault
        storeA.putLocalEvent(sampleEvent("evt-1", "Private"))
        val state1 = engine.sync(provider, vA, storeA, "dev-A", SyncLocalState()).newState

        // Wrong passphrase on second device
        try {
            engine.initializeOrJoinVault(provider, "wrong-password".toCharArray(), profile)
            fail("Expected WrongPassphrase")
        } catch (_: CryptoException.WrongPassphrase) {
            // expected
        }

        // Tampered index.enc on server
        val origIndex = provider.get(EncryptedSyncEngine.INDEX_FILE)!!.bytes
        val tampered = origIndex.copyOf().also { it[it.size - 2] = (it[it.size - 2].toInt() xor 0xFF).toByte() }
        provider.overwriteRawForTamperTest(EncryptedSyncEngine.INDEX_FILE, tampered)
        try {
            engine.sync(provider, vA, storeA, "dev-A", state1)
            fail("Expected AuthenticationFailed")
        } catch (_: CryptoException.AuthenticationFailed) {
            // expected
        }

        // Restore valid index, advance epoch, then simulate malicious rollback to older epoch
        provider.overwriteRawForTamperTest(EncryptedSyncEngine.INDEX_FILE, origIndex)
        storeA.putLocalEvent(storeA.events["evt-1"]!!.copy(title = "Updated"))
        val state2 = engine.sync(provider, vA, storeA, "dev-A", state1).newState
        assertTrue(state2.maxEpoch > state1.maxEpoch)

        provider.overwriteRawForTamperTest(EncryptedSyncEngine.INDEX_FILE, origIndex)
        try {
            engine.sync(provider, vA, storeA, "dev-A", state2)
            fail("Expected RollbackDetected")
        } catch (_: SyncException.RollbackDetected) {
            // expected
        }

        // Weak ETag provider refused when requireStrongEtag = true
        val weakProvider = InMemoryStorageProvider(strongEtags = false)
        val vWeak = engine.initializeOrJoinVault(weakProvider, pass, profile).vault
        try {
            engine.sync(weakProvider, vWeak, InMemoryLocalStore("dev-W"), "dev-W", SyncLocalState(), requireStrongEtag = true)
            fail("Expected WeakEtagUnsupported")
        } catch (_: SyncException.WeakEtagUnsupported) {
            // expected
        }
    }

    @Test
    fun `interrupted network write leaves dirty items intact and succeeds cleanly on retry`() = runTest {
        val provider = InMemoryStorageProvider()
        val engine = EncryptedSyncEngine()
        val storeA = InMemoryLocalStore("dev-A")
        val vA = engine.initializeOrJoinVault(provider, pass, profile).vault

        storeA.putLocalEvent(sampleEvent("evt-retry", "Retry Test"))
        provider.injectWriteFailures(1)

        try {
            engine.sync(provider, vA, storeA, "dev-A", SyncLocalState())
            fail("Expected NetworkFailure")
        } catch (_: SyncException.NetworkFailure) {
            // dirty item must remain dirty!
            assertEquals(1, storeA.getDirtyEvents().size)
        }

        // Retry succeeds cleanly without duplicating or losing data
        val ok = engine.sync(provider, vA, storeA, "dev-A", SyncLocalState())
        assertEquals(1, ok.pushedEvents)
        assertEquals(0, storeA.getDirtyEvents().size)
    }

    @Test
    fun `webdav blocks plaintext http unless explicitly allowed for tests`() {
        try {
            WebDavStorageProvider(
                WebDavConfig(
                    baseUrl = "http://example.com/dav",
                    username = "u",
                    password = "p",
                    allowInsecureHttpForTests = false,
                )
            )
            fail("Expected InsecureTransport")
        } catch (_: SyncException.InsecureTransport) {
            // expected
        }
    }

    @Test
    fun `encryption failure aborts upload without writing plaintext or partial batch to remote`() = runTest {
        val provider = InMemoryStorageProvider()
        val engine = EncryptedSyncEngine()
        val store = InMemoryLocalStore("dev-A")
        val init = engine.initializeOrJoinVault(provider, pass, profile)
        val beforeFiles = provider.rawFilesSnapshot().keys.toSet()

        // Create an event whose serialized payload exceeds EnvelopeCodec.MAX_PLAINTEXT_BYTES (16 MiB)
        // or test with destroyed/oversized input: easiest deterministic crypto failure is payload > 16 MiB
        val hugeDescription = "X".repeat(17 * 1024 * 1024)
        store.putLocalEvent(sampleEvent("evt-huge", "Oversized").copy(description = hugeDescription))

        try {
            engine.sync(provider, init.vault, store, "dev-A", SyncLocalState())
            fail("Expected PayloadTooLarge")
        } catch (_: CryptoException.PayloadTooLarge) {
            // Remote storage must not receive any new batch file
            assertEquals(beforeFiles, provider.rawFilesSnapshot().keys)
            assertEquals(1, store.getDirtyEvents().size)
        }
    }

    @Test
    fun `edit vs delete conflict preserves both versions and compaction recovers cleanly on fresh device`() = runTest {
        val provider = InMemoryStorageProvider()
        val engine = EncryptedSyncEngine(compactionBatchThreshold = 2)
        val storeA = InMemoryLocalStore("dev-A")
        val storeB = InMemoryLocalStore("dev-B")

        val vA = engine.initializeOrJoinVault(provider, pass, profile).vault
        storeA.putLocalCalendar(CalendarAccount("cal-1", "General", 0xFF7AA2F7, isDefault = true))
        storeA.putLocalEvent(sampleEvent("evt-1", "Original"))
        val sA1 = engine.sync(provider, vA, storeA, "dev-A", SyncLocalState()).newState

        val vB = engine.initializeOrJoinVault(provider, pass, profile).vault
        val sB1 = engine.sync(provider, vB, storeB, "dev-B", SyncLocalState()).newState

        // A edits evt-1 while B deletes evt-1 offline
        storeA.putLocalEvent(storeA.events["evt-1"]!!.copy(title = "Edited Offline"))
        storeB.deleteLocalEvent("evt-1")

        // A syncs (2nd batch -> triggers snapshot compaction!)
        val resA2 = engine.sync(provider, vA, storeA, "dev-A", sA1)
        assertTrue(resA2.compactedSnapshot)

        // B syncs -> detects edit-vs-delete conflict without silently dropping A's edit
        val resB2 = engine.sync(provider, vB, storeB, "dev-B", sB1)
        assertEquals(1, resB2.conflictsDetected)
        assertTrue(storeB.conflicts.single().summary.contains("deleted locally"))

        // Fresh install (Device C) joins after compaction and recovers full snapshot
        val storeC = InMemoryLocalStore("dev-C")
        val vC = engine.initializeOrJoinVault(provider, pass, profile).vault
        val resC = engine.sync(provider, vC, storeC, "dev-C", SyncLocalState())
        assertEquals(1, resC.pulledCalendars)
        assertTrue(storeC.events.containsKey("evt-1"))
    }

    @Test
    fun `calendar default duration syncs and detects conflicting concurrent changes`() = runTest {
        val provider = InMemoryStorageProvider()
        val engine = EncryptedSyncEngine()
        val storeA = InMemoryLocalStore("dev-A")
        val storeB = InMemoryLocalStore("dev-B")

        val vA = engine.initializeOrJoinVault(provider, pass, profile).vault
        storeA.putLocalCalendar(
            CalendarAccount("cal-1", "Work", 0xFF7AA2F7, isDefault = true, defaultDurationMinutes = 30)
        )
        val sA1 = engine.sync(provider, vA, storeA, "dev-A", SyncLocalState()).newState

        val vB = engine.initializeOrJoinVault(provider, pass, profile).vault
        val sB1 = engine.sync(provider, vB, storeB, "dev-B", SyncLocalState()).newState
        assertEquals(30, storeB.calendars["cal-1"]?.defaultDurationMinutes)

        // Concurrent conflicting changes to defaultDurationMinutes
        storeA.putLocalCalendar(storeA.calendars["cal-1"]!!.copy(defaultDurationMinutes = 45))
        storeB.putLocalCalendar(storeB.calendars["cal-1"]!!.copy(defaultDurationMinutes = 90))

        engine.sync(provider, vA, storeA, "dev-A", sA1)
        val resB2 = engine.sync(provider, vB, storeB, "dev-B", sB1)
        assertEquals(1, resB2.conflictsDetected)
        assertEquals("CALENDAR", storeB.conflicts.single().entityType)
    }

    @Test
    fun `semantically equal concurrent calendars converge without false conflict on next peer edit`() = runTest {
        val provider = InMemoryStorageProvider()
        val engine = EncryptedSyncEngine()
        val storeA = InMemoryLocalStore("dev-A")
        val storeB = InMemoryLocalStore("dev-B")

        val vA = engine.initializeOrJoinVault(provider, pass, profile).vault
        storeA.putLocalCalendar(CalendarAccount("cal-default-general", "Personal", 0xFF9CA3AF, isDefault = true))
        val sA1 = engine.sync(provider, vA, storeA, "dev-A", SyncLocalState()).newState

        val vB = engine.initializeOrJoinVault(provider, pass, profile).vault
        // Device B independently seeded the exact same default calendar before joining
        storeB.putLocalCalendar(CalendarAccount("cal-default-general", "Personal", 0xFF9CA3AF, isDefault = true))
        val sB1 = engine.sync(provider, vB, storeB, "dev-B", SyncLocalState()).newState
        assertTrue(storeB.conflicts.isEmpty())

        // A pulls B's merged clock, then edits the calendar -> B should pull cleanly without conflict
        val sA2 = engine.sync(provider, vA, storeA, "dev-A", sA1).newState
        storeA.putLocalCalendar(storeA.calendars["cal-default-general"]!!.copy(name = "Main"))
        engine.sync(provider, vA, storeA, "dev-A", sA2)

        val resB2 = engine.sync(provider, vB, storeB, "dev-B", sB1)
        assertEquals(0, resB2.conflictsDetected)
        assertEquals("Main", storeB.calendars["cal-default-general"]?.name)
    }

    @Test
    fun `compaction is skipped when unresolved conflicts exist`() = runTest {
        val provider = InMemoryStorageProvider()
        val engine = EncryptedSyncEngine(compactionBatchThreshold = 2)
        val storeA = InMemoryLocalStore("dev-A")
        val storeB = InMemoryLocalStore("dev-B")

        val vA = engine.initializeOrJoinVault(provider, pass, profile).vault
        storeA.putLocalCalendar(CalendarAccount("cal-1", "General", 0xFF7AA2F7, isDefault = true))
        storeA.putLocalEvent(sampleEvent("evt-1", "Original"))
        val sA1 = engine.sync(provider, vA, storeA, "dev-A", SyncLocalState()).newState

        val vB = engine.initializeOrJoinVault(provider, pass, profile).vault
        val sB1 = engine.sync(provider, vB, storeB, "dev-B", SyncLocalState()).newState

        storeA.putLocalEvent(storeA.events["evt-1"]!!.copy(title = "Version A"))
        storeB.putLocalEvent(storeB.events["evt-1"]!!.copy(title = "Version B"))

        // A pushes batch #2 (threshold=2 -> compacts with no conflicts)
        engine.sync(provider, vA, storeA, "dev-A", sA1)

        // B syncs with threshold=1: hits conflict and must NOT compact away remote versions
        val engineLowThreshold = EncryptedSyncEngine(compactionBatchThreshold = 1)
        val resB2 = engineLowThreshold.sync(provider, vB, storeB, "dev-B", sB1)
        assertEquals(1, resB2.conflictsDetected)
        assertFalse(resB2.compactedSnapshot)
    }

    @Test
    fun oversizedSnapshotAndDeltaRemainReadableOnFreshDevice() = runTest {
        val provider = InMemoryStorageProvider(strongEtags = true)
        val engine = EncryptedSyncEngine(compactionBatchThreshold = 2)
        val store = InMemoryLocalStore("A")
        val vault = engine.initializeOrJoinVault(provider, pass, profile).vault
        try {
            val text = "a".repeat(900_000)
            repeat(19) { store.putLocalEvent(sampleEvent("e$it", "Item").copy(description = text)) }
            val first = engine.sync(provider, vault, store, "A", SyncLocalState())
            assertEquals(2L, first.newState.localBatchSeq)
            store.putLocalEvent(sampleEvent("extra", "Extra"))
            val compacting = EncryptedSyncEngine(compactionBatchThreshold = 3)
            val second = compacting.sync(provider, vault, store, "A", first.newState)
            assertFalse(second.compactedSnapshot)
            assertEquals(3L, second.newState.localBatchSeq)
            assertTrue(store.dirtyEventIds.isEmpty())
            val peer = InMemoryLocalStore("B")
            engine.sync(provider, vault, peer, "B", SyncLocalState())
            assertEquals(store.events, peer.events)
        } finally {
            vault.destroy()
        }
    }
}

package org.feyrel.calendar.sync

import java.io.ByteArrayOutputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.encodeToString
import org.feyrel.calendar.crypto.CryptoException
import org.feyrel.calendar.crypto.EnvelopeCodec
import kotlinx.serialization.json.Json
import org.feyrel.calendar.crypto.CryptoPurpose
import org.feyrel.calendar.crypto.KeyDerivation
import org.feyrel.calendar.crypto.Namespaces
import org.feyrel.calendar.crypto.VaultCrypto
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.ClockRelation
import org.feyrel.calendar.model.RecurrenceException
import org.feyrel.calendar.model.SyncConflict
import org.feyrel.calendar.model.VectorClock

/**
 * Event-level encrypted sync engine.
 *
 * Remote layout (all payloads encrypted except public KDF metadata in vault.json):
 *   vault.json             - Argon2id params + wrapped DEK + verifier (no calendar metadata)
 *   index.enc              - AES-256-GCM head index updated with If-Match / If-None-Match CAS
 *   batches/<batchId>.enc  - Immutable AES-256-GCM delta batches containing changed entities
 *   snapshots/<snapId>.enc - Compacted AES-256-GCM snapshot for fast join of new devices
 */
class EncryptedSyncEngine(
    private val namespace: String = Namespaces.CALENDAR,
    private val compactionBatchThreshold: Int = 25,
    private val maxCasRetries: Int = 5,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val json = Json {
        ignoreUnknownKeys = false
        encodeDefaults = true
    }

    // Stop serializing when a snapshot or batch cannot fit in one envelope.
    @OptIn(ExperimentalSerializationApi::class)
    private inline fun <reified T> encodeBounded(value: T): ByteArray? {
        val out = object : ByteArrayOutputStream() {
            override fun write(bytes: ByteArray, off: Int, len: Int) {
                if (len > EnvelopeCodec.MAX_PLAINTEXT_BYTES - size()) throw LimitReached()
                super.write(bytes, off, len)
            }

            override fun write(b: Int) {
                if (size() >= EnvelopeCodec.MAX_PLAINTEXT_BYTES) throw LimitReached()
                super.write(b)
            }
        }
        return try {
            json.encodeToStream(value, out)
            out.toByteArray()
        } catch (_: LimitReached) {
            null
        }
    }

    private class LimitReached : RuntimeException()

    data class VaultInitResult(
        val vault: VaultCrypto,
        val createdNewVault: Boolean,
    )

    /**
     * Initializes a brand-new encrypted remote vault or joins an existing one using the passphrase.
     * No plaintext fallback exists; malformed or wrong-passphrase vaults fail immediately.
     */
    suspend fun initializeOrJoinVault(
        provider: RemoteStorageProvider,
        passphrase: CharArray,
        profile: KeyDerivation.Argon2Profile = KeyDerivation.DEFAULT_PROFILE,
    ): VaultInitResult {
        provider.ensureCollection("")
        provider.ensureCollection(BATCHES_DIR)
        provider.ensureCollection(SNAPSHOTS_DIR)

        val existing = provider.get(VAULT_FILE)
        if (existing != null) {
            val descriptorJson = existing.bytes.toString(Charsets.UTF_8)
            val unlocked = VaultCrypto.unlock(descriptorJson, passphrase, namespace)
            return VaultInitResult(vault = unlocked, createdNewVault = false)
        }

        val fresh = VaultCrypto.create(namespace, passphrase, profile)
        val descriptorBytes = fresh.exportDescriptorJson().toByteArray(Charsets.UTF_8)
        return when (provider.putIfAbsent(VAULT_FILE, descriptorBytes)) {
            is PutResult.Success -> {
                // Seed empty index.enc if absent
                val emptyIndex = SyncIndex(epoch = 0L, updatedAtUtc = nowProvider())
                val encIndex = fresh.seal(
                    json.encodeToString(emptyIndex).toByteArray(Charsets.UTF_8),
                    CryptoPurpose.INDEX,
                    INDEX_FILE,
                )
                provider.putIfAbsent(INDEX_FILE, encIndex)
                VaultInitResult(vault = fresh, createdNewVault = true)
            }
            PutResult.PreconditionFailed -> {
                // Another device created vault.json concurrently; unlock it instead
                fresh.destroy()
                val raced = provider.get(VAULT_FILE)
                    ?: throw SyncException.ServerError("vault.json vanished after precondition failure")
                val unlocked = VaultCrypto.unlock(raced.bytes.toString(Charsets.UTF_8), passphrase, namespace)
                VaultInitResult(vault = unlocked, createdNewVault = false)
            }
        }
    }

    /**
     * Performs one full encrypted pull + merge + delta-push synchronization cycle.
     * Retries automatically on HTTP 412 CAS conflicts on index.enc.
     */
    suspend fun sync(
        provider: RemoteStorageProvider,
        vault: VaultCrypto,
        store: LocalSyncStore,
        deviceId: String,
        localState: SyncLocalState,
        requireStrongEtag: Boolean = true,
    ): SyncOutcome {
        provider.ensureCollection(BATCHES_DIR)
        provider.ensureCollection(SNAPSHOTS_DIR)

        var state = if (localState.vaultId.isBlank()) localState.copy(vaultId = vault.vaultId) else localState
        if (state.vaultId != vault.vaultId) {
            throw SyncException.RollbackDetected("Remote vault ID '${vault.vaultId}' does not match local vault '${state.vaultId}'")
        }

        var totalPulledCalendars = 0
        var totalPulledEvents = 0
        var totalConflicts = 0

        for (attempt in 1..maxCasRetries) {
            val remoteIndexObj = provider.get(INDEX_FILE)
            val remoteIndex: SyncIndex
            val remoteEtag: String?

            if (remoteIndexObj == null) {
                if (state.maxEpoch > 0L) {
                    throw SyncException.RollbackDetected(
                        "Remote index.enc is missing despite previously observing epoch ${state.maxEpoch}"
                    )
                }
                remoteIndex = SyncIndex(epoch = 0L, updatedAtUtc = nowProvider())
                remoteEtag = null
            } else {
                if (requireStrongEtag && !remoteIndexObj.isStrongEtag) {
                    throw SyncException.WeakEtagUnsupported(
                        "WebDAV server returned a weak or missing ETag for index.enc; refusing unsafe non-atomic write."
                    )
                }
                val plainBytes = vault.open(remoteIndexObj.bytes, CryptoPurpose.INDEX, INDEX_FILE)
                remoteIndex = json.decodeFromString<SyncIndex>(plainBytes.toString(Charsets.UTF_8))
                if (remoteIndex.formatVersion != SyncIndex.CURRENT_VERSION) {
                    throw SyncException.ServerError("Unsupported sync index version ${remoteIndex.formatVersion}")
                }
                remoteEtag = remoteIndexObj.etag
            }

            // Rollback / downgrade detection against locally trusted state
            if (remoteIndex.epoch < state.maxEpoch) {
                throw SyncException.RollbackDetected(
                    "Remote sync epoch regressed from ${state.maxEpoch} to ${remoteIndex.epoch}"
                )
            }
            for ((dev, seenSeq) in state.deviceHeads) {
                val remoteSeq = remoteIndex.deviceHeads[dev] ?: 0L
                if (remoteSeq < seenSeq) {
                    throw SyncException.RollbackDetected(
                        "Remote device head for '$dev' regressed from $seenSeq to $remoteSeq"
                    )
                }
            }

            // 1. Pull snapshot on first join OR whenever unseen remote device heads were compacted out of activeBatches
            val mergedDeviceHeads = state.deviceHeads.toMutableMap()
            val missingHistory = remoteIndex.deviceHeads.any { (dev, head) ->
                val seen = mergedDeviceHeads[dev] ?: 0L
                val available = remoteIndex.activeBatches.asSequence()
                    .filter { it.deviceId == dev && it.seq > seen && it.seq <= head }
                    .map { it.seq }.distinct().count()
                dev != deviceId && head - seen > available
            }
            if (missingHistory && remoteIndex.snapshotId.isNullOrBlank()) {
                throw SyncException.ServerError("Missing batches with no snapshot to recover them")
            }
            val needsSnapshot = !remoteIndex.snapshotId.isNullOrBlank() && (state.maxEpoch == 0L || missingHistory)
            if (needsSnapshot) {
                val snapPath = "$SNAPSHOTS_DIR/${remoteIndex.snapshotId}.enc"
                val snapObj = provider.get(snapPath)
                    ?: throw SyncException.ServerError("Referenced snapshot '$snapPath' is missing")
                val snapPlain = vault.open(snapObj.bytes, CryptoPurpose.SNAPSHOT, snapPath)
                val snapshot = json.decodeFromString<SyncSnapshot>(snapPlain.toString(Charsets.UTF_8))
                val stats = mergeIncoming(store, snapshot.calendars, snapshot.events)
                totalPulledCalendars += stats.pulledCalendars
                totalPulledEvents += stats.pulledEvents
                totalConflicts += stats.conflicts
            }

            // 2. Pull unseen remote delta batches
            for (ref in remoteIndex.activeBatches) {
                val alreadySeen = mergedDeviceHeads[ref.deviceId] ?: 0L
                if (ref.seq <= alreadySeen) continue
                val batchPath = "$BATCHES_DIR/${ref.batchId}.enc"
                val batchObj = provider.get(batchPath)
                    ?: throw SyncException.ServerError("Referenced batch '$batchPath' is missing")
                val batchPlain = vault.open(batchObj.bytes, CryptoPurpose.BATCH, batchPath)
                val batch = json.decodeFromString<SyncBatch>(batchPlain.toString(Charsets.UTF_8))
                if (batch.batchId != ref.batchId || batch.deviceId != ref.deviceId || batch.seq != ref.seq) {
                    throw SyncException.ServerError("Batch metadata mismatch inside '$batchPath'")
                }
                if (batch.deviceId != deviceId) {
                    val stats = mergeIncoming(store, batch.calendars, batch.events)
                    totalPulledCalendars += stats.pulledCalendars
                    totalPulledEvents += stats.pulledEvents
                    totalConflicts += stats.conflicts
                }
                val prev = mergedDeviceHeads[batch.deviceId] ?: 0L
                if (batch.seq > prev) mergedDeviceHeads[batch.deviceId] = batch.seq
            }

            // Merge remote deviceHeads into our observed heads
            for ((dev, seq) in remoteIndex.deviceHeads) {
                mergedDeviceHeads[dev] = maxOf(mergedDeviceHeads[dev] ?: 0L, seq)
            }

            // 3. Collect local dirty changes to push as an immutable event-level delta batch
            val dirtyCalendars = store.getDirtyCalendars()
            val dirtyEvents = store.getDirtyEvents()

            if (dirtyCalendars.isEmpty() && dirtyEvents.isEmpty()) {
                val nextState = state.copy(
                    maxEpoch = maxOf(state.maxEpoch, remoteIndex.epoch),
                    lastIndexEtag = remoteEtag,
                    deviceHeads = mergedDeviceHeads,
                    localBatchSeq = maxOf(state.localBatchSeq, mergedDeviceHeads[deviceId] ?: 0L),
                )
                return SyncOutcome(
                    pushedCalendars = 0,
                    pushedEvents = 0,
                    pulledCalendars = totalPulledCalendars,
                    pulledEvents = totalPulledEvents,
                    conflictsDetected = totalConflicts,
                    epoch = nextState.maxEpoch,
                    compactedSnapshot = false,
                    newState = nextState,
                )
            }

            var nextSeq = maxOf(state.localBatchSeq, mergedDeviceHeads[deviceId] ?: 0L) + 1L
            val prePushDeviceHead = state.deviceHeads[deviceId]
            val nextEpoch = remoteIndex.epoch + 1L
            val canCompact = totalConflicts == 0 && !store.hasUnresolvedConflicts()
            // Retry oversized snapshots periodically rather than on every small edit.
            val shouldCompact = canCompact &&
                (remoteIndex.activeBatches.size + 1) % compactionBatchThreshold.coerceAtLeast(1) == 0

            var nextActiveBatches = remoteIndex.activeBatches
            var nextSnapshotId = remoteIndex.snapshotId
            var compacted = false

            if (shouldCompact) {
                val snapId = "s-${opaqueRandomHex()}"
                val snapPath = "$SNAPSHOTS_DIR/$snapId.enc"
                val snapshot = SyncSnapshot(
                    snapshotId = snapId,
                    epoch = nextEpoch,
                    createdAtUtc = nowProvider(),
                    calendars = store.getAllCalendars(),
                    events = store.getAllEvents(),
                )
                val bytes = encodeBounded(snapshot)
                if (bytes != null) {
                    val encSnap = vault.seal(bytes, CryptoPurpose.SNAPSHOT, snapPath)
                    if (provider.putIfAbsent(snapPath, encSnap) !is PutResult.Success) {
                        throw SyncException.ConcurrencyConflict("Snapshot path already exists")
                    }
                    nextSnapshotId = snapId
                    nextActiveBatches = emptyList()
                    compacted = true
                }
            }
            if (!compacted) {
                // Keep the previous snapshot and its history. Each piece is a normal v1
                // batch, published together through one conditional index update.
                val refs = mutableListOf<BatchRef>()
                suspend fun push(calendars: List<CalendarAccount>, events: List<CalendarEvent>) {
                    val id = "b-${opaqueRandomHex()}"
                    val path = "$BATCHES_DIR/$id.enc"
                    val seq = nextSeq + refs.size
                    val batch = SyncBatch(
                        batchId = id, deviceId = deviceId, seq = seq, createdAtUtc = nowProvider(),
                        calendars = calendars, events = events,
                    )
                    val bytes = encodeBounded(batch)
                    if (bytes == null) {
                        val count = calendars.size + events.size
                        if (count <= 1) throw CryptoException.PayloadTooLarge("Single sync entry exceeds envelope limit")
                        val cut = count / 2
                        val c = minOf(cut, calendars.size)
                        val e = cut - c
                        push(calendars.subList(0, c), events.subList(0, e))
                        push(calendars.subList(c, calendars.size), events.subList(e, events.size))
                        return
                    }
                    val sealed = vault.seal(bytes, CryptoPurpose.BATCH, path)
                    if (provider.putIfAbsent(path, sealed) !is PutResult.Success) {
                        throw SyncException.ConcurrencyConflict("Batch path already exists")
                    }
                    refs += BatchRef(id, deviceId, seq)
                }
                push(dirtyCalendars, dirtyEvents)
                nextSeq = refs.last().seq
                nextActiveBatches = remoteIndex.activeBatches + refs
            }

            mergedDeviceHeads[deviceId] = nextSeq

            val nextIndex = SyncIndex(
                epoch = nextEpoch,
                snapshotId = nextSnapshotId,
                deviceHeads = mergedDeviceHeads,
                activeBatches = nextActiveBatches,
                updatedAtUtc = nowProvider(),
            )
            val encIndex = vault.seal(
                json.encodeToString(nextIndex).toByteArray(Charsets.UTF_8),
                CryptoPurpose.INDEX,
                INDEX_FILE,
            )

            val putIndex = if (remoteEtag == null) {
                provider.putIfAbsent(INDEX_FILE, encIndex)
            } else {
                provider.putIfMatch(INDEX_FILE, encIndex, remoteEtag)
            }

            when (putIndex) {
                is PutResult.Success -> {
                    store.markSyncedClean(dirtyCalendars, dirtyEvents)
                    val newState = state.copy(
                        maxEpoch = nextEpoch,
                        lastIndexEtag = putIndex.etag,
                        deviceHeads = mergedDeviceHeads,
                        localBatchSeq = nextSeq,
                    )
                    return SyncOutcome(
                        pushedCalendars = dirtyCalendars.size,
                        pushedEvents = dirtyEvents.size,
                        pulledCalendars = totalPulledCalendars,
                        pulledEvents = totalPulledEvents,
                        conflictsDetected = totalConflicts,
                        epoch = nextEpoch,
                        compactedSnapshot = compacted,
                        newState = newState,
                    )
                }
                PutResult.PreconditionFailed -> {
                    // Another device updated index.enc concurrently; keep pre-push head for our device and retry.
                    val restoredHeads = if (prePushDeviceHead != null) {
                        mergedDeviceHeads + (deviceId to prePushDeviceHead)
                    } else {
                        mergedDeviceHeads - deviceId
                    }
                    state = state.copy(
                        maxEpoch = maxOf(state.maxEpoch, remoteIndex.epoch),
                        deviceHeads = restoredHeads,
                    )
                    if (attempt == maxCasRetries) {
                        throw SyncException.ConcurrencyConflict(
                            "Could not commit sync index after $maxCasRetries concurrent retries; please retry."
                        )
                    }
                }
            }
        }

        throw SyncException.ConcurrencyConflict("Sync retry loop exhausted")
    }

    private data class MergeStats(
        val pulledCalendars: Int,
        val pulledEvents: Int,
        val conflicts: Int,
    )

    private suspend fun mergeIncoming(
        store: LocalSyncStore,
        incomingCalendars: List<CalendarAccount>,
        incomingEvents: List<CalendarEvent>,
    ): MergeStats {
        var pulledCals = 0
        var pulledEvts = 0
        var conflicts = 0

        store.runInTransaction {
            val localCals = store.getCalendarsByIds(incomingCalendars.map { it.id }).associateBy { it.id }.toMutableMap()
            for (remote in incomingCalendars) {
                val local = localCals[remote.id]
                if (local == null) {
                    store.applyRemoteCalendar(remote)
                    localCals[remote.id] = remote
                    pulledCals++
                    continue
                }
                when (VectorClock.compare(local.vectorClock, remote.vectorClock)) {
                    ClockRelation.EQUAL, ClockRelation.AFTER -> Unit
                    ClockRelation.BEFORE -> {
                        store.applyRemoteCalendar(remote)
                        localCals[remote.id] = remote
                        pulledCals++
                    }
                    ClockRelation.CONCURRENT -> {
                        if (calendarsSemanticallyEqual(local, remote)) {
                            val merged = local.copy(vectorClock = VectorClock.merge(local.vectorClock, remote.vectorClock))
                            store.applyMergedCalendar(merged)
                            localCals[remote.id] = merged
                        } else {
                            conflicts++
                            store.recordConflict(
                                SyncConflict(
                                    id = deterministicConflictId("cal", remote.id, remote.vectorClock),
                                    entityType = "CALENDAR",
                                    entityId = remote.id,
                                    localPayloadJson = json.encodeToString(local),
                                    remotePayloadJson = json.encodeToString(remote),
                                    summary = "Calendar '${local.name}' vs '${remote.name}' edited concurrently",
                                    detectedAtUtc = nowProvider(),
                                )
                            )
                        }
                    }
                }
            }

            val localEvts = store.getEventsByIds(incomingEvents.map { it.id }).associateBy { it.id }.toMutableMap()
            for (remote in incomingEvents) {
                val local = localEvts[remote.id]
                if (local == null) {
                    store.applyRemoteEvent(remote)
                    localEvts[remote.id] = remote
                    pulledEvts++
                    continue
                }
                when (VectorClock.compare(local.vectorClock, remote.vectorClock)) {
                    ClockRelation.EQUAL, ClockRelation.AFTER -> Unit
                    ClockRelation.BEFORE -> {
                        store.applyRemoteEvent(remote)
                        localEvts[remote.id] = remote
                        pulledEvts++
                    }
                    ClockRelation.CONCURRENT -> {
                        if (eventsSemanticallyEqual(local, remote)) {
                            val merged = local.copy(vectorClock = VectorClock.merge(local.vectorClock, remote.vectorClock))
                            store.applyMergedEvent(merged)
                            localEvts[remote.id] = merged
                        } else {
                            conflicts++
                            val desc = when {
                                local.deleted && !remote.deleted -> "Event '${remote.title}' deleted locally but edited remotely"
                                !local.deleted && remote.deleted -> "Event '${local.title}' edited locally but deleted remotely"
                                else -> "Event '${local.title}' edited concurrently on another device"
                            }
                            store.recordConflict(
                                SyncConflict(
                                    id = deterministicConflictId("evt", remote.id, remote.vectorClock),
                                    entityType = "EVENT",
                                    entityId = remote.id,
                                    localPayloadJson = json.encodeToString(local),
                                    remotePayloadJson = json.encodeToString(remote),
                                    summary = desc,
                                    detectedAtUtc = nowProvider(),
                                )
                            )
                        }
                    }
                }
            }
        }

        return MergeStats(pulledCals, pulledEvts, conflicts)
    }

    private fun deterministicConflictId(prefix: String, entityId: String, remoteClock: Map<String, Long>): String {
        val canonicalClock = remoteClock.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" }
        val hash = VaultCrypto.sha256Hex("$prefix|$entityId|$canonicalClock".toByteArray(Charsets.UTF_8)).take(12)
        return "conf-$prefix-$entityId-$hash"
    }

    private fun opaqueRandomHex(): String =
        KeyDerivation.randomBytes(16).joinToString("") { "%02x".format(it) }

    private fun calendarsSemanticallyEqual(a: CalendarAccount, b: CalendarAccount): Boolean =
        a.name == b.name &&
            a.colorArgb == b.colorArgb &&
            a.visible == b.visible &&
            a.isDefault == b.isDefault &&
            a.deleted == b.deleted &&
            a.defaultDurationMinutes == b.defaultDurationMinutes

    private fun eventsSemanticallyEqual(a: CalendarEvent, b: CalendarEvent): Boolean {
        val timingEqual = if (a.allDay && b.allDay) {
            a.startDateIso == b.startDateIso && a.endDateIso == b.endDateIso
        } else {
            a.startEpochMillis == b.startEpochMillis &&
                a.endEpochMillis == b.endEpochMillis &&
                a.startLocalTimeIso == b.startLocalTimeIso &&
                a.durationMinutes == b.durationMinutes &&
                a.zoneId == b.zoneId
        }
        return a.calendarId == b.calendarId &&
            a.title == b.title &&
            a.description == b.description &&
            a.location == b.location &&
            a.allDay == b.allDay &&
            timingEqual &&
            a.recurrenceRule == b.recurrenceRule &&
            a.reminders.toSet() == b.reminders.toSet() &&
            normalizedExceptions(a.exceptions) == normalizedExceptions(b.exceptions) &&
            a.deleted == b.deleted
    }

    private fun normalizedExceptions(exceptions: List<RecurrenceException>): Set<RecurrenceException> =
        exceptions.mapTo(HashSet(exceptions.size)) { it.copy(updatedAtUtc = 0L) }

    companion object {
        const val VAULT_FILE = "vault.json"
        const val INDEX_FILE = "index.enc"
        const val BATCHES_DIR = "batches"
        const val SNAPSHOTS_DIR = "snapshots"
    }
}

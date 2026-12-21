package org.feyrel.calendar.sync

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Deterministic in-memory storage provider for unit and fault-injection tests.
 * Supports strong/weak ETag modes, simulated transient network errors, and raw remote inspection.
 */
class InMemoryStorageProvider(
    private val strongEtags: Boolean = true,
) : RemoteStorageProvider {

    override val providerKind: SyncProviderKind = SyncProviderKind.WEBDAV

    private data class Entry(val bytes: ByteArray, val etag: String, val strong: Boolean)

    private val files = ConcurrentHashMap<String, Entry>()
    private val versionCounter = AtomicLong(1L)
    private val failNextWrites = AtomicInteger(0)

    fun injectWriteFailures(count: Int) {
        failNextWrites.set(count)
    }

    fun rawFilesSnapshot(): Map<String, ByteArray> =
        files.mapValues { it.value.bytes.copyOf() }

    fun overwriteRawForTamperTest(relativePath: String, tamperedBytes: ByteArray) {
        val norm = normalize(relativePath)
        val prev = files[norm]
        val nextTag = nextEtag()
        files[norm] = Entry(tamperedBytes.copyOf(), nextTag, prev?.strong ?: strongEtags)
    }

    override suspend fun ensureCollection(relativeDir: String) {
        // No-op in memory
    }

    override suspend fun get(relativePath: String): RemoteObject? {
        val e = files[normalize(relativePath)] ?: return null
        return RemoteObject(e.bytes.copyOf(), e.etag, e.strong)
    }

    override suspend fun putIfAbsent(relativePath: String, bytes: ByteArray): PutResult = synchronized(this) {
        maybeFailWrite()
        val norm = normalize(relativePath)
        if (files.containsKey(norm)) return@synchronized PutResult.PreconditionFailed
        val tag = nextEtag()
        files[norm] = Entry(bytes.copyOf(), tag, strongEtags)
        PutResult.Success(tag, strongEtags)
    }

    override suspend fun putIfMatch(relativePath: String, bytes: ByteArray, expectedEtag: String): PutResult = synchronized(this) {
        maybeFailWrite()
        val norm = normalize(relativePath)
        val cur = files[norm] ?: return@synchronized PutResult.PreconditionFailed
        if (cur.etag != expectedEtag) return@synchronized PutResult.PreconditionFailed
        val tag = nextEtag()
        files[norm] = Entry(bytes.copyOf(), tag, strongEtags)
        PutResult.Success(tag, strongEtags)
    }

    override suspend fun delete(relativePath: String) {
        files.remove(normalize(relativePath))
    }

    override suspend fun listFiles(relativeDir: String): List<String> {
        val prefix = normalize(relativeDir).trimEnd('/') + "/"
        return files.keys.filter { it.startsWith(prefix) || prefix == "/" }.sorted()
    }

    override suspend fun probeCapabilities(): ProviderCapabilities = ProviderCapabilities(
        reachable = true,
        supportsStrongEtag = strongEtags,
        supportsConditionalPut = strongEtags,
        details = if (strongEtags) "In-memory strong ETag provider" else "In-memory weak ETag simulation",
    )

    private fun maybeFailWrite() {
        val rem = failNextWrites.get()
        if (rem > 0 && failNextWrites.compareAndSet(rem, rem - 1)) {
            throw SyncException.NetworkFailure("Simulated interrupted network write")
        }
    }

    private fun nextEtag(): String {
        val v = versionCounter.getAndIncrement()
        return if (strongEtags) "\"mem-$v\"" else "W/\"mem-$v\""
    }

    private fun normalize(path: String): String = path.trim().trimStart('/')
}

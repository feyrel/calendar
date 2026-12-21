package org.feyrel.calendar.sync

import org.feyrel.calendar.crypto.EnvelopeCodec
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Multi-device sync backends, in the order the setup screen offers them. */
enum class SyncProviderKind(val displayName: String) {
    DROPBOX("Dropbox"),
    NEXTCLOUD("Nextcloud"),
    WEBDAV("WebDAV"),
    ;

    companion object {
        /** Returns null for names of removed backends (such as the former local folder) instead of throwing. */
        fun fromName(name: String?): SyncProviderKind? = entries.firstOrNull { it.name == name }
    }
}

data class RemoteObject(
    val bytes: ByteArray,
    val etag: String?,
    val isStrongEtag: Boolean,
)

sealed interface PutResult {
    data class Success(val etag: String?, val isStrongEtag: Boolean) : PutResult
    data object PreconditionFailed : PutResult
}

data class ProviderCapabilities(
    val reachable: Boolean,
    val supportsStrongEtag: Boolean,
    val supportsConditionalPut: Boolean,
    val details: String,
)

open class SyncException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class AuthenticationFailed(message: String) : SyncException(message)
    class InsecureTransport(message: String) : SyncException(message)
    class NetworkFailure(message: String, cause: Throwable? = null) : SyncException(message, cause)
    class ConcurrencyConflict(message: String) : SyncException(message)
    class WeakEtagUnsupported(message: String) : SyncException(message)
    class RollbackDetected(message: String) : SyncException(message)
    class ServerError(message: String) : SyncException(message)
}

/**
 * Storage-agnostic provider interface for bring-your-own-storage encrypted sync.
 * Providers must preserve their conditional-write guarantees.
 */
interface RemoteStorageProvider {
    val providerKind: SyncProviderKind

    suspend fun ensureCollection(relativeDir: String)

    suspend fun get(relativePath: String): RemoteObject?

    suspend fun putIfAbsent(relativePath: String, bytes: ByteArray): PutResult

    suspend fun putIfMatch(relativePath: String, bytes: ByteArray, expectedEtag: String): PutResult

    suspend fun delete(relativePath: String)

    suspend fun listFiles(relativeDir: String): List<String>

    suspend fun probeCapabilities(): ProviderCapabilities
}

fun readBoundedRemoteBytes(
    stream: InputStream,
    maxBytes: Int = EnvelopeCodec.MAX_ENVELOPE_BYTES,
): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    while (true) {
        val read = stream.read(buf)
        if (read == -1) break
        total += read
        if (total > maxBytes) {
            throw SyncException.ServerError("Remote object exceeds maximum permitted size ($maxBytes bytes)")
        }
        out.write(buf, 0, read)
    }
    return out.toByteArray()
}

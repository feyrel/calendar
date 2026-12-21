package org.feyrel.calendar.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.TimeUnit

data class WebDavConfig(
    val baseUrl: String,
    val username: String,
    val password: String,
    val remoteNamespacePath: String = "feyrel-calendar",
    /**
     * MUST remain false in release builds. Only set true in isolated local Docker/loopback tests.
     */
    val allowInsecureHttpForTests: Boolean = false,
)

/**
 * WebDAV storage provider using OkHttp with strict TLS enforcement and RFC 7232 conditional writes.
 * Never logs credentials or calendar payload contents.
 */
class WebDavStorageProvider(
    private val config: WebDavConfig,
    private val client: OkHttpClient = defaultClient(),
) : RemoteStorageProvider {

    override val providerKind: SyncProviderKind = SyncProviderKind.WEBDAV

    private val authHeader: String = Credentials.basic(config.username, config.password, Charsets.UTF_8)
    private val baseHttpUrl: HttpUrl
    private val namespaceSegments: List<String>
    private val rootHttpUrl: HttpUrl

    init {
        val parsed = config.baseUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?: throw SyncException.ServerError("Invalid WebDAV server URL")
        if (parsed.scheme.equals("http", ignoreCase = true)) {
            if (!config.allowInsecureHttpForTests) {
                throw SyncException.InsecureTransport(
                    "Plaintext HTTP is blocked. Use HTTPS (https://) for WebDAV synchronization."
                )
            }
        } else if (!parsed.scheme.equals("https", ignoreCase = true)) {
            throw SyncException.InsecureTransport("Unsupported URL scheme '${parsed.scheme}'. Use HTTPS.")
        }
        baseHttpUrl = parsed
        namespaceSegments = parseSafePathSegments(config.remoteNamespacePath)
        rootHttpUrl = appendSegments(baseHttpUrl, namespaceSegments, trailingSlash = false)
    }

    private fun parseSafePathSegments(path: String): List<String> =
        path.trim().split('/').filter { it.isNotEmpty() }.also { segments ->
            for (seg in segments) {
                if (seg == "." || seg == "..") {
                    throw SyncException.ServerError("Invalid path segment '$seg' in WebDAV path")
                }
            }
        }

    private fun appendSegments(base: HttpUrl, segments: List<String>, trailingSlash: Boolean): HttpUrl {
        val builder = base.newBuilder()
        for (segment in segments) {
            builder.addPathSegment(segment)
        }
        if (trailingSlash) builder.addPathSegment("")
        return builder.build()
    }

    private fun urlFor(relativePath: String, trailingSlash: Boolean = false): HttpUrl =
        appendSegments(rootHttpUrl, parseSafePathSegments(relativePath), trailingSlash)

    override suspend fun ensureCollection(relativeDir: String) = withContext(Dispatchers.IO) {
        // Ensure root namespace path and nested directories step-by-step
        val allSegments = namespaceSegments + parseSafePathSegments(relativeDir)
        val built = mutableListOf<String>()
        for (segment in allSegments) {
            built += segment
            val req = Request.Builder()
                .url(appendSegments(baseHttpUrl, built, trailingSlash = true))
                .method("MKCOL", ByteArray(0).toRequestBody(null))
                .header("Authorization", authHeader)
                .build()
            execute(req).use { resp ->
                when (resp.code) {
                    201, 200, 204, 405 -> Unit // Created or already exists
                    401, 403 -> throw SyncException.AuthenticationFailed("WebDAV authentication failed (HTTP ${resp.code})")
                    301, 302, 307, 308 -> throw SyncException.ServerError(
                        "WebDAV server redirected MKCOL (HTTP ${resp.code}); check the server URL."
                    )
                    else -> throw SyncException.ServerError("MKCOL failed with HTTP ${resp.code}")
                }
            }
        }
    }

    override suspend fun get(relativePath: String): RemoteObject? = withContext(Dispatchers.IO) {
        val attempt = fetchGetOnce(relativePath) ?: return@withContext null
        // Apache mod_dav_fs marks MTime-based ETags weak (W/) during the same clock second as Last-Modified.
        // Wait briefly for the real wall-clock second to tick and re-check once so genuine strong ETags are obtained.
        if (!attempt.obj.isStrongEtag && attempt.sameSecondWeakEtag) {
            delay(1100L)
            return@withContext fetchGetOnce(relativePath)?.obj
        }
        attempt.obj
    }

    private data class GetAttempt(val obj: RemoteObject, val sameSecondWeakEtag: Boolean)

    private fun fetchGetOnce(relativePath: String): GetAttempt? {
        val req = Request.Builder()
            .url(urlFor(relativePath))
            .get()
            .header("Authorization", authHeader)
            .build()
        execute(req).use { resp ->
            return when (resp.code) {
                404 -> null
                401, 403 -> throw SyncException.AuthenticationFailed("WebDAV authentication failed (HTTP ${resp.code})")
                in 200..299 -> {
                    val body = resp.body?.byteStream()?.use { readBoundedRemoteBytes(it) } ?: ByteArray(0)
                    val etag = resp.header("ETag")?.trim()
                    val strong = isStrongEtag(etag)
                    val sameSecond = !strong && !etag.isNullOrBlank() &&
                        resp.header("Date") != null && resp.header("Date") == resp.header("Last-Modified")
                    GetAttempt(
                        obj = RemoteObject(bytes = body, etag = etag, isStrongEtag = strong),
                        sameSecondWeakEtag = sameSecond,
                    )
                }
                else -> throw SyncException.ServerError("WebDAV GET failed (HTTP ${resp.code})")
            }
        }
    }

    override suspend fun putIfAbsent(relativePath: String, bytes: ByteArray): PutResult = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(urlFor(relativePath))
            .put(bytes.toRequestBody(OCTET_STREAM))
            .header("Authorization", authHeader)
            .header("If-None-Match", "*")
            .build()
        executePut(req, relativePath)
    }

    override suspend fun putIfMatch(relativePath: String, bytes: ByteArray, expectedEtag: String): PutResult =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(urlFor(relativePath))
                .put(bytes.toRequestBody(OCTET_STREAM))
                .header("Authorization", authHeader)
                .header("If-Match", expectedEtag)
                .build()
            executePut(req, relativePath)
        }

    private suspend fun executePut(req: Request, relativePath: String): PutResult {
        execute(req).use { resp ->
            return when (resp.code) {
                in 200..299 -> {
                    var etag = resp.header("ETag")?.trim()
                    if (etag.isNullOrBlank() || !isStrongEtag(etag)) {
                        val head = fetchEtagHead(relativePath)
                        if (head.sameSecondWeakEtag) {
                            delay(1100L)
                            etag = fetchEtagHead(relativePath).etag
                        } else if (!head.etag.isNullOrBlank()) {
                            etag = head.etag
                        }
                    }
                    PutResult.Success(etag = etag, isStrongEtag = isStrongEtag(etag))
                }
                412 -> PutResult.PreconditionFailed
                401, 403 -> throw SyncException.AuthenticationFailed("WebDAV authentication failed (HTTP ${resp.code})")
                else -> throw SyncException.ServerError("WebDAV PUT failed (HTTP ${resp.code})")
            }
        }
    }

    private data class HeadEtag(val etag: String?, val sameSecondWeakEtag: Boolean)

    private fun fetchEtagHead(relativePath: String): HeadEtag {
        val req = Request.Builder()
            .url(urlFor(relativePath))
            .head()
            .header("Authorization", authHeader)
            .build()
        return execute(req).use { resp ->
            if (!resp.isSuccessful) return HeadEtag(null, false)
            val etag = resp.header("ETag")?.trim()
            val sameSecond = !isStrongEtag(etag) && !etag.isNullOrBlank() &&
                resp.header("Date") != null && resp.header("Date") == resp.header("Last-Modified")
            HeadEtag(etag, sameSecond)
        }
    }

    override suspend fun delete(relativePath: String) = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(urlFor(relativePath))
            .delete()
            .header("Authorization", authHeader)
            .build()
        execute(req).use { resp ->
            when (resp.code) {
                in 200..299, 404 -> Unit
                401, 403 -> throw SyncException.AuthenticationFailed("WebDAV authentication failed (HTTP ${resp.code})")
                else -> throw SyncException.ServerError("WebDAV DELETE failed (HTTP ${resp.code})")
            }
        }
    }

    override suspend fun listFiles(relativeDir: String): List<String> = withContext(Dispatchers.IO) {
        val dirUrl = urlFor(relativeDir, trailingSlash = true)
        val propfindBody = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        val req = Request.Builder()
            .url(dirUrl)
            .method("PROPFIND", propfindBody.toRequestBody(XML_TYPE))
            .header("Authorization", authHeader)
            .header("Depth", "1")
            .build()
        execute(req).use { resp ->
            if (resp.code == 404) return@withContext emptyList()
            if (resp.code == 401 || resp.code == 403) {
                throw SyncException.AuthenticationFailed("WebDAV authentication failed (HTTP ${resp.code})")
            }
            if (resp.code !in 200..299) {
                throw SyncException.ServerError("WebDAV PROPFIND failed (HTTP ${resp.code})")
            }
            val xml = resp.body?.byteStream()?.use { readBoundedRemoteBytes(it) }?.toString(Charsets.UTF_8).orEmpty()
            val cleanPrefix = parseSafePathSegments(relativeDir).joinToString("/")
            val responses = RESPONSE_REGEX.findAll(xml).toList()
            val hrefs = if (responses.isNotEmpty()) {
                responses.mapNotNull { block ->
                    val content = block.value
                    if (COLLECTION_REGEX.containsMatchIn(content)) return@mapNotNull null
                    HREF_REGEX.find(content)?.groupValues?.get(1)?.trim()
                }
            } else {
                HREF_REGEX.findAll(xml).map { it.groupValues[1].trim() }.toList()
            }
            hrefs.mapNotNull { href ->
                if (href.endsWith("/")) return@mapNotNull null
                val rawName = href.substringAfterLast('/').trim()
                val decoded = runCatching { URLDecoder.decode(rawName, "UTF-8") }.getOrDefault(rawName)
                if (decoded.isEmpty()) null else if (cleanPrefix.isEmpty()) decoded else "$cleanPrefix/$decoded"
            }.distinct()
        }
    }

    override suspend fun probeCapabilities(): ProviderCapabilities {
        ensureCollection("")
        val probePath = ".probe-${UUID.randomUUID().toString().take(8)}"
        val put = putIfAbsent(probePath, "probe".toByteArray(Charsets.UTF_8))
        return try {
            when (put) {
                is PutResult.Success -> {
                    val strong = put.isStrongEtag && !put.etag.isNullOrBlank()
                    val condOk = if (strong) {
                        val stale = putIfMatch(probePath, "probe2".toByteArray(Charsets.UTF_8), "\"definitely-wrong-etag\"")
                        stale is PutResult.PreconditionFailed
                    } else false
                    ProviderCapabilities(
                        reachable = true,
                        supportsStrongEtag = strong,
                        supportsConditionalPut = condOk,
                        details = when {
                            strong && condOk -> "Verified strong ETag and RFC 7232 If-Match support"
                            strong -> "Server returned strong ETag but did not enforce If-Match precondition"
                            else -> "Server returned weak or missing ETag; atomic concurrency protection is degraded"
                        },
                    )
                }
                PutResult.PreconditionFailed -> ProviderCapabilities(
                    reachable = true,
                    supportsStrongEtag = false,
                    supportsConditionalPut = true,
                    details = "Probe collision; retry capability check",
                )
            }
        } finally {
            runCatching { delete(probePath) }
        }
    }

    private fun execute(req: Request) = try {
        client.newCall(req).execute()
    } catch (e: IOException) {
        throw SyncException.NetworkFailure("WebDAV network error: ${e.message}", e)
    }

    companion object {
        private val OCTET_STREAM = "application/octet-stream".toMediaType()
        private val XML_TYPE = "application/xml; charset=utf-8".toMediaType()
        private val HREF_REGEX = Regex("""<[^:>]*:?href[^>]*>([^<]+)</[^:>]*:?href>""", RegexOption.IGNORE_CASE)
        private val RESPONSE_REGEX = Regex("""<[^:>]*:?response\b[^>]*>[\s\S]*?</[^:>]*:?response>""", RegexOption.IGNORE_CASE)
        private val COLLECTION_REGEX = Regex("""<[^:>]*:?collection\b""", RegexOption.IGNORE_CASE)

        fun isStrongEtag(etag: String?): Boolean {
            if (etag.isNullOrBlank()) return false
            return !etag.trim().startsWith("W/", ignoreCase = true)
        }

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}

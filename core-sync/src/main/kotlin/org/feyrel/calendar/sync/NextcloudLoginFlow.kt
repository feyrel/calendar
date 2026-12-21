package org.feyrel.calendar.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** A started Nextcloud sign-in: the user approves [loginUrl] in a browser while the app polls. */
data class NextcloudLoginSession(
    val loginUrl: String,
    val pollEndpoint: String,
    val pollToken: String,
)

/** The app password Nextcloud issues for this app after the user approves the sign-in. */
data class NextcloudCredentials(
    val server: String,
    val loginName: String,
    val appPassword: String,
) {
    override fun toString(): String = "NextcloudCredentials(server=$server, loginName=$loginName, appPassword=***)"
}

/**
 * Nextcloud Login Flow v2: the user types only the server address and approves access in the browser.
 * Nextcloud then hands back a login name and a dedicated app password for WebDAV.
 */
class NextcloudLoginFlow(
    private val client: OkHttpClient,
    private val allowInsecureHttp: Boolean = false,
) {
    /** Accepts `cloud.example.com`, `https://cloud.example.com/`, or an address with a subdirectory. */
    fun normalizeServerUrl(raw: String): HttpUrl {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) throw SyncException.ServerError("Enter your Nextcloud server address.")
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val parsed = withScheme.toHttpUrlOrNull()
            ?: throw SyncException.ServerError("\"$trimmed\" is not a valid server address.")
        requireSecure(parsed)
        val segments = parsed.pathSegments.filter { it.isNotEmpty() }.toMutableList()
        // People often paste the browser address of a page inside Nextcloud.
        val indexAt = segments.indexOf("index.php")
        if (indexAt >= 0) segments.subList(indexAt, segments.size).clear()
        val remoteAt = segments.indexOf("remote.php")
        if (remoteAt >= 0) segments.subList(remoteAt, segments.size).clear()
        val builder = parsed.newBuilder().query(null).fragment(null).encodedPath("/")
        segments.forEach { builder.addPathSegment(it) }
        return builder.build()
    }

    suspend fun start(server: HttpUrl): NextcloudLoginSession = withContext(Dispatchers.IO) {
        requireSecure(server)
        val url = server.newBuilder().addPathSegments("index.php/login/v2").build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        execute(request).use { response ->
            when (response.code) {
                200 -> Unit
                404 -> throw SyncException.ServerError("No Nextcloud server found at ${server.host}. Check the address.")
                in 300..399 -> throw SyncException.ServerError(
                    "The server redirected the sign-in request. Enter the address shown in your browser when using Nextcloud.",
                )
                else -> throw SyncException.ServerError("Nextcloud sign-in failed (HTTP ${response.code}).")
            }
            val payload = parse(response.body?.string())
            val poll = payload["poll"]?.jsonObject
                ?: throw SyncException.ServerError("Unexpected reply from Nextcloud. Is this a Nextcloud server?")
            val endpoint = poll.string("endpoint")
            val endpointUrl = endpoint.toHttpUrlOrNull()
                ?: throw SyncException.ServerError("Nextcloud returned an invalid sign-in address.")
            requireSecure(endpointUrl)
            val login = payload.string("login")
            val loginUrl = login.toHttpUrlOrNull()
                ?: throw SyncException.ServerError("Nextcloud returned an invalid sign-in address.")
            requireSecure(loginUrl)
            NextcloudLoginSession(loginUrl = login, pollEndpoint = endpoint, pollToken = poll.string("token"))
        }
    }

    /** Returns null while the user has not approved access yet. */
    suspend fun poll(session: NextcloudLoginSession): NextcloudCredentials? = withContext(Dispatchers.IO) {
        val endpoint = session.pollEndpoint.toHttpUrlOrNull()
            ?: throw SyncException.ServerError("Nextcloud returned an invalid sign-in address.")
        requireSecure(endpoint)
        val request = Request.Builder()
            .url(endpoint)
            .header("User-Agent", USER_AGENT)
            .post(FormBody.Builder().add("token", session.pollToken).build())
            .build()
        execute(request).use { response ->
            when (response.code) {
                404 -> null
                200 -> {
                    val payload = parse(response.body?.string())
                    val server = payload.string("server")
                    val serverUrl = server.toHttpUrlOrNull()
                        ?: throw SyncException.ServerError("Nextcloud returned an invalid server address.")
                    requireSecure(serverUrl)
                    NextcloudCredentials(
                        server = server.trimEnd('/'),
                        loginName = payload.string("loginName"),
                        appPassword = payload.string("appPassword"),
                    )
                }
                else -> throw SyncException.ServerError("Nextcloud sign-in failed (HTTP ${response.code}).")
            }
        }
    }

    private fun requireSecure(url: HttpUrl) {
        if (url.scheme == "http" && !allowInsecureHttp) {
            throw SyncException.InsecureTransport("Nextcloud must use HTTPS (https://).")
        }
    }

    private fun execute(request: Request) = try {
        client.newCall(request).execute()
    } catch (e: IOException) {
        throw SyncException.NetworkFailure("Could not reach the Nextcloud server.", e)
    }

    private fun parse(body: String?): JsonObject =
        runCatching { Json.parseToJsonElement(body.orEmpty()).jsonObject }.getOrNull()
            ?: throw SyncException.ServerError("Unexpected reply from Nextcloud. Is this a Nextcloud server?")

    private fun JsonObject.string(name: String): String =
        get(name)?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: throw SyncException.ServerError("Nextcloud reply is missing $name.")

    companion object {
        private const val USER_AGENT = "Feyrel Calendar"

        /** The WebDAV address of the user's files, e.g. `https://host/remote.php/dav/files/alice/`. */
        fun webDavBaseUrl(credentials: NextcloudCredentials): String {
            val server = credentials.server.toHttpUrlOrNull()
                ?: throw SyncException.ServerError("Nextcloud returned an invalid server address.")
            return server.newBuilder()
                .addPathSegments("remote.php/dav/files")
                .addPathSegment(credentials.loginName)
                .addPathSegment("")
                .build()
                .toString()
        }
    }
}

package org.feyrel.calendar.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

object DropboxAuthorization {
    private val secureRandom = SecureRandom()

    fun createVerifier(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(secureRandom::nextBytes))

    /** Random value echoed back on the redirect, so the app only accepts callbacks for sign-ins it started. */
    fun createState(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(18).also(secureRandom::nextBytes))

    /**
     * Builds the PKCE consent link. With [redirectUri], Dropbox returns the code to the app automatically;
     * without it, Dropbox shows the code for the user to paste.
     */
    fun consentUrl(appKey: String, verifier: String, redirectUri: String? = null, state: String? = null): String {
        val cleanKey = appKey.trim()
        require(cleanKey.isNotEmpty()) { "Enter your Dropbox App key." }
        require(!cleanKey.any { it.isWhitespace() }) { "Dropbox App key cannot contain spaces." }
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        return "https://www.dropbox.com/oauth2/authorize".toHttpUrl().newBuilder()
            .addQueryParameter("client_id", cleanKey)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("token_access_type", "offline")
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("scope", "files.metadata.read files.content.read files.content.write")
            .apply {
                if (redirectUri != null) addQueryParameter("redirect_uri", redirectUri)
                if (state != null) addQueryParameter("state", state)
            }
            .build().toString()
    }
}

class DropboxStorageProvider(
    private val appKey: String,
    remoteFolder: String,
    @Volatile
    private var refreshToken: String? = null,
    private val client: OkHttpClient = OkHttpClient(),
    private val apiBase: HttpUrl = "https://api.dropboxapi.com/".toHttpUrl(),
    private val contentBase: HttpUrl = "https://content.dropboxapi.com/".toHttpUrl(),
) : RemoteStorageProvider {
    override val providerKind = SyncProviderKind.DROPBOX
    // An empty folder keeps the vault at the root of the app's own Dropbox folder (Apps/<app name>/).
    private val root = parseSafeSegments(remoteFolder).joinToString("/").let { if (it.isEmpty()) "" else "/$it" }
    @Volatile
    private var accessToken: String? = null
    private val tokenLock = Any()

    /** Exchanges a PKCE authorization code. Pass the same [redirectUri] used in the consent link, if any. */
    fun exchangeCode(code: String, verifier: String, redirectUri: String? = null): String {
        val fields = buildList {
            add("grant_type" to "authorization_code")
            add("code" to code.trim())
            add("code_verifier" to verifier)
            if (redirectUri != null) add("redirect_uri" to redirectUri)
        }
        val token = tokenRequest(*fields.toTypedArray())
        return synchronized(tokenLock) {
            token.requiredString("refresh_token").also {
                refreshToken = it
                accessToken = token.requiredString("access_token")
            }
        }
    }

    override suspend fun ensureCollection(relativeDir: String) = withContext(Dispatchers.IO) {
        var path = ""
        for (part in path(relativeDir).trim('/').split('/').filter { it.isNotEmpty() }) {
            path += "/$part"
            rpc("files/create_folder_v2", buildJsonObject {
                put("path", path)
                put("autorename", false)
            }).use { response ->
                if (!response.isSuccessful && response.errorTag("path/conflict/folder").not()) {
                    throw response.apiError()
                }
            }
        }
    }

    override suspend fun get(relativePath: String): RemoteObject? = withContext(Dispatchers.IO) {
        val arguments = buildJsonObject { put("path", path(relativePath)) }
        content("files/download", arguments, ByteArray(0).toRequestBody()).use { response ->
            if (response.errorTag("path/not_found")) return@withContext null
            response.requireSuccess()
            val metadata = response.header("Dropbox-API-Result")
                ?.let { Json.parseToJsonElement(it).jsonObject }
                ?: throw SyncException.ServerError("Dropbox response is missing file metadata.")
            val bytes = response.bodyOrThrow().byteStream().use { readBoundedRemoteBytes(it) }
            RemoteObject(bytes, metadata.requiredString("rev"), true)
        }
    }

    override suspend fun putIfAbsent(relativePath: String, bytes: ByteArray): PutResult = withContext(Dispatchers.IO) {
        upload(relativePath, bytes, null)
    }

    override suspend fun putIfMatch(relativePath: String, bytes: ByteArray, expectedEtag: String): PutResult =
        withContext(Dispatchers.IO) {
            upload(relativePath, bytes, expectedEtag)
        }

    private fun upload(relativePath: String, bytes: ByteArray, revision: String?): PutResult {
        val arguments = buildJsonObject {
            put("path", path(relativePath))
            put("autorename", false)
            put("strict_conflict", true)
            if (revision == null) put("mode", "add")
            else put("mode", buildJsonObject {
                put(".tag", "update")
                put("update", revision)
            })
        }
        // Dropbox can accept an identical payload despite a name conflict. Ensure failures
        // from stale revisions are handled as conflicts and never request an unconditional overwrite.
        content("files/upload", arguments, bytes.toRequestBody(OCTETS)).use { response ->
            if (response.errorTag("path/conflict")) return PutResult.PreconditionFailed
            response.requireSuccess()
            return PutResult.Success(response.jsonBody().requiredString("rev"), true)
        }
    }

    override suspend fun delete(relativePath: String) = withContext(Dispatchers.IO) {
        rpc("files/delete_v2", buildJsonObject { put("path", path(relativePath)) }).use { response ->
            if (!response.errorTag("path_lookup/not_found")) response.requireSuccess()
        }
    }

    override suspend fun listFiles(relativeDir: String): List<String> = withContext(Dispatchers.IO) {
        val prefix = parseSafeSegments(relativeDir).joinToString("/").let { if (it.isEmpty()) "" else "$it/" }
        val files = mutableListOf<String>()
        var cursor: String? = null
        do {
            val result = cursor.let { current ->
                if (current == null) rpc("files/list_folder", buildJsonObject { put("path", path(relativeDir)) })
                else rpc("files/list_folder/continue", buildJsonObject { put("cursor", current) })
            }.use { response ->
                if (response.errorTag("path/not_found")) return@withContext emptyList()
                response.requireSuccess()
                response.jsonBody()
            }
            result.getValue("entries").jsonArray.map { it.jsonObject }
                .filter { it.requiredString(".tag") == "file" }
                .mapTo(files) { prefix + it.requiredString("name") }
            cursor = if (result["has_more"]?.jsonPrimitive?.booleanOrNull == true) result.requiredString("cursor") else null
        } while (cursor != null)
        files.sorted()
    }

    override suspend fun probeCapabilities(): ProviderCapabilities = withContext(Dispatchers.IO) {
        rpc("files/list_folder", buildJsonObject { put("path", ""); put("limit", 1) }).use { it.requireSuccess() }
        ProviderCapabilities(true, true, true, "Dropbox strict revision-checked writes")
    }

    private fun tokenRequest(vararg fields: Pair<String, String>): JsonObject {
        val form = okhttp3.FormBody.Builder().add("client_id", appKey.trim())
        fields.forEach { (key, value) -> form.add(key, value) }
        return execute(Request.Builder().url(apiBase.newBuilder().addPathSegments("oauth2/token").build())
            .post(form.build()).build()).use { response ->
            if (response.code in 400..403) {
                val payload = runCatching { Json.parseToJsonElement(response.peekBody(16_384).string()).jsonObject }.getOrNull()
                val error = payload?.get("error")?.jsonPrimitive?.content.orEmpty()
                val desc = payload?.get("error_description")?.jsonPrimitive?.content.orEmpty()
                val msg = when (error) {
                    "invalid_grant" ->
                        "Dropbox sign-in expired or was already used. Sign in with Dropbox again."
                    "invalid_client" ->
                        "Dropbox rejected this app's App key. Check the App key configured for this build."
                    else -> if (desc.isNotBlank()) {
                        "Dropbox authorization failed: $desc"
                    } else {
                        "Dropbox authorization expired or was rejected. Start authorization again."
                    }
                }
                throw SyncException.AuthenticationFailed(msg)
            }
            response.requireSuccess()
            response.jsonBody()
        }
    }

    private fun refreshAccess(): String = synchronized(tokenLock) {
        val token = refreshToken ?: throw SyncException.AuthenticationFailed("Dropbox authorization is required.")
        tokenRequest("grant_type" to "refresh_token", "refresh_token" to token)
            .requiredString("access_token").also { accessToken = it }
    }

    private fun rpc(endpoint: String, arguments: JsonObject): Response =
        authorized(Request.Builder().url(apiBase.newBuilder().addPathSegments("2/$endpoint").build())
            .post(arguments.toString().toRequestBody(JSON)))

    private fun content(endpoint: String, arguments: JsonObject, body: RequestBody): Response =
        authorized(Request.Builder().url(contentBase.newBuilder().addPathSegments("2/$endpoint").build())
            .header("Dropbox-API-Arg", arguments.toString().mapNonAscii()).post(body))

    private fun authorized(request: Request.Builder): Response {
        val response = execute(request.header("Authorization", "Bearer ${accessToken ?: refreshAccess()}").build())
        if (response.code != 401) return response
        response.close()
        return execute(request.header("Authorization", "Bearer ${refreshAccess()}").build())
    }

    private fun execute(request: Request): Response = try {
        client.newCall(request).execute()
    } catch (e: IOException) {
        throw SyncException.NetworkFailure("Could not reach Dropbox.", e)
    }

    private fun parseSafeSegments(raw: String): List<String> =
        raw.trim().split('/').filter { it.isNotEmpty() }.also { segments ->
            for (seg in segments) {
                if (seg == "." || seg == "..") {
                    throw SyncException.ServerError("Invalid path segment '$seg' in Dropbox path")
                }
            }
        }

    private fun path(relativePath: String): String =
        parseSafeSegments(relativePath).joinToString("/").let { if (it.isEmpty()) root else "$root/$it" }

    private fun Response.errorTag(prefix: String): Boolean {
        if (code != 409) return false
        val error = runCatching { Json.parseToJsonElement(peekBody(16_384).string()).jsonObject["error_summary"] }
            .getOrNull()?.jsonPrimitive?.content
        return error == prefix || error?.startsWith("$prefix/") == true || error?.startsWith("$prefix/..") == true
    }

    private fun Response.requireSuccess() {
        if (!isSuccessful) throw apiError()
    }

    private fun Response.apiError(): SyncException {
        val summary = runCatching {
            Json.parseToJsonElement(peekBody(16_384).string()).jsonObject["error_summary"]?.jsonPrimitive?.content
        }.getOrNull().orEmpty()
        if (summary.contains("missing_scope")) {
            return SyncException.AuthenticationFailed(
                "Dropbox app is missing required permissions. Enable files.metadata.read, files.content.read, and files.content.write, click Submit in the Dropbox App Console, then authorize again.",
            )
        }
        return when (code) {
            401, 403 -> SyncException.AuthenticationFailed(
                if (summary.isNotBlank()) "Dropbox access was denied ($summary). Check app permissions and authorize again."
                else "Dropbox access was denied. Check the app permissions and sign in again.",
            )
            429 -> SyncException.NetworkFailure("Dropbox is limiting requests. Try again shortly.")
            else -> SyncException.ServerError(
                if (summary.isNotBlank()) "Dropbox returned HTTP $code ($summary)."
                else "Dropbox returned HTTP $code.",
            )
        }
    }

    private fun Response.bodyOrThrow() = body ?: throw SyncException.ServerError("Dropbox response was empty.")
    private fun Response.jsonBody(): JsonObject = Json.parseToJsonElement(bodyOrThrow().string()).jsonObject

    private fun JsonObject.requiredString(name: String): String =
        get(name)?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: throw SyncException.ServerError("Dropbox response is missing $name.")

    private fun String.mapNonAscii(): String = buildString {
        for (char in this@mapNonAscii) {
            if (char.code < 127) append(char)
            else append("\\u").append(char.code.toString(16).padStart(4, '0'))
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
        val OCTETS = "application/octet-stream".toMediaType()
    }
}

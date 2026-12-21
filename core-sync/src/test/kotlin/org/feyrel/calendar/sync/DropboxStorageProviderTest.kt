package org.feyrel.calendar.sync

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DropboxStorageProviderTest {
    @Test
    fun `authorization uses S256 and requests offline access without a redirect`() {
        val verifier = DropboxAuthorization.createVerifier()
        assertNotEquals(verifier, DropboxAuthorization.createVerifier())
        val link = DropboxAuthorization.consentUrl("app-key", verifier).toHttpUrl()
        assertEquals("www.dropbox.com", link.host)
        assertEquals("S256", link.queryParameter("code_challenge_method"))
        assertEquals("offline", link.queryParameter("token_access_type"))
        assertEquals("code", link.queryParameter("response_type"))
        assertNull(link.queryParameter("redirect_uri"))
        assertNotEquals(verifier, link.queryParameter("code_challenge"))
    }

    @Test
    fun `authorization and refresh keep Dropbox writes conditional`() = runTest {
        MockWebServer().use { server ->
            val base = server.url("/")
            val provider = DropboxStorageProvider("app-key", "feyrel-calendar", apiBase = base, contentBase = base)
            server.enqueue(MockResponse().setBody("""{"access_token":"first","refresh_token":"stored"}"""))
            assertEquals("stored", provider.exchangeCode("one-time-code", "verifier"))
            val authorization = server.takeRequest()
            assertEquals("/oauth2/token", authorization.path)
            val form = authorization.body.readUtf8()
            assertEquals(
                "client_id=app-key&grant_type=authorization_code&code=one-time-code&code_verifier=verifier",
                form,
            )
            assertFalse(form.contains("client_secret"))

            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setBody("""{"access_token":"renewed"}"""))
            server.enqueue(MockResponse().setResponseCode(409).setBody("""{"error_summary":"path/conflict/file/.."}"""))
            val content = byteArrayOf(1, 2, 3)
            assertEquals(PutResult.PreconditionFailed, provider.putIfMatch("index.enc", content, "old"))
            assertEquals("Bearer first", server.takeRequest().getHeader("Authorization"))
            assertEquals(
                "client_id=app-key&grant_type=refresh_token&refresh_token=stored",
                server.takeRequest().body.readUtf8(),
            )
            val upload = server.takeRequest()
            assertEquals("Bearer renewed", upload.getHeader("Authorization"))
            assertEquals("/2/files/upload", upload.path)
            val args = Json.parseToJsonElement(requireNotNull(upload.getHeader("Dropbox-API-Arg"))).jsonObject
            assertEquals("true", args.getValue("strict_conflict").jsonPrimitive.content)
            assertEquals("false", args.getValue("autorename").jsonPrimitive.content)
            assertEquals("old", args.getValue("mode").jsonObject.getValue("update").jsonPrimitive.content)
            assertArrayEquals(content, upload.body.readByteArray())

            server.enqueue(MockResponse().setBody("""{"rev":"creation-rev"}"""))
            assertEquals(PutResult.Success("creation-rev", true), provider.putIfAbsent("vault.json", content))
            val creation = Json.parseToJsonElement(requireNotNull(server.takeRequest().getHeader("Dropbox-API-Arg"))).jsonObject
            assertEquals("add", creation.getValue("mode").jsonPrimitive.content)

            server.enqueue(MockResponse().setHeader("Dropbox-API-Result", """{"rev":"download-rev"}""").setBody("encrypted"))
            val result = requireNotNull(provider.get("index.enc"))
            assertEquals("download-rev", result.etag)
            assertArrayEquals("encrypted".toByteArray(), result.bytes)
        }
    }

    @Test
    fun `surfaces actionable Dropbox scope and OAuth errors`() = runTest {
        MockWebServer().use { server ->
            val base = server.url("/")
            val provider = DropboxStorageProvider("app-key", "feyrel-calendar", apiBase = base, contentBase = base)

            server.enqueue(
                MockResponse().setResponseCode(400)
                    .setBody("""{"error":"invalid_grant","error_description":"code has expired"}"""),
            )
            val badGrant = runCatching { provider.exchangeCode("expired-code", "verifier") }.exceptionOrNull()
            assertEquals(true, badGrant is SyncException.AuthenticationFailed)
            assertEquals(true, badGrant?.message?.contains("Sign in with Dropbox again"))

            server.enqueue(
                MockResponse().setResponseCode(400)
                    .setBody("""{"error":"invalid_client","error_description":"unknown client"}"""),
            )
            val badClient = runCatching { provider.exchangeCode("code", "verifier") }.exceptionOrNull()
            assertEquals(true, badClient is SyncException.AuthenticationFailed)
            assertEquals(true, badClient?.message?.contains("App key"))

            val scopedProvider = DropboxStorageProvider("app-key", "feyrel-calendar", refreshToken = "rt", apiBase = base, contentBase = base)
            server.enqueue(MockResponse().setBody("""{"access_token":"tok"}"""))
            server.enqueue(
                MockResponse().setResponseCode(400)
                    .setBody("""{"error_summary":"missing_scope/..","error":{".tag":"missing_scope","required_scope":"files.content.write"}}"""),
            )
            val missingScope = runCatching { scopedProvider.ensureCollection("") }.exceptionOrNull()
            assertEquals(true, missingScope is SyncException.AuthenticationFailed)
            assertEquals(true, missingScope?.message?.contains("click Submit"))
        }
    }

    @Test
    fun `redirect sign-in sends state and the same redirect URI when exchanging the code`() = runTest {
        val verifier = DropboxAuthorization.createVerifier()
        val state = DropboxAuthorization.createState()
        assertNotEquals(state, DropboxAuthorization.createState())
        val redirect = "feyrelcalendar://oauth/dropbox"
        val link = DropboxAuthorization.consentUrl("app-key", verifier, redirect, state).toHttpUrl()
        assertEquals(redirect, link.queryParameter("redirect_uri"))
        assertEquals(state, link.queryParameter("state"))

        MockWebServer().use { server ->
            val base = server.url("/")
            val provider = DropboxStorageProvider("app-key", "", apiBase = base, contentBase = base)
            server.enqueue(MockResponse().setBody("""{"access_token":"a","refresh_token":"r"}"""))
            assertEquals("r", provider.exchangeCode("code", verifier, redirect))
            val form = server.takeRequest().body.readUtf8()
            assertTrue(form.contains("redirect_uri=feyrelcalendar%3A%2F%2Foauth%2Fdropbox"))

            // An empty folder stores the vault at the root of the app folder.
            server.enqueue(MockResponse().setBody("""{"rev":"v1"}"""))
            provider.putIfAbsent("vault.json", byteArrayOf(1))
            val args = Json.parseToJsonElement(requireNotNull(server.takeRequest().getHeader("Dropbox-API-Arg"))).jsonObject
            assertEquals("/vault.json", args.getValue("path").jsonPrimitive.content)
        }
    }

    @Test
    fun `rejects invalid Dropbox app keys containing whitespace`() {
        val verifier = DropboxAuthorization.createVerifier()
        val error = runCatching { DropboxAuthorization.consentUrl("bad key", verifier) }.exceptionOrNull()
        assertEquals(true, error is IllegalArgumentException)
    }
}

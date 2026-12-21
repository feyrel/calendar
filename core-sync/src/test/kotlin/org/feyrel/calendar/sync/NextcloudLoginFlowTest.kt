package org.feyrel.calendar.sync

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextcloudLoginFlowTest {
    private val secureFlow = NextcloudLoginFlow(OkHttpClient())

    @Test
    fun `normalizes typed server addresses to HTTPS`() {
        assertEquals("https://cloud.example.com/", secureFlow.normalizeServerUrl(" cloud.example.com ").toString())
        assertEquals("https://cloud.example.com/", secureFlow.normalizeServerUrl("https://cloud.example.com/").toString())
        assertEquals("https://example.com/nextcloud", secureFlow.normalizeServerUrl("example.com/nextcloud/").toString())
        assertEquals(
            "https://cloud.example.com/",
            secureFlow.normalizeServerUrl("https://cloud.example.com/index.php/apps/files/?dir=/").toString(),
        )
        assertEquals(
            "https://cloud.example.com/",
            secureFlow.normalizeServerUrl("https://cloud.example.com/remote.php/dav/files/alice/").toString(),
        )
    }

    @Test
    fun `rejects plaintext HTTP and blank addresses`() {
        assertTrue(runCatching { secureFlow.normalizeServerUrl("http://cloud.example.com") }.exceptionOrNull() is SyncException.InsecureTransport)
        assertTrue(runCatching { secureFlow.normalizeServerUrl("  ") }.exceptionOrNull() is SyncException.ServerError)
    }

    @Test
    fun `login flow waits for approval and returns an app password`() = runTest {
        MockWebServer().use { server ->
            val flow = NextcloudLoginFlow(OkHttpClient(), allowInsecureHttp = true)
            val base = server.url("/")
            val pollUrl = server.url("/login/v2/poll")
            server.enqueue(
                MockResponse().setBody(
                    """{"poll":{"token":"secret-token","endpoint":"$pollUrl"},"login":"${server.url("/login/v2/flow/abc")}"}""",
                ),
            )
            val session = flow.start(flow.normalizeServerUrl(base.toString()))
            val startRequest = server.takeRequest()
            assertEquals("POST", startRequest.method)
            assertEquals("/index.php/login/v2", startRequest.path)
            assertEquals("Feyrel Calendar", startRequest.getHeader("User-Agent"))
            assertTrue(session.loginUrl.endsWith("/login/v2/flow/abc"))

            server.enqueue(MockResponse().setResponseCode(404))
            assertNull(flow.poll(session))
            assertEquals("token=secret-token", server.takeRequest().body.readUtf8())

            server.enqueue(
                MockResponse().setBody(
                    """{"server":"${base.toString().trimEnd('/')}","loginName":"alice smith","appPassword":"app-pass"}""",
                ),
            )
            val credentials = requireNotNull(flow.poll(session))
            assertEquals("alice smith", credentials.loginName)
            assertEquals("app-pass", credentials.appPassword)
            assertFalse(credentials.toString().contains("app-pass"))
        }
    }

    @Test
    fun `secure flow refuses an HTTP poll endpoint`() = runTest {
        MockWebServer().use { server ->
            val session = NextcloudLoginSession("https://cloud.example.com/login", server.url("/poll").toString(), "t")
            val error = runCatching { secureFlow.poll(session) }.exceptionOrNull()
            assertTrue(error is SyncException.InsecureTransport)
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun `builds the WebDAV files address with an encoded login name`() {
        val url = NextcloudLoginFlow.webDavBaseUrl(
            NextcloudCredentials("https://cloud.example.com/nextcloud", "alice smith", "p"),
        )
        assertEquals("https://cloud.example.com/nextcloud/remote.php/dav/files/alice%20smith/", url)
    }
}

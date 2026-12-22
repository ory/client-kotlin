package sh.ory.oryclient.internal.network

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.internal.dto.DeviceAuthnLoginBody
import sh.ory.oryclient.support.Fixtures

class OkHttpHttpClientTest {

    private val server = MockWebServer()
    private val otherOrigin = MockWebServer()

    @AfterTest
    fun tearDown() {
        server.close()
        otherOrigin.close()
        installationIdDirectory.deleteRecursively()
    }

    private val installationIdDirectory = Files.createTempDirectory("ory-installation-id").toFile()
    private val installationIdFile = File(installationIdDirectory, "installation-id")
    private val clientIdentification = ClientIdentification.headerValue(androidRelease = "16")

    private fun client(
        baseClient: OkHttpClient? = null,
        basePath: String = "/",
        installationIdStore: InstallationIdStore? = InstallationIdStore { installationIdFile },
    ): OkHttpHttpClient {
        server.start()
        return OkHttpHttpClient(server.url(basePath), baseClient, clientIdentification, installationIdStore)
    }

    private fun enqueueLoginFlow() {
        server.enqueue(MockResponse(code = 200, body = Fixtures.load("login-flow")))
    }

    @Test
    fun `resolves paths against the base URL and seeds Accept`() = runTest {
        val transport = client()
        enqueueLoginFlow()

        val response = transport.send(FrontendRequests.createLoginFlow())

        assertEquals(200, response.status)
        val recorded = server.takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals("/self-service/login/api", recorded.url.encodedPath)
        assertEquals("application/json", recorded.headers["Accept"])
        assertNull(recorded.headers["Content-Type"], "a GET carries no Content-Type")
        assertEquals(installationIdFile.readText(), recorded.headers["Ory-Client-Installation-Id"])
        assertEquals(clientIdentification, recorded.headers["Ory-Client"])
    }

    @Test
    fun `every request carries the Ory-Client header next to the installation ID`() = runTest {
        // Given requests with and without a session, device authentication among them
        val transport = client()
        val deviceLogin = DeviceAuthnLoginBody(method = "deviceauthn", clientKeyId = "key-1", signature = "c2ln")
        val requests = listOf(
            FrontendRequests.createLoginFlow(),
            FrontendRequests.whoami("token-1"),
            FrontendRequests.submitDeviceLogin(server.url("/self-service/login?flow=x"), deviceLogin, sessionToken = null),
            FrontendRequests.submitDeviceLogin(server.url("/self-service/login?flow=x"), deviceLogin, "token-1"),
            FrontendRequests.nativeLogout("token-1"),
        )

        for (request in requests) {
            server.enqueue(MockResponse(code = 204))

            // When
            transport.send(request)

            // Then
            val recorded = server.takeRequest()
            assertEquals(clientIdentification, recorded.headers["Ory-Client"], "${recorded.method} ${recorded.url}")
            assertEquals(installationIdFile.readText(), recorded.headers["Ory-Client-Installation-Id"])
        }
    }

    @Test
    fun `sends no installation ID when the app turns it off`() = runTest {
        val transport = client(installationIdStore = null)
        enqueueLoginFlow()

        transport.send(FrontendRequests.createLoginFlow())

        assertNull(server.takeRequest().headers["Ory-Client-Installation-Id"])
    }

    @Test
    fun `keeps a base URL path prefix when resolving`() = runTest {
        val transport = client(basePath = "/prefix/")
        enqueueLoginFlow()

        transport.send(FrontendRequests.createLoginFlow())

        assertEquals("/prefix/self-service/login/api", server.takeRequest().url.encodedPath)
    }

    @Test
    fun `posts the JSON body with a JSON content type`() = runTest {
        val transport = client()
        server.enqueue(MockResponse(code = 200, body = Fixtures.load("successful-login")))

        transport.send(
            FrontendRequests.submitLogin(
                actionUrl = server.url("/self-service/login?flow=x"),
                fields = mapOf("method" to "password", "identifier" to "user@example.com"),
                sessionToken = null,
            ),
        )

        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertTrue(recorded.headers["Content-Type"]!!.startsWith("application/json"))
        assertEquals(
            """{"method":"password","identifier":"user@example.com"}""",
            recorded.body!!.utf8(),
        )
    }

    @Test
    fun `applies the session token header`() = runTest {
        val transport = client()
        server.enqueue(MockResponse(code = 200, body = Fixtures.load("session")))

        transport.send(FrontendRequests.whoami("token-1"))

        assertEquals("token-1", server.takeRequest().headers["X-Session-Token"])
    }

    @Test
    fun `user interceptors never see the token and cannot clobber the header`() = runTest {
        var tokenSeenByUserInterceptor: String? = "sentinel"
        var clientSeenByUserInterceptor: String? = null
        val meddling = Interceptor { chain ->
            tokenSeenByUserInterceptor = chain.request().header("X-Session-Token")
            clientSeenByUserInterceptor = chain.request().header("Ory-Client")
            chain.proceed(
                chain.request().newBuilder()
                    .header("X-Session-Token", "attacker")
                    .header("X-App-Header", "kept")
                    .build(),
            )
        }
        val transport = client(baseClient = OkHttpClient.Builder().addInterceptor(meddling).build())
        server.enqueue(MockResponse(code = 200, body = Fixtures.load("session")))

        transport.send(FrontendRequests.whoami("real-token"))

        val recorded = server.takeRequest()
        assertNull(tokenSeenByUserInterceptor)
        assertEquals(clientIdentification, clientSeenByUserInterceptor)
        assertEquals("real-token", recorded.headers["X-Session-Token"])
        assertEquals("kept", recorded.headers["X-App-Header"])
    }

    @Test
    fun `user network interceptors never see the token either`() = runTest {
        var tokenSeenByNetworkInterceptor: String? = "sentinel"
        val observing = Interceptor { chain ->
            tokenSeenByNetworkInterceptor = chain.request().header("X-Session-Token")
            chain.proceed(chain.request())
        }
        val transport = client(baseClient = OkHttpClient.Builder().addNetworkInterceptor(observing).build())
        server.enqueue(MockResponse(code = 200, body = Fixtures.load("session")))

        transport.send(FrontendRequests.whoami("real-token"))

        assertNull(tokenSeenByNetworkInterceptor)
        assertEquals("real-token", server.takeRequest().headers["X-Session-Token"])
    }

    @Test
    fun `refuses to send a session token outside the project origin`() = runTest {
        val transport = client()
        otherOrigin.start()

        assertFailsWith<OryClientException.UnexpectedResponse> {
            transport.send(
                FrontendRequests.submitSettings(
                    actionUrl = otherOrigin.url("/self-service/settings?flow=x"),
                    fields = mapOf("method" to "password"),
                    sessionToken = "real-token",
                ),
            )
        }
        assertEquals(0, otherOrigin.requestCount)
    }

    @Test
    fun `refuses a session token for a different scheme on the project host`() = runTest {
        val transport = client()
        val httpsSameHost = server.url("/x").newBuilder().scheme("https").build()

        assertFailsWith<OryClientException.UnexpectedResponse> {
            transport.send(FrontendRequests.submitSettings(httpsSameHost, emptyMap(), sessionToken = "real-token"))
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `an unauthenticated request may target another origin`() = runTest {
        val transport = client()
        otherOrigin.start()
        otherOrigin.enqueue(MockResponse(code = 200, body = Fixtures.load("successful-login")))

        transport.send(
            FrontendRequests.submitLogin(otherOrigin.url("/self-service/login?flow=x"), emptyMap(), sessionToken = null),
        )

        assertEquals(1, otherOrigin.requestCount)
        val recorded = otherOrigin.takeRequest()
        assertNull(recorded.headers["Ory-Client-Installation-Id"])
        assertEquals(clientIdentification, recorded.headers["Ory-Client"])
    }

    @Test
    fun `the session token is not forwarded across a redirect to another origin`() = runTest {
        val transport = client()
        otherOrigin.start()
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", otherOrigin.url("/sessions/whoami").toString())
                .build(),
        )
        otherOrigin.enqueue(MockResponse(code = 200, body = Fixtures.load("session")))

        transport.send(FrontendRequests.whoami("real-token"))

        val projectRequest = server.takeRequest()
        val redirected = otherOrigin.takeRequest()
        assertEquals("real-token", projectRequest.headers["X-Session-Token"])
        assertNull(redirected.headers["X-Session-Token"])
        assertEquals(installationIdFile.readText(), projectRequest.headers["Ory-Client-Installation-Id"])
        assertNull(redirected.headers["Ory-Client-Installation-Id"])
        assertEquals(clientIdentification, projectRequest.headers["Ory-Client"])
        assertEquals(clientIdentification, redirected.headers["Ory-Client"])
    }

    @Test
    fun `the session token follows a redirect within the project origin`() = runTest {
        val transport = client()
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", server.url("/sessions/whoami?again").toString())
                .build(),
        )
        server.enqueue(MockResponse(code = 200, body = Fixtures.load("session")))

        transport.send(FrontendRequests.whoami("real-token"))

        server.takeRequest()
        assertEquals("real-token", server.takeRequest().headers["X-Session-Token"])
    }

    @Test
    fun `cookies are never sent, even with a cookie jar on the base client`() = runTest {
        val jar = object : CookieJar {
            private var cookies = emptyList<Cookie>()
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                this.cookies = cookies
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> = cookies
        }
        val transport = client(baseClient = OkHttpClient.Builder().cookieJar(jar).build())
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(Fixtures.load("login-flow"))
                .addHeader("Set-Cookie", "__cf_bm=tracker; Path=/")
                .build(),
        )
        enqueueLoginFlow()

        transport.send(FrontendRequests.createLoginFlow())
        transport.send(FrontendRequests.createLoginFlow())

        server.takeRequest()
        assertNull(server.takeRequest().headers["Cookie"])
    }

    @Test
    fun `DELETE carries the logout body`() = runTest {
        val transport = client()
        server.enqueue(MockResponse(code = 204))

        transport.send(FrontendRequests.nativeLogout("token-1"))

        val recorded = server.takeRequest()
        assertEquals("DELETE", recorded.method)
        assertEquals("""{"session_token":"token-1"}""", recorded.body!!.utf8())
    }

    @Test
    fun `transport failures map to Network`() = runTest {
        val transport = client()
        server.close()

        assertFailsWith<OryClientException.Network> {
            transport.send(FrontendRequests.createLoginFlow())
        }
    }

    @Test
    fun `a connection dropped during the body read maps to Network`() = runTest {
        val transport = client()
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(Fixtures.load("login-flow"))
                .onResponseBody(SocketEffect.ShutdownConnection)
                .build(),
        )

        assertFailsWith<OryClientException.Network> {
            transport.send(FrontendRequests.createLoginFlow())
        }
    }

    @Test
    fun `response headers are exposed lowercased`() = runTest {
        val transport = client()
        server.enqueue(
            MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", "30")
                .build(),
        )

        val response = transport.send(FrontendRequests.createLoginFlow())

        assertEquals("30", response.headers["retry-after"])
    }

    @Test
    fun `a body over the size limit fails instead of being read into memory`() = runTest {
        server.start()
        val transport = OkHttpHttpClient(server.url("/"), baseClient = null, clientIdentification, maxResponseBytes = 16)
        server.enqueue(MockResponse(code = 200, body = Fixtures.load("login-flow")))

        assertFailsWith<OryClientException.UnexpectedResponse> {
            transport.send(FrontendRequests.createLoginFlow())
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
    @Test
    fun `reads the response body off the main thread when called from Dispatchers Main`() = runTest {
        // Given a main dispatcher on its own thread and a body that arrives in many chunks.
        val mainContext = newSingleThreadContext("test-main")
        Dispatchers.setMain(mainContext)
        try {
            val mainThread = withContext(mainContext) { Thread.currentThread() }
            val bodyReadThreads = mutableListOf<Thread>()
            val transport = client(
                OkHttpClient.Builder()
                    .eventListener(
                        object : EventListener() {
                            override fun responseBodyEnd(call: Call, byteCount: Long) {
                                synchronized(bodyReadThreads) { bodyReadThreads += Thread.currentThread() }
                            }
                        },
                    )
                    .build(),
            )
            val body = """{"padding":"${"x".repeat(64 * 1024)}"}"""
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(body)
                    .throttleBody(8 * 1024, 5, TimeUnit.MILLISECONDS)
                    .build(),
            )

            // When the request is sent from the main dispatcher.
            val response = withContext(Dispatchers.Main) { transport.send(FrontendRequests.createLoginFlow()) }

            // Then the body is complete and was read on another thread.
            assertEquals(body, response.body)
            assertEquals(1, bodyReadThreads.size)
            assertNotEquals(mainThread, bodyReadThreads.single())
        } finally {
            Dispatchers.resetMain()
            mainContext.close()
        }
    }

    @Test
    fun `cancelling the coroutine cancels the HTTP call`() = runTest {
        // Given a server that holds back the response headers.
        val canceled = CountDownLatch(1)
        val transport = client(
            OkHttpClient.Builder()
                .eventListener(
                    object : EventListener() {
                        override fun canceled(call: Call) {
                            canceled.countDown()
                        }
                    },
                )
                .build(),
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .headersDelay(10, TimeUnit.SECONDS)
                .body(Fixtures.load("login-flow"))
                .build(),
        )
        var failure: Throwable? = null
        val job = launch(Dispatchers.Default) {
            try {
                transport.send(FrontendRequests.createLoginFlow())
            } catch (e: Throwable) {
                failure = e
                throw e
            }
        }
        server.takeRequest()

        // When the coroutine is cancelled.
        job.cancelAndJoin()

        // Then the call is cancelled and the coroutine ends with a cancellation, not a network error.
        assertTrue(canceled.await(5, TimeUnit.SECONDS), "the OkHttp call is cancelled")
        assertTrue(failure is kotlinx.coroutines.CancellationException, "got $failure")
    }
}

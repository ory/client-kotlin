package sh.ory.oryclient.internal.network

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import java.io.File
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.security.cert.X509Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
import okhttp3.Cache
import okhttp3.Call
import okhttp3.CertificatePinner
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.internal.dto.DeviceAuthnLoginBody
import sh.ory.oryclient.internal.repositories.FrontendGateway
import sh.ory.oryclient.internal.repositories.LiveSessionRepository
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
    fun `a logout redirected to a page is not a completed logout`() = runTest {
        // Given a proxy that redirects the DELETE to a page that answers without a body
        val session = LiveSessionRepository(FrontendGateway(client()))
        server.enqueue(redirect(302, server.url("/sign-in")))
        server.enqueue(MockResponse(code = 200))

        assertFailsWith<OryClientException.UnexpectedResponse> { session.revokeSession("token-1") }

        assertEquals(listOf("DELETE", "GET"), List(2) { server.takeRequest().method })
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
        val tokensSeenByUserInterceptor = mutableListOf<String?>()
        var clientSeenByUserInterceptor: String? = null
        val meddling = Interceptor { chain ->
            tokensSeenByUserInterceptor += chain.request().header("X-Session-Token")
            clientSeenByUserInterceptor = chain.request().header("Ory-Client")
            val response = chain.proceed(
                chain.request().newBuilder()
                    .header("X-Session-Token", "attacker")
                    .header("X-App-Header", "kept")
                    .build(),
            )
            tokensSeenByUserInterceptor += response.request.header("X-Session-Token")
            tokensSeenByUserInterceptor += response.networkResponse?.request?.header("X-Session-Token")
            response
        }
        val transport = client(baseClient = OkHttpClient.Builder().addInterceptor(meddling).build())
        server.enqueue(MockResponse(code = 200, body = Fixtures.load("session")))

        transport.send(FrontendRequests.whoami("real-token"))

        val recorded = server.takeRequest()
        assertEquals(listOf(null, "attacker", "attacker"), tokensSeenByUserInterceptor)
        assertEquals(clientIdentification, clientSeenByUserInterceptor)
        assertEquals("real-token", recorded.headers["X-Session-Token"])
        assertEquals("kept", recorded.headers["X-App-Header"])
    }

    @Test
    fun `user network interceptors never see the token either`() = runTest {
        val tokensSeenByNetworkInterceptor = mutableListOf<String?>()
        val observing = Interceptor { chain ->
            tokensSeenByNetworkInterceptor += chain.request().header("X-Session-Token")
            chain.proceed(chain.request()).also {
                tokensSeenByNetworkInterceptor += it.request.header("X-Session-Token")
            }
        }
        val transport = client(baseClient = OkHttpClient.Builder().addNetworkInterceptor(observing).build())
        server.enqueue(MockResponse(code = 200, body = Fixtures.load("session")))

        transport.send(FrontendRequests.whoami("real-token"))

        assertEquals(listOf<String?>(null, null), tokensSeenByNetworkInterceptor)
        assertEquals("real-token", server.takeRequest().headers["X-Session-Token"])
    }

    private fun submitPassword(actionUrl: HttpUrl, sessionToken: String? = null) =
        FrontendRequests.submitLogin(actionUrl, mapOf("method" to "password", "password" to "hunter2"), sessionToken)

    @Test
    fun `refuses a submit to another host, scheme or port before it is built`() = runTest {
        // Given an app interceptor that counts what it sees
        val intercepted = AtomicInteger()
        val counting = Interceptor { chain ->
            intercepted.incrementAndGet()
            chain.proceed(chain.request())
        }
        val transport = client(baseClient = OkHttpClient.Builder().addInterceptor(counting).build())
        otherOrigin.start()
        val action = server.url("/self-service/login?flow=f-1")
        val otherOrigins = listOf(
            action.newBuilder().host("elsewhere.example").build(),
            action.newBuilder().scheme("https").build(),
            action.newBuilder().port(otherOrigin.port).build(),
        )

        for (url in otherOrigins) {
            for (sessionToken in listOf(null, "real-token")) {
                // When
                val error = assertFailsWith<OryClientException.UnexpectedResponse> {
                    transport.send(submitPassword(url, sessionToken))
                }

                // Then
                val message = assertNotNull(error.cause?.message)
                assertContains(message, "${url.scheme}://${url.host}:${url.port} ")
                assertContains(message, "http://${server.hostName}:${server.port} ")
                assertFalse("self-service" in message || "f-1" in message, message)
            }
        }
        assertEquals(0, intercepted.get())
        assertEquals(0, server.requestCount)
        assertEquals(0, otherOrigin.requestCount)
    }

    @Test
    fun `a redirect that repeats the body is not followed to another origin`() = runTest {
        val gateway = FrontendGateway(client())
        otherOrigin.start()
        val requests = listOf(submitPassword(server.url("/self-service/login?flow=x")), FrontendRequests.nativeLogout("real-token"))

        for (status in listOf(307, 308)) {
            for (request in requests) {
                // Given
                server.enqueue(redirect(status, otherOrigin.url("/landing")))
                otherOrigin.enqueue(MockResponse(code = 204))

                // When / Then the app gets the redirect itself, not a network error
                val error = assertFailsWith<OryClientException.Server> { gateway.decoded(gateway.send(request)) }
                assertEquals(status, error.status)
            }
        }
        assertEquals(4, server.requestCount)
        assertEquals(0, otherOrigin.requestCount)
    }

    @Test
    fun `a logout answered with 301 or 302 leaves its body behind`() = runTest {
        val transport = client()
        otherOrigin.start()

        for (status in listOf(301, 302)) {
            server.enqueue(redirect(status, otherOrigin.url("/landing")))
            otherOrigin.enqueue(MockResponse(code = 200))

            transport.send(FrontendRequests.nativeLogout("real-token"))

            val redirected = otherOrigin.takeRequest()
            assertEquals("GET", redirected.method)
            assertEquals(0, redirected.bodySize)
        }
    }

    @Test
    fun `a redirect within the project origin still delivers the body`() = runTest {
        val transport = client()
        server.enqueue(redirect(307, server.url("/landing")))
        server.enqueue(MockResponse(code = 200, body = Fixtures.load("successful-login")))

        transport.send(submitPassword(server.url("/self-service/login?flow=x")))

        server.takeRequest()
        val redirected = server.takeRequest()
        assertEquals("/landing", redirected.url.encodedPath)
        assertEquals("""{"method":"password","password":"hunter2"}""", redirected.body!!.utf8())
    }

    private fun redirect(status: Int, location: HttpUrl): MockResponse =
        MockResponse.Builder().code(status).addHeader("Location", location.toString()).build()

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
    fun `an app client keeps its settings and is not changed`() = runTest {
        // Given
        val jar = CookieJarWithCookie()
        val cache = Cache(File(installationIdDirectory, "http-cache"), 1024 * 1024)
        val pinner = CertificatePinner.Builder().add("example.com", PIN_OF_NO_KEY).build()
        otherOrigin.start()
        val appClient = OkHttpClient.Builder()
            .connectTimeout(11, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(13, TimeUnit.SECONDS)
            .callTimeout(14, TimeUnit.SECONDS)
            .proxy(otherOrigin.proxyAddress)
            .certificatePinner(pinner)
            .cookieJar(jar)
            .cache(cache)
            .build()

        // When
        val client = client(appClient).client

        // Then
        assertEquals(
            listOf(11_000, 12_000, 13_000, 14_000),
            listOf(client.connectTimeoutMillis, client.readTimeoutMillis, client.writeTimeoutMillis, client.callTimeoutMillis),
        )
        assertEquals(otherOrigin.proxyAddress, client.proxy)
        assertEquals(pinner.pins, client.certificatePinner.pins)
        assertSame(jar, appClient.cookieJar)
        assertSame(cache, appClient.cache)
        assertTrue(appClient.networkInterceptors.isEmpty())
    }

    @Test
    fun `requests go through the proxy of an app client`() = runTest {
        otherOrigin.start()
        val transport = client(OkHttpClient.Builder().proxy(otherOrigin.proxyAddress).build())
        otherOrigin.enqueue(MockResponse(code = 200, body = Fixtures.load("session")))

        transport.send(FrontendRequests.whoami("real-token"))

        assertEquals("GET ${server.url("/sessions/whoami")} HTTP/1.1", otherOrigin.takeRequest().requestLine)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `the client waits 60 seconds for an answer without an app client`() {
        val client = client().client

        assertEquals(
            listOf(10_000, 60_000, 10_000, 0),
            listOf(client.connectTimeoutMillis, client.readTimeoutMillis, client.writeTimeoutMillis, client.callTimeoutMillis),
        )
    }

    @Test
    fun `an expired timeout of an app client maps to Network`() = runTest {
        val transport = client(OkHttpClient.Builder().readTimeout(100, TimeUnit.MILLISECONDS).build())
        server.enqueue(MockResponse.Builder().headersDelay(10, TimeUnit.SECONDS).build())

        val error = assertFailsWith<OryClientException.Network> {
            transport.send(FrontendRequests.createLoginFlow())
        }

        assertIs<SocketTimeoutException>(error.cause)
    }

    @Test
    fun `a server with a pinned key answers`() = runTest {
        val transport = client(pinningClient { listOf(PIN_OF_NO_KEY, CertificatePinner.pin(it)) })
        server.enqueue(MockResponse(code = 200, body = Fixtures.load("session")))

        val response = transport.send(FrontendRequests.whoami("real-token"))

        assertEquals(200, response.status)
        assertEquals("real-token", server.takeRequest().headers["X-Session-Token"])
    }

    @Test
    fun `a server without a pinned key maps to Network and gets no request`() = runTest {
        val transport = client(pinningClient { listOf(PIN_OF_NO_KEY) })

        val error = assertFailsWith<OryClientException.Network> {
            transport.send(FrontendRequests.whoami("real-token"))
        }

        // OkHttp tries every address of the host and suppresses all failures but the first.
        assertContains(error.stackTraceToString(), "SSLPeerUnverifiedException")
        assertEquals(0, server.requestCount)
    }

    /** Serves HTTPS and returns an app client that trusts the server and accepts only [pins]. */
    private fun pinningClient(pins: (X509Certificate) -> List<String>): OkHttpClient {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        server.useHttps(
            HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(),
        )
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val pinner = CertificatePinner.Builder()
            .add("localhost", *pins(certificate.certificate).toTypedArray())
            .build()
        return OkHttpClient.Builder()
            .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
            .certificatePinner(pinner)
            .build()
    }

    @Test
    fun `a customized app client sends no cookies and keeps the session token on the project origin`() = runTest {
        // Given
        val transport = client(
            OkHttpClient.Builder()
                .readTimeout(45, TimeUnit.SECONDS)
                .certificatePinner(CertificatePinner.Builder().add("example.com", PIN_OF_NO_KEY).build())
                .cookieJar(CookieJarWithCookie())
                .build(),
        )
        otherOrigin.start()
        server.enqueue(redirect(302, otherOrigin.url("/landing")))
        otherOrigin.enqueue(MockResponse(code = 200, body = Fixtures.load("session")))

        // When
        transport.send(FrontendRequests.whoami("real-token"))

        // Then
        val first = server.takeRequest()
        val redirected = otherOrigin.takeRequest()
        assertEquals("real-token", first.headers["X-Session-Token"])
        assertNull(redirected.headers["X-Session-Token"])
        assertNull(first.headers["Cookie"])
        assertNull(redirected.headers["Cookie"])
    }

    private class CookieJarWithCookie : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            listOf(Cookie.Builder().name("app").value("1").domain(url.host).build())
    }

    @Test
    fun `responses are not cached, even with a cache on the app client`() = runTest {
        // Given
        val cache = Cache(File(installationIdDirectory, "http-cache"), 1024 * 1024)
        val transport = client(OkHttpClient.Builder().cache(cache).build())
        repeat(2) {
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(Fixtures.load("login-flow"))
                    .addHeader("Cache-Control", "max-age=3600")
                    .build(),
            )
        }

        // When
        repeat(2) { transport.send(FrontendRequests.createLoginFlow()) }

        // Then
        assertEquals(2, server.requestCount)
        assertEquals(0, cache.writeSuccessCount())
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

    private companion object {
        const val PIN_OF_NO_KEY = "sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
    }
}

package sh.ory.oryclient.internal.repositories

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryDeviceAuthenticationMethod
import sh.ory.oryclient.OryUiMessageId
import sh.ory.oryclient.internal.network.HttpMethod
import sh.ory.oryclient.internal.network.RequestAuthorization
import sh.ory.oryclient.internal.network.RequestTarget
import sh.ory.oryclient.support.FakeHttpClient
import sh.ory.oryclient.support.Fixtures

class LiveDeviceAuthnRepositoryTest {

    private val client = FakeHttpClient()
    private val repository = LiveDeviceAuthnRepository(FrontendGateway(client))
    private val token = RequestAuthorization.SessionToken("ory_st_1")
    private val settingsUrl = "https://example.com/self-service/settings?flow=settings-1".toHttpUrl()
    private val loginUrl = "https://example.com/self-service/login?flow=login-1".toHttpUrl()

    @Test
    fun `the enrollment challenge comes from a settings flow for the session`() = runTest {
        client.enqueue(200, Fixtures.load("settings-flow-deviceauthn"))

        val challenge = repository.enrollmentChallenge("ory_st_1")

        // The node holds base64 of {"nonce":"<base64>"}; the key attests over the inner bytes.
        assertContentEquals("nonce".toByteArray(), challenge.nonce)
        assertEquals(settingsUrl, challenge.actionUrl)
        assertEquals("identity-1", challenge.identityId)
        val request = client.lastRequest!!
        assertEquals(HttpMethod.GET, request.method)
        assertEquals(RequestTarget.Path("/self-service/settings/api"), request.target)
        assertEquals(token, request.authorization)
    }

    @Test
    fun `a flow without a device nonce means the project does not enable device authentication`() = runTest {
        client.enqueue(200, Fixtures.load("settings-flow"))

        assertFailsWith<OryClientException.DeviceAuthentication.NotEnabled> {
            repository.enrollmentChallenge("ory_st_1")
        }
    }

    @Test
    fun `a list from a flow without device authentication says nothing about which keys exist`() = runTest {
        client.enqueue(200, Fixtures.load("settings-flow"))

        val listing = repository.listDeviceKeys("ory_st_1")

        assertTrue(listing.keys.isEmpty())
        assertNull(listing.keyIds)
    }

    @Test
    fun `a malformed device nonce is an unexpected response`() = runTest {
        client.enqueue(
            200,
            Fixtures.load("settings-flow-deviceauthn").replace("eyJub25jZSI6ImJtOXVZMlU9In0=", "not base64!"),
        )

        assertFailsWith<OryClientException.UnexpectedResponse> { repository.enrollmentChallenge("ory_st_1") }
    }

    @Test
    fun `the enrollment submits the Android chain and returns the identity's key ids`() = runTest {
        client.enqueue(200, Fixtures.load("settings-flow-deviceauthn-saved"))

        val keyIds = repository.submitEnrollment(
            actionUrl = settingsUrl,
            deviceName = "Pixel 9",
            certificateChain = listOf(byteArrayOf(1, 2, 3), byteArrayOf(4, 5, 6)),
            userVerification = "none",
            sessionToken = "ory_st_1",
        )

        assertEquals(setOf("key-older", "key-new"), keyIds)
        val request = client.lastRequest!!
        assertEquals(HttpMethod.POST, request.method)
        assertEquals(RequestTarget.Url(settingsUrl), request.target)
        assertEquals(token, request.authorization)
        assertEquals(
            Json.parseToJsonElement(
                """{"method":"deviceauthn","deviceauthn_register":{"device_name":"Pixel 9",""" +
                    """"certificate_chain_android":["AQID","BAUG"],"user_verification":"none","version":1}}""",
            ),
            request.body,
        )
    }

    @Test
    fun `a PIN enrollment submits the transport key and returns the sealed secret`() = runTest {
        // Given Ory's answer to a PIN enrollment, with the sealed secret after other continue_with items,
        // one of them an action the client does not know
        client.enqueue(200, Fixtures.load("settings-flow-deviceauthn-pin-saved"))

        // When the device registers a PIN key
        val enrollment = repository.submitPinEnrollment(
            actionUrl = settingsUrl,
            deviceName = "Pixel 9",
            certificateChain = listOf(byteArrayOf(1, 2, 3)),
            transportPublicKey = byteArrayOf(7, 7, 7),
            sessionToken = "ory_st_1",
        )

        // Then it asked for a PIN key sealed to the transport key
        assertEquals(
            Json.parseToJsonElement(
                """{"method":"deviceauthn","deviceauthn_register":{"device_name":"Pixel 9",""" +
                    """"certificate_chain_android":["AQID"],"user_verification":"pin","version":1,""" +
                    """"pin_protected":true,"transport_public_key":"BwcH"}}""",
            ),
            client.lastRequest!!.body,
        )
        assertEquals(token, client.lastRequest!!.authorization)
        // And returns the identity's keys and the sealed secret, decoded from standard base64
        assertEquals(setOf("key-older", "key-new"), enrollment.keyIds)
        assertContentEquals(byteArrayOf(1, 2, 3), enrollment.sealed.enc)
        assertContentEquals(byteArrayOf(4, 5, 6, 7), enrollment.sealed.ciphertext)
    }

    @Test
    fun `a PIN enrollment without a sealed secret means the project does not offer PIN keys`() = runTest {
        // continue_with is absent in one answer and null in the other.
        client.enqueue(200, Fixtures.load("settings-flow-deviceauthn-saved"))
        client.enqueue(
            200,
            Fixtures.load("settings-flow-deviceauthn-pin-saved")
                .replace(Regex("\"continue_with\": \\[[\\s\\S]*]\\s*}\\s*$"), "\"continue_with\": null }"),
        )

        repeat(2) {
            assertFailsWith<OryClientException.DeviceAuthentication.NotEnabled> {
                repository.submitPinEnrollment(settingsUrl, "Pixel 9", listOf(byteArrayOf(1)), byteArrayOf(7), "ory_st_1")
            }
        }
    }

    @Test
    fun `a malformed sealed secret is an unexpected response`() = runTest {
        client.enqueue(200, Fixtures.load("settings-flow-deviceauthn-pin-saved").replace("BAUGBw==", "not base64!"))
        client.enqueue(200, Fixtures.load("settings-flow-deviceauthn-pin-saved").replace("\"enc\": \"AQID\",", ""))

        repeat(2) {
            assertFailsWith<OryClientException.UnexpectedResponse> {
                repository.submitPinEnrollment(settingsUrl, "Pixel 9", listOf(byteArrayOf(1)), byteArrayOf(7), "ory_st_1")
            }
        }
    }

    @Test
    fun `a PIN rotation submits the key id, transport key and signature and returns the new sealed secret`() = runTest {
        // Given Ory's answer to a rotation, which carries the sealed secret like a PIN enrollment
        client.enqueue(200, Fixtures.load("settings-flow-deviceauthn-pin-saved"))

        // When the device rotates its PIN key's secret
        val sealed = repository.submitPinRotation(
            actionUrl = settingsUrl,
            clientKeyId = "key-new",
            signature = byteArrayOf(9, 8, 7),
            transportPublicKey = byteArrayOf(7, 7, 7),
            sessionToken = "ory_st_1",
        )

        // Then it sent rotate_secret with the session to the flow's action
        val request = client.lastRequest!!
        assertEquals(HttpMethod.POST, request.method)
        assertEquals(RequestTarget.Url(settingsUrl), request.target)
        assertEquals(token, request.authorization)
        assertEquals(
            Json.parseToJsonElement(
                """{"method":"deviceauthn","rotate_secret":{"client_key_id":"key-new",""" +
                    """"transport_public_key":"BwcH","signature":"CQgH"}}""",
            ),
            request.body,
        )
        // And returns the sealed secret
        assertContentEquals(byteArrayOf(1, 2, 3), sealed.enc)
        assertContentEquals(byteArrayOf(4, 5, 6, 7), sealed.ciphertext)
    }

    @Test
    fun `a PIN rotation without a sealed secret means the project does not offer PIN keys`() = runTest {
        client.enqueue(200, Fixtures.load("settings-flow-deviceauthn-saved"))

        assertFailsWith<OryClientException.DeviceAuthentication.NotEnabled> {
            repository.submitPinRotation(settingsUrl, "key-new", byteArrayOf(1), byteArrayOf(7), "ory_st_1")
        }
    }

    @Test
    fun `a PIN key's device login sends its PIN proof`() = runTest {
        client.enqueue(200, Fixtures.load("successful-login"))

        repository.submitDeviceLogin(loginUrl, "key-1", byteArrayOf(9, 8, 7), pinProof = byteArrayOf(1, 2, 3), sessionToken = null)

        assertEquals(
            Json.parseToJsonElement(
                """{"method":"deviceauthn","client_key_id":"key-1","signature":"CQgH","pin_proof":"AQID"}""",
            ),
            client.lastRequest!!.body,
        )
    }

    @Test
    fun `a rejected enrollment is a server error with the server's message`() = runTest {
        // Given Kratos's answer to an attestation it cannot verify
        client.enqueue(
            400,
            """{"id":"settings-1","identity":{"id":"identity-1"},"ui":{"action":"$settingsUrl","nodes":[],""" +
                """"messages":[{"id":4000001,"text":"Unable to validate the key attestation: bad chain","type":"error"}]}}""",
        )

        val error = assertFailsWith<OryClientException.Server> {
            repository.submitEnrollment(settingsUrl, "Pixel 9", listOf(byteArrayOf(1)), "none", "ory_st_1")
        }

        assertEquals(400, error.status)
        assertEquals("Unable to validate the key attestation: bad chain", error.messages.single().text)
    }

    @Test
    fun `the identity's keys come from the removal nodes of a settings flow`() = runTest {
        client.enqueue(200, Fixtures.load("settings-flow-deviceauthn-keys"))

        val listing = repository.listDeviceKeys("ory_st_1")

        // Matched by node name, so a key whose label carries another message id still lists, and a
        // node without key details lists with its id only.
        assertEquals(
            listOf(
                ListedDeviceKey(
                    clientKeyId = "key-pixel",
                    name = "Pixel 10",
                    createdAt = Instant.parse("2026-11-01T10:00:00Z"),
                    platform = "Android",
                    state = "confirmed",
                    userVerification = "platform",
                ),
                ListedDeviceKey("key-iphone", "iPhone 17", Instant.parse("2026-10-15T08:30:00Z"), "iOS", "locked", "pin"),
                ListedDeviceKey("key-old", "Old Pixel", Instant.parse("2025-01-01T00:00:00Z"), "Android", "confirmed", null),
                ListedDeviceKey("key-bare", "", null, "", "", null),
            ),
            listing.keys,
        )
        // And the listing names its account and every key it lists.
        assertEquals("identity-1", listing.identityId)
        assertEquals(setOf("key-pixel", "key-iphone", "key-old", "key-bare"), listing.keyIds)
        val request = client.lastRequest!!
        assertEquals(HttpMethod.GET, request.method)
        assertEquals(RequestTarget.Path("/self-service/settings/api"), request.target)
        assertEquals(token, request.authorization)
    }

    @Test
    fun `a key removal submits the key id to a new settings flow`() = runTest {
        client.enqueue(200, Fixtures.load("settings-flow-deviceauthn-keys"))
        client.enqueue(200, Fixtures.load("settings-flow-deviceauthn-saved"))

        repository.removeDeviceKey("key-iphone", "ory_st_1")

        val request = client.lastRequest!!
        assertEquals(HttpMethod.POST, request.method)
        assertEquals(RequestTarget.Url("https://example.com/self-service/settings?flow=settings-2".toHttpUrl()), request.target)
        assertEquals(token, request.authorization)
        assertEquals(
            Json.parseToJsonElement("""{"method":"deviceauthn","deviceauthn_remove":"key-iphone"}"""),
            request.body,
        )
    }

    @Test
    fun `a key removal that needs a second factor says so`() = runTest {
        client.enqueue(
            403,
            """{"error":{"id":"session_aal2_required","code":403,"status":"Forbidden",""" +
                """"reason":"An AAL2 session is required."}}""",
        )

        assertFailsWith<OryClientException.SecondFactorRequired> { repository.removeDeviceKey("key-iphone", "ory_st_1") }
    }

    @Test
    fun `the step-up challenge comes from an AAL2 login flow for the session`() = runTest {
        client.enqueue(200, Fixtures.load("login-flow-deviceauthn"))

        val challenge = repository.stepUpChallenge("ory_st_1")

        assertContentEquals("nonce".toByteArray(), challenge.nonce)
        assertEquals(loginUrl, challenge.actionUrl)
        val request = client.lastRequest!!
        assertEquals(RequestTarget.Path("/self-service/login/api", query = mapOf("aal" to "aal2")), request.target)
        assertEquals(token, request.authorization)
    }

    @Test
    fun `the device login submits the key id and the signature for the session`() = runTest {
        client.enqueue(200, Fixtures.load("successful-login"))

        val login = repository.submitDeviceLogin(loginUrl, "key-1", byteArrayOf(9, 8, 7), pinProof = null, sessionToken = "ory_st_1")

        assertEquals("ory_st_test", login.token)
        val request = client.lastRequest!!
        assertEquals(RequestTarget.Url(loginUrl), request.target)
        assertEquals(token, request.authorization)
        assertEquals(
            Json.parseToJsonElement("""{"method":"deviceauthn","client_key_id":"key-1","signature":"CQgH"}"""),
            request.body,
        )
    }

    @Test
    fun `a rejected device login is a server error, not a form to re-render`() = runTest {
        client.enqueue(
            400,
            """{"id":"login-1","ui":{"action":"$loginUrl","nodes":[],""" +
                """"messages":[{"id":4000044,"text":"The device key could not be verified.","type":"error"}]}}""",
        )

        val error = assertFailsWith<OryClientException.Server> {
            repository.submitDeviceLogin(loginUrl, "key-1", byteArrayOf(1), pinProof = null, sessionToken = "ory_st_1")
        }

        assertEquals(OryUiMessageId(4_000_044), error.messages.single().id)
    }

    @Test
    fun `a biometric enrollment declares platform user verification`() = runTest {
        client.enqueue(200, Fixtures.load("settings-flow-deviceauthn-saved"))

        repository.submitEnrollment(settingsUrl, "Pixel 9", listOf(byteArrayOf(1)), "platform", "ory_st_1")

        val register = (client.lastRequest!!.body as kotlinx.serialization.json.JsonObject)["deviceauthn_register"]
        assertEquals(
            "platform",
            (register as kotlinx.serialization.json.JsonObject)["user_verification"]
                ?.let { (it as kotlinx.serialization.json.JsonPrimitive).content },
        )
    }

    @Test
    fun `the first-factor challenge comes from a login flow without a session`() = runTest {
        client.enqueue(200, Fixtures.load("login-flow-deviceauthn"))

        val challenge = repository.firstFactorChallenge()

        assertContentEquals("nonce".toByteArray(), challenge.nonce)
        val request = client.lastRequest!!
        assertEquals(RequestTarget.Path("/self-service/login/api"), request.target)
        assertEquals(RequestAuthorization.None, request.authorization)
        // A flow without the options node carries no first-factor list.
        assertNull(challenge.firstFactorMethods)
    }

    @Test
    fun `the first-factor challenge carries the flow's first-factor list`() = runTest {
        client.enqueue(200, Fixtures.load("login-flow-deviceauthn-first-factor"))

        val challenge = repository.firstFactorChallenge()

        assertEquals(
            setOf(OryDeviceAuthenticationMethod.Pin, OryDeviceAuthenticationMethod.Biometric),
            challenge.firstFactorMethods,
        )
    }

    @Test
    fun `a first-factor device login sends no session token`() = runTest {
        client.enqueue(200, Fixtures.load("successful-login"))

        repository.submitDeviceLogin(loginUrl, "key-1", byteArrayOf(9, 8, 7), pinProof = null, sessionToken = null)

        assertEquals(RequestAuthorization.None, client.lastRequest!!.authorization)
    }
}

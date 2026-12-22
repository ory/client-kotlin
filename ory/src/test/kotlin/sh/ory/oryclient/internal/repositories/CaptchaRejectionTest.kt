package sh.ory.oryclient.internal.repositories

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryUiMessageId
import sh.ory.oryclient.internal.network.OryJson
import sh.ory.oryclient.support.FakeHttpClient
import sh.ory.oryclient.support.Fixtures

/**
 * Ory answers a submit without a solved captcha with a 400 that carries the flow and the single
 * message 4000038.
 */
class CaptchaRejectionTest {

    private val client = FakeHttpClient()
    private val gateway = FrontendGateway(client)
    private val url = "https://example.com/submit".toHttpUrl()

    private suspend fun assertThrowsCaptchaRequired(body: String, submit: suspend () -> Unit) {
        client.enqueue(400, body)

        assertFailsWith<OryClientException.CaptchaRequired> { submit() }
    }

    @Test
    fun `a login submit rejected for its captcha throws`() = runTest {
        assertThrowsCaptchaRequired(Fixtures.load("login-flow-captcha-failed")) {
            LiveLoginRepository(gateway).submitLogin(url, emptyMap(), sessionToken = null)
        }
    }

    @Test
    fun `a registration submit rejected for its captcha throws`() = runTest {
        assertThrowsCaptchaRequired(withMessage("registration-flow", CAPTCHA_FAILED)) {
            LiveRegistrationRepository(gateway).submitRegistration(url, emptyMap(), sessionToken = null)
        }
    }

    @Test
    fun `a recovery submit rejected for its captcha throws`() = runTest {
        assertThrowsCaptchaRequired(withMessage("recovery-flow", CAPTCHA_FAILED)) {
            LiveRecoveryRepository(gateway).submitRecovery(url, emptyMap())
        }
    }

    @Test
    fun `a verification submit rejected for its captcha throws`() = runTest {
        assertThrowsCaptchaRequired(withMessage("verification-flow", CAPTCHA_FAILED)) {
            LiveVerificationRepository(gateway).submitVerification(url, emptyMap())
        }
    }

    @Test
    fun `another validation error on a captcha-protected flow stays pending`() = runTest {
        // Given a submit that passed the captcha with a wrong password
        client.enqueue(
            400,
            withMessage(
                "login-flow-captcha-failed",
                """{"id": 4000006, "text": "The provided credentials are invalid.", "type": "error"}""",
            ),
        )

        // When
        val outcome = LiveLoginRepository(gateway).submitLogin(url, emptyMap(), sessionToken = null)

        // Then the app can show the form again
        val flow = assertIs<LoginSubmissionOutcome.Pending>(outcome).flow
        assertTrue(flow.requiresCaptcha)
        assertEquals(listOf(OryUiMessageId.InvalidCredentials), flow.messages.map { it.id })
    }

    /** The flow in [fixture] with [message] as its only message. */
    private fun withMessage(fixture: String, message: String): String {
        val flow = OryJson.parseToJsonElement(Fixtures.load(fixture)).jsonObject
        val ui = flow.getValue("ui").jsonObject + ("messages" to OryJson.parseToJsonElement("[$message]"))
        return JsonObject(flow + ("ui" to JsonObject(ui))).toString()
    }

    private companion object {
        const val CAPTCHA_FAILED =
            """{"id": 4000038, "text": "Captcha verification failed, please try again.", "type": "error"}"""
    }
}

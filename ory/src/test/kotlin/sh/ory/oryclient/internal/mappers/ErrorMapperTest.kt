package sh.ory.oryclient.internal.mappers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sh.ory.oryclient.OryErrorId
import sh.ory.oryclient.OryUiMessage
import sh.ory.oryclient.OryUiMessageId
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclient.support.Fixtures

class ErrorMapperTest {

    @Test
    fun `a flow error body yields its UI messages`() {
        val envelope = ErrorMapper.envelope(Fixtures.load("error-flow"))

        assertNull(envelope.id)
        assertEquals(
            listOf(OryUiMessage(OryUiMessageId.InvalidCredentials, "Invalid credentials", OryUiMessage.Kind.Error)),
            envelope.messages,
        )
    }

    @Test
    fun `a generic error body yields the string id and a single message`() {
        val envelope = ErrorMapper.envelope(Fixtures.load("error-generic"))

        assertEquals(OryErrorId.SessionInactive, envelope.id)
        assertEquals(listOf(OryUiMessage(OryUiMessageId(0), "No active session", OryUiMessage.Kind.Error)), envelope.messages)
    }

    @Test
    fun `an expired-flow body carries the replacement flow id`() {
        val envelope = ErrorMapper.envelope(Fixtures.load("error-flow-expired"))

        assertEquals(OryErrorId.SelfServiceFlowExpired, envelope.id)
        assertEquals("a7f0b3d4-1f6b-4e2c-9d5a-8c1e2b3f4a5d", envelope.useFlowId)
    }

    @Test
    fun `a generic error body names the verification flow from its continue_with details`() {
        val envelope = ErrorMapper.envelope(Fixtures.load("error-verified-address-required"))

        assertEquals(OryErrorId.SessionVerifiedAddressRequired, envelope.id)
        assertEquals(
            OryVerificationHandle(flowId = "verification-1", address = "user@example.com"),
            envelope.continuation.verification,
        )
    }

    @Test
    fun `details the client cannot read keep the error id`() {
        val body = """{"error": {"id": "session_verified_address_required", "message": "m",
            "details": {"continue_with": [{"action": "show_verification_ui", "flow": {"url": 1}}]}}}"""

        val envelope = ErrorMapper.envelope(body)

        assertEquals(OryErrorId.SessionVerifiedAddressRequired, envelope.id)
        assertNull(envelope.continuation.verification)
    }

    @Test
    fun `only a body with an error object is a generic error`() {
        assertTrue(ErrorMapper.isGenericError(Fixtures.load("error-generic")))
        assertFalse(ErrorMapper.isGenericError(Fixtures.load("login-flow")))
        assertFalse(ErrorMapper.isGenericError("<html>bad gateway</html>"))
        assertFalse(ErrorMapper.isGenericError(""))
    }

    @Test
    fun `garbage and empty bodies map to the empty envelope`() {
        assertEquals(OryErrorEnvelope.EMPTY, ErrorMapper.envelope(null))
        assertEquals(OryErrorEnvelope.EMPTY, ErrorMapper.envelope(""))
        assertEquals(OryErrorEnvelope.EMPTY, ErrorMapper.envelope("<html>bad gateway</html>"))
    }
}

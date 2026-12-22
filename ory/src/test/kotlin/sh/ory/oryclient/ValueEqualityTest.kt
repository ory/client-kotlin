package sh.ory.oryclient

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.KeyStoreException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import sh.ory.oryclient.internal.dto.LoginFlow
import sh.ory.oryclient.internal.mappers.FlowMapper
import sh.ory.oryclient.internal.network.OryJson
import sh.ory.oryclient.support.Fixtures

class ValueEqualityTest {

    @Test
    fun `the same server response mapped twice gives equal flows that collapse in a set`() {
        // Given one login flow response decoded and mapped twice
        val first = mapLoginFlow()
        val second = mapLoginFlow()

        // Then the flows are equal and a set keeps one
        assertEquals(first, second)
        assertEquals(1, setOf(first, second).size)
    }

    @Test
    fun `verification results are all equal`() {
        assertEquals(OryVerificationResult(), OryVerificationResult())
        assertEquals(OryVerificationResult().hashCode(), OryVerificationResult().hashCode())
    }

    @Test
    fun `flow results compare their value`() {
        val flow = mapLoginFlow()

        assertEquals(OryFlowResult.Pending(flow), OryFlowResult.Pending(mapLoginFlow()))
        assertEquals(OryFlowResult.Success(OryVerificationResult()), OryFlowResult.Success(OryVerificationResult()))
        assertNotEquals<OryFlowResult<OryVerificationResult>>(
            OryFlowResult.Success(OryVerificationResult()),
            OryFlowResult.Pending(flow),
        )
    }

    @Test
    fun `every exception equals the same kind with equal values`() {
        val pairs: List<Pair<OryClientException, OryClientException>> = listOf(
            OryClientException.NotAuthenticated() to OryClientException.NotAuthenticated(),
            OryClientException.SessionExpired() to OryClientException.SessionExpired(),
            OryClientException.ReauthenticationRequired() to OryClientException.ReauthenticationRequired(),
            OryClientException.SecondFactorRequired() to OryClientException.SecondFactorRequired(),
            OryClientException.SecondFactorEnrollmentRequired() to OryClientException.SecondFactorEnrollmentRequired(),
            OryClientException.FlowExpired("flow-2") to OryClientException.FlowExpired("flow-2"),
            OryClientException.CaptchaRequired() to OryClientException.CaptchaRequired(),
            OryClientException.RateLimited(30) to OryClientException.RateLimited(30),
            server() to server(),
            OryClientException.Network(SocketTimeoutException("a")) to
                OryClientException.Network(SocketTimeoutException("b")),
            OryClientException.UnexpectedResponse(IOException("a")) to
                OryClientException.UnexpectedResponse(IOException("b")),
            OryClientException.UnexpectedResponse(null) to OryClientException.UnexpectedResponse(null),
            OryClientException.Storage(KeyStoreException("a")) to OryClientException.Storage(KeyStoreException("b")),
            OryClientException.DeviceAuthentication.Unavailable() to OryClientException.DeviceAuthentication.Unavailable(),
            OryClientException.DeviceAuthentication.OperationInProgress() to
                OryClientException.DeviceAuthentication.OperationInProgress(),
            OryClientException.DeviceAuthentication.NotEnabled() to OryClientException.DeviceAuthentication.NotEnabled(),
            OryClientException.DeviceAuthentication.NotEnrolled() to OryClientException.DeviceAuthentication.NotEnrolled(),
            OryClientException.DeviceAuthentication.EnrolledForAnotherAccount() to
                OryClientException.DeviceAuthentication.EnrolledForAnotherAccount(),
            OryClientException.DeviceAuthentication.Failed(KeyStoreException("a")) to
                OryClientException.DeviceAuthentication.Failed(KeyStoreException("b")),
            OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed(server()) to
                OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed(server()),
            OryClientException.DeviceAuthentication.PinRequired() to OryClientException.DeviceAuthentication.PinRequired(),
            OryClientException.DeviceAuthentication.InvalidPin() to OryClientException.DeviceAuthentication.InvalidPin(),
            OryClientException.PinPolicyViolation(OryPinPolicy.Violation.TooShort(4)) to
                OryClientException.PinPolicyViolation(OryPinPolicy.Violation.TooShort(4)),
        )

        for ((first, second) in pairs) {
            assertEquals(first, second)
            assertEquals(first.hashCode(), second.hashCode(), "hash of ${first::class.simpleName}")
        }
    }

    @Test
    fun `exceptions differ by kind and by value`() {
        assertNotEquals<OryClientException>(OryClientException.NotAuthenticated(), OryClientException.SessionExpired())
        assertNotEquals(OryClientException.FlowExpired("flow-2"), OryClientException.FlowExpired(null))
        assertNotEquals(OryClientException.RateLimited(30), OryClientException.RateLimited(60))
        assertNotEquals(server(), OryClientException.Server(400, OryErrorId("session_inactive"), emptyList()))
        assertNotEquals(
            OryClientException.Network(SocketTimeoutException()),
            OryClientException.Network(UnknownHostException()),
        )
        assertNotEquals<OryClientException>(
            OryClientException.Network(IOException()),
            OryClientException.UnexpectedResponse(IOException()),
        )
        assertNotEquals(
            OryClientException.PinPolicyViolation(OryPinPolicy.Violation.TooShort(4)),
            OryClientException.PinPolicyViolation(OryPinPolicy.Violation.TooShort(6)),
        )
        assertNotEquals(
            OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed(server()),
            OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed(
                OryClientException.DeviceAuthentication.Cancelled(),
            ),
        )
        assertNotEquals<OryClientException>(
            OryClientException.DeviceAuthentication.PinRequired(),
            OryClientException.DeviceAuthentication.InvalidPin(),
        )
    }

    @Test
    fun `PIN policy violations equal the same kind with equal values`() {
        val pairs: List<Pair<OryPinPolicy.Violation, OryPinPolicy.Violation>> = listOf(
            OryPinPolicy.Violation.TooShort(4) to OryPinPolicy.Violation.TooShort(4),
            OryPinPolicy.Violation.TooLong(32) to OryPinPolicy.Violation.TooLong(32),
            OryPinPolicy.Violation.RepeatedCharacter to OryPinPolicy.Violation.RepeatedCharacter,
            OryPinPolicy.Violation.SequentialDigits to OryPinPolicy.Violation.SequentialDigits,
            OryPinPolicy.Violation.Custom("Use digits only.") to OryPinPolicy.Violation.Custom("Use digits only."),
        )

        for ((first, second) in pairs) {
            assertEquals(first, second)
            assertEquals(first.hashCode(), second.hashCode(), "hash of $first")
        }
        assertNotEquals(OryPinPolicy.Violation.TooShort(4), OryPinPolicy.Violation.TooShort(6))
        assertNotEquals<OryPinPolicy.Violation>(OryPinPolicy.Violation.TooShort(4), OryPinPolicy.Violation.TooLong(4))
        assertNotEquals(OryPinPolicy.Violation.Custom("a"), OryPinPolicy.Violation.Custom("b"))
    }

    private fun server() = OryClientException.Server(
        status = 403,
        errorId = OryErrorId("session_aal2_required"),
        messages = listOf(OryUiMessage(OryUiMessageId.InvalidCredentials, "Wrong", OryUiMessage.Kind.Error)),
    )

    private fun mapLoginFlow(): OryFlow =
        FlowMapper.login(OryJson.decodeFromString(LoginFlow.serializer(), Fixtures.load("login-flow")))
}

package sh.ory.oryclientexample.ui

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import sh.ory.oryclient.OryClientException
import sh.ory.oryclientexample.support.FakeOryClient

class ErrorMessagesTest {

    @Test
    fun `a server error shows the server's message`() {
        val error = OryClientException.Server(
            status = 400,
            errorId = null,
            messages = listOf(FakeOryClient.errorMessage("The provided credentials are invalid.")),
        )

        assertEquals("The provided credentials are invalid.", error.userMessage())
    }

    @Test
    fun `a server error without a message does not show the status code`() {
        val message = OryClientException.Server(status = 500, errorId = null, messages = emptyList()).userMessage()

        assertFalse("500" in message)
    }

    @Test
    fun `a network error does not show the technical cause`() {
        val message = OryClientException.Network(IOException("Unable to resolve host")).userMessage()

        assertFalse("Unable to resolve host" in message)
    }

    @Test
    fun `an address that needs verification is named`() {
        val error = OryClientException.AddressVerificationRequired(
            FakeOryClient.verificationHandle(address = "alex@example.com"),
        )

        assertTrue("alex@example.com" in error.userMessage())
    }
}

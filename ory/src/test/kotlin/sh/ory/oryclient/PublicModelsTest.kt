package sh.ory.oryclient

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import okhttp3.OkHttpClient
import sh.ory.oryclient.support.Sample

class PublicModelsTest {

    @Test
    fun `models built from equal values are equal and hash alike`() {
        // Given pairs of models built independently from the same values
        val pairs = listOf(
            Sample.flow() to Sample.flow(),
            identity() to identity(),
            session() to session(),
            OryAuthenticatedSession(session()) to OryAuthenticatedSession(session()),
            OryLoginResult(session(), verification(), OrySettingsHandle("s")) to
                OryLoginResult(session(), verification(), OrySettingsHandle("s")),
            message() to message(),
            OryNodeContent.Text(OryUiMessage(OryUiMessageId(1), "Hi", OryUiMessage.Kind.Info)) to
                OryNodeContent.Text(OryUiMessage(OryUiMessageId(1), "Hi", OryUiMessage.Kind.Info)),
            OryNodeContent.Image("data:,") to OryNodeContent.Image("data:,"),
            OryNodeContent.Link(OryUiMessage(OryUiMessageId(1), "Help", OryUiMessage.Kind.Info), "https://example.com") to
                OryNodeContent.Link(OryUiMessage(OryUiMessageId(1), "Help", OryUiMessage.Kind.Info), "https://example.com"),
            OryInputField.Option("a") to OryInputField.Option("a"),
            registration() to registration(),
            OryRecoveryResult(OrySettingsHandle("s")) to OryRecoveryResult(OrySettingsHandle("s")),
            OrySettingsResult(identity(), OryNodeGroup.Profile, verification()) to
                OrySettingsResult(identity(), OryNodeGroup.Profile, verification()),
        )

        // Then each pair is equal with the same hash
        for ((first, second) in pairs) {
            assertEquals(first, second)
            assertEquals(first.hashCode(), second.hashCode(), "hash of $first")
        }
    }

    @Test
    fun `models that differ in one value are not equal`() {
        assertNotEquals(identity(), OryIdentity("identity-1", "default", """{"email":"b@example.com"}"""))
        assertNotEquals(session(), OrySession("session-1", false, null, null, OryAuthenticatorAssuranceLevel.AAL1, identity()))
        assertNotEquals(message(), OryUiMessage(OryUiMessageId.InvalidCredentials, "Wrong", OryUiMessage.Kind.Info))
        assertNotEquals(registration(), OryRegistrationResult(identity(), session = null, verification = null))
        assertNotEquals(OryFlow("f", OryFlowKind.LOGIN, requiresCaptcha = true), OryFlow("f", OryFlowKind.LOGIN))
        val code = OryInputField(OryFieldName.Code, OryInputField.Kind.Text)
        assertNotEquals(OryInputField(OryFieldName.Code, OryInputField.Kind.Text, maxLength = 6), code)
        assertNotEquals(OryInputField(OryFieldName.Code, OryInputField.Kind.Text, inputMode = OryInputField.InputMode.Text), code)
    }

    @Test
    fun `flows that differ only in hidden submission values are not equal`() {
        // Given the same flow returned twice with a different CSRF token
        val first = Sample.flow(values = mapOf("csrf_token" to "one"))
        val second = Sample.flow(values = mapOf("csrf_token" to "two"))

        // Then a UI comparing them sees a new value
        assertNotEquals(first, second)
    }

    @Test
    fun `toString of a model and of everything that contains it leaves out private values`() {
        // Given models that hold typed values, codes, a PIN, a CSRF token, traits and an address
        val message = codeSentMessage()
        val field = OryInputField(OryFieldName.Code, OryInputField.Kind.Text, value = "private-code")
        val flow = Sample.flow(
            action = "https://example.com/self-service/login?flow=login-1",
            values = mapOf("csrf_token" to "private-csrf-token"),
            fields = listOf(field),
        )
        // Ory sends the masked address of this button without a context.
        val recoveryAddress = OryInputField(
            OryFieldName.RecoverySelectAddress,
            OryInputField.Kind.Submit,
            label = OryUiMessage(OryUiMessageId(1_070_000), "private-****@example.com", OryUiMessage.Kind.Info),
            value = "private-address-token",
        )
        val flowOnSecondStep = OryFlow(
            id = "flow-1",
            kind = OryFlowKind.LOGIN,
            messages = listOf(message),
            nodes = listOf(OryNode("code", OryNodeGroup.Code, listOf(message), OryNodeContent.Input(field))),
            actions = listOf(recoveryAddress),
            submittedIdentifier = "private-identifier",
        )
        val identity = OryIdentity("identity-1", "default", """{"email":"private-trait"}""")
        val session = OrySession("session-1", true, null, null, OryAuthenticatorAssuranceLevel.AAL1, identity)
        val verification = OryVerificationHandle("verification-1", "private-address")
        val values = OryFormValues()
            .with(OryFieldName.Identifier, "private-identifier")
            .with(OryFieldName.Password, "private-password")

        // When each is described in the ways a log line can
        val described = listOf(
            message,
            field,
            recoveryAddress,
            flow,
            flowOnSecondStep,
            OryFlowResult.Pending(flowOnSecondStep),
            identity,
            session,
            OryAuthenticatedSession(session),
            OryFlowResult.Success(OryLoginResult(session, verification)),
            OryRegistrationResult(identity, OryAuthenticatedSession(session), verification),
            OrySettingsResult(identity, OryNodeGroup.Profile, verification),
            verification,
            values,
            OryDeviceProtection.Pin("private-pin"),
            OryClientException.AddressVerificationRequired(verification),
            OryClientException.Server(400, null, listOf(message)),
        ).map { it.toString() } + listOf(
            OryClientException.AddressVerificationRequired(verification).message.orEmpty(),
            OryClientException.Server(400, null, listOf(message)).message.orEmpty(),
        )

        // Then none of the private values appears
        for (text in described) {
            assertFalse("private-" in text, text)
        }
    }

    @Test
    fun `toString keeps names, kinds and ids`() {
        // Given a code field, and a flow and a handle that hold private values
        val field = OryInputField(OryFieldName.Code, OryInputField.Kind.Text, value = "private-code")

        // Then what identifies them stays readable
        assertContains(field.toString(), "OryInputField(name=${OryFieldName.Code}, kind=text")
        assertContains(Sample.flow(fields = listOf(field)).toString(), "OryInputField(name=${OryFieldName.Code}, kind=text")
        assertEquals("OryVerificationHandle(flowId=verification-1)", verification().toString())
    }

    @Test
    fun `toString of a message shows only its id and kind`() {
        // Given a message without a context and one with a context
        val wrongPassword = OryUiMessage(OryUiMessageId.InvalidCredentials, "Wrong", OryUiMessage.Kind.Error)

        // Then neither shows its text
        assertEquals("OryUiMessage(id=4000006, kind=error)", wrongPassword.toString())
        assertEquals("OryUiMessage(id=1010014, kind=info)", codeSentMessage().toString())
    }

    @Test
    fun `configuration options default to none and are read when it is created`() {
        // Given a configuration without options and one with an OkHttp client
        val storage = InMemorySessionStorage()
        val okHttpClient = OkHttpClient()

        val plain = OryClientConfiguration("https://example.projects.oryapis.com", storage)
        val custom = OryClientConfiguration("https://example.projects.oryapis.com", storage) {
            this.okHttpClient = okHttpClient
        }

        // Then only the second carries the client
        assertNull(plain.okHttpClient)
        assertSame(okHttpClient, custom.okHttpClient)
    }

    private fun identity() = OryIdentity("identity-1", "default", """{"email":"a@example.com"}""")

    private fun session() = OrySession(
        id = "session-1",
        isActive = true,
        expiresAt = Instant.parse("2026-11-20T10:00:00Z"),
        authenticatedAt = Instant.parse("2026-11-20T09:00:00Z"),
        authenticatorAssuranceLevel = OryAuthenticatorAssuranceLevel.AAL1,
        identity = identity(),
    )

    private fun message() = OryUiMessage(
        id = OryUiMessageId.InvalidCredentials,
        text = "Wrong",
        kind = OryUiMessage.Kind.Error,
        context = mapOf("reason" to OryJsonValue.StringValue("x")),
    )

    private fun codeSentMessage() = OryUiMessage(
        id = OryUiMessageId.LoginCodeSent,
        text = "A code was sent to private-address.",
        kind = OryUiMessage.Kind.Info,
        context = mapOf("address" to OryJsonValue.StringValue("private-address")),
    )

    private fun verification() = OryVerificationHandle("verification-1", "a@example.com")

    private fun registration() = OryRegistrationResult(identity(), OryAuthenticatedSession(session()), verification())
}

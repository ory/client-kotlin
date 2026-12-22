package sh.ory.oryclient

import java.time.Instant
import kotlin.test.Test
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
    fun `toString leaves out identity traits and hidden submission values`() {
        assertFalse("b@example.com" in identity().toString())
        assertFalse("csrf-abc" in Sample.flow().toString())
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

    private fun verification() = OryVerificationHandle("verification-1", "a@example.com")

    private fun registration() = OryRegistrationResult(identity(), OryAuthenticatedSession(session()), verification())
}

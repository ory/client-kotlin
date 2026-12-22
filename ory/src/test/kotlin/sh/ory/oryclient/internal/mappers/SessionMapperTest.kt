package sh.ory.oryclient.internal.mappers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.internal.dto.Session
import sh.ory.oryclient.internal.network.OryJson
import sh.ory.oryclient.support.Fixtures

class SessionMapperTest {

    private fun load(fixture: String) =
        SessionMapper.map(OryJson.decodeFromString(Session.serializer(), Fixtures.load(fixture)))

    @Test
    fun `maps a full session with identity traits`() {
        val session = load("session")

        assertEquals("session-1", session.id)
        assertTrue(session.isActive)
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, session.authenticatorAssuranceLevel)
        assertEquals("identity-1", session.identity?.id)
        assertEquals("default", session.identity?.schemaId)
        assertEquals("""{"email":"user@example.com"}""", session.identity?.traitsJson)
    }

    @Test
    fun `an unknown assurance level maps to UNKNOWN and ranks below every known level`() {
        val session = load("session-unknown-aal")

        assertEquals(OryAuthenticatorAssuranceLevel.UNKNOWN, session.authenticatorAssuranceLevel)
        assertNull(session.identity)
        assertTrue(session.authenticatorAssuranceLevel < OryAuthenticatorAssuranceLevel.AAL1)
    }

    @Test
    fun `timestamps with nanosecond precision parse`() {
        val session = SessionMapper.map(
            OryJson.decodeFromString(
                Session.serializer(),
                """{"id": "s", "expires_at": "2026-08-14T10:00:00.123456789Z", "authenticated_at": "not-a-date"}""",
            ),
        )

        assertEquals(123_456_789, session.expiresAt?.nano)
        assertNull(session.authenticatedAt, "an unparseable timestamp degrades to null, not a crash")
        assertEquals(false, session.isActive)
    }
}

package sh.ory.oryclient.internal.repositories

import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OrySession
import sh.ory.oryclient.internal.mappers.ErrorMapper
import sh.ory.oryclient.internal.mappers.SessionMapper
import sh.ory.oryclient.internal.network.FrontendRequests

internal interface SessionRepository {
    suspend fun currentSession(sessionToken: String): OrySession
    suspend fun revokeSession(sessionToken: String)
}

internal class LiveSessionRepository(
    private val gateway: FrontendGateway,
) : SessionRepository {

    override suspend fun currentSession(sessionToken: String): OrySession {
        val response = gateway.send(FrontendRequests.whoami(sessionToken))
        return SessionMapper.map(gateway.decoded(response))
    }

    override suspend fun revokeSession(sessionToken: String) {
        val response = gateway.send(FrontendRequests.nativeLogout(sessionToken))
        if (response.status == 403 && ErrorMapper.reason(response.body) == UNKNOWN_TOKEN_REASON) {
            throw OryClientException.SessionExpired()
        }
        gateway.decoded(response)
        // A redirect ends as a GET that revoked nothing, for example at a proxy's sign-in page.
        if (response.status != 204) {
            throw OryClientException.UnexpectedResponse(
                IllegalStateException("Expected status 204 for a logout, got ${response.status}"),
            )
        }
    }

    private companion object {
        // Native logout answers a token the server does not know with this reason and no error
        // id. Any other 403, such as a proxy's, means the session may not be revoked.
        const val UNKNOWN_TOKEN_REASON =
            "The provided Ory Session Token could not be found, is invalid, or otherwise malformed."
    }
}

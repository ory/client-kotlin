package sh.ory.oryclient.support

import okhttp3.HttpUrl
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OrySession
import sh.ory.oryclient.internal.network.FrontendRequest
import sh.ory.oryclient.internal.network.HttpClient
import sh.ory.oryclient.internal.network.HttpResponse
import sh.ory.oryclient.internal.repositories.LoginRepository
import sh.ory.oryclient.internal.repositories.LoginSubmissionOutcome
import sh.ory.oryclient.internal.repositories.RecoveryRepository
import sh.ory.oryclient.internal.repositories.RecoverySubmissionOutcome
import sh.ory.oryclient.internal.repositories.RegistrationRepository
import sh.ory.oryclient.internal.repositories.RegistrationSubmissionOutcome
import sh.ory.oryclient.internal.repositories.SessionRepository
import sh.ory.oryclient.internal.repositories.SettingsRepository
import sh.ory.oryclient.internal.repositories.SettingsSubmissionOutcome
import sh.ory.oryclient.internal.repositories.VerificationRepository
import sh.ory.oryclient.internal.repositories.VerificationSubmissionOutcome

internal class FakeHttpClient : HttpClient {

    data class Canned(
        val status: Int,
        val body: String,
        val headers: Map<String, String> = emptyMap(),
    )

    val responses = ArrayDeque<Canned>()
    var lastRequest: FrontendRequest<*>? = null

    fun enqueue(status: Int, body: String, headers: Map<String, String> = emptyMap()) {
        responses.addLast(Canned(status, body, headers))
    }

    override suspend fun <R> send(request: FrontendRequest<R>): HttpResponse<R> {
        lastRequest = request
        val canned = responses.removeFirst()
        return HttpResponse(canned.status, canned.body, canned.headers, request.decoder)
    }
}

internal class FakeLoginRepository : LoginRepository {
    var flowResult: Result<OryFlow> = Result.failure(IllegalStateException("unstubbed"))
    var submitResult: Result<LoginSubmissionOutcome> = Result.failure(IllegalStateException("unstubbed"))
    var lastGetId: String? = null

    override suspend fun getLoginFlow(id: String): OryFlow {
        lastGetId = id
        return flowResult.getOrThrow()
    }

    var lastSubmitUrl: HttpUrl? = null
    var lastSubmitFields: Map<String, String>? = null
    var lastSubmitToken: String? = null
    var lastCreate: Triple<Boolean, OryAuthenticatorAssuranceLevel?, String?>? = null

    override suspend fun createLoginFlow(
        refresh: Boolean,
        aal: OryAuthenticatorAssuranceLevel?,
        sessionToken: String?,
    ): OryFlow {
        lastCreate = Triple(refresh, aal, sessionToken)
        return flowResult.getOrThrow()
    }

    override suspend fun submitLogin(
        url: HttpUrl,
        fields: Map<String, String>,
        sessionToken: String?,
    ): LoginSubmissionOutcome {
        lastSubmitUrl = url
        lastSubmitFields = fields
        lastSubmitToken = sessionToken
        return submitResult.getOrThrow()
    }
}

internal class FakeRegistrationRepository : RegistrationRepository {
    var flowResult: Result<OryFlow> = Result.failure(IllegalStateException("unstubbed"))
    var submitResult: Result<RegistrationSubmissionOutcome> = Result.failure(IllegalStateException("unstubbed"))
    var lastGetId: String? = null

    override suspend fun getRegistrationFlow(id: String): OryFlow {
        lastGetId = id
        return flowResult.getOrThrow()
    }

    var lastSubmitUrl: HttpUrl? = null
    var lastSubmitFields: Map<String, String>? = null
    var lastSubmitToken: String? = null

    override suspend fun createRegistrationFlow(): OryFlow = flowResult.getOrThrow()

    override suspend fun submitRegistration(
        url: HttpUrl,
        fields: Map<String, String>,
        sessionToken: String?,
    ): RegistrationSubmissionOutcome {
        lastSubmitUrl = url
        lastSubmitFields = fields
        lastSubmitToken = sessionToken
        return submitResult.getOrThrow()
    }
}

internal class FakeVerificationRepository : VerificationRepository {
    var flowResult: Result<OryFlow> = Result.failure(IllegalStateException("unstubbed"))
    var getFlowResult: Result<OryFlow> = Result.failure(IllegalStateException("unstubbed"))
    var submitResult: Result<VerificationSubmissionOutcome> = Result.failure(IllegalStateException("unstubbed"))

    var lastRequestedId: String? = null
    var lastSubmitUrl: HttpUrl? = null
    var lastSubmitFields: Map<String, String>? = null

    override suspend fun createVerificationFlow(): OryFlow = flowResult.getOrThrow()

    override suspend fun getVerificationFlow(id: String): OryFlow {
        lastRequestedId = id
        return getFlowResult.getOrThrow()
    }

    override suspend fun submitVerification(
        url: HttpUrl,
        fields: Map<String, String>,
    ): VerificationSubmissionOutcome {
        lastSubmitUrl = url
        lastSubmitFields = fields
        return submitResult.getOrThrow()
    }
}

internal class FakeRecoveryRepository : RecoveryRepository {
    var flowResult: Result<OryFlow> = Result.failure(IllegalStateException("unstubbed"))
    var submitResult: Result<RecoverySubmissionOutcome> = Result.failure(IllegalStateException("unstubbed"))
    var lastGetId: String? = null

    override suspend fun getRecoveryFlow(id: String): OryFlow {
        lastGetId = id
        return flowResult.getOrThrow()
    }

    var lastSubmitUrl: HttpUrl? = null
    var lastSubmitFields: Map<String, String>? = null

    override suspend fun createRecoveryFlow(): OryFlow = flowResult.getOrThrow()

    override suspend fun submitRecovery(
        url: HttpUrl,
        fields: Map<String, String>,
    ): RecoverySubmissionOutcome {
        lastSubmitUrl = url
        lastSubmitFields = fields
        return submitResult.getOrThrow()
    }
}

internal class FakeSettingsRepository : SettingsRepository {
    var flowResult: Result<OryFlow> = Result.failure(IllegalStateException("unstubbed"))
    var getFlowResult: Result<OryFlow> = Result.failure(IllegalStateException("unstubbed"))
    var submitResult: Result<SettingsSubmissionOutcome> = Result.failure(IllegalStateException("unstubbed"))

    var calls = 0
    var lastRequestedId: String? = null
    var lastToken: String? = null
    var lastSubmitUrl: HttpUrl? = null
    var lastSubmitFields: Map<String, String>? = null

    override suspend fun createSettingsFlow(sessionToken: String): OryFlow {
        calls += 1
        lastToken = sessionToken
        return flowResult.getOrThrow()
    }

    override suspend fun getSettingsFlow(id: String, sessionToken: String): OryFlow {
        calls += 1
        lastRequestedId = id
        lastToken = sessionToken
        return getFlowResult.getOrThrow()
    }

    override suspend fun submitSettings(
        url: HttpUrl,
        fields: Map<String, String>,
        sessionToken: String,
    ): SettingsSubmissionOutcome {
        calls += 1
        lastSubmitUrl = url
        lastSubmitFields = fields
        lastToken = sessionToken
        return submitResult.getOrThrow()
    }
}

internal class FakeSessionRepository : SessionRepository {
    var sessionResult: Result<OrySession> = Result.failure(IllegalStateException("unstubbed"))
    var revokeResult: Result<Unit> = Result.success(Unit)

    var whoamiCalls = 0
    var revokeCalls = 0
    var lastToken: String? = null

    /** Runs while whoami is in flight, to interleave another call of the client. */
    var duringCurrentSession: (suspend () -> Unit)? = null

    /** Runs while the revoke is in flight. */
    var duringRevokeSession: (suspend () -> Unit)? = null

    override suspend fun currentSession(sessionToken: String): OrySession {
        whoamiCalls += 1
        lastToken = sessionToken
        duringCurrentSession?.invoke()
        return sessionResult.getOrThrow()
    }

    override suspend fun revokeSession(sessionToken: String) {
        revokeCalls += 1
        lastToken = sessionToken
        duringRevokeSession?.invoke()
        revokeResult.getOrThrow()
    }
}

internal class ThrowingSessionStorage(
    private val error: Exception = IllegalStateException("storage down"),
) : sh.ory.oryclient.OrySessionStorage {
    override suspend fun sessionToken(): String? = throw error
    override suspend fun store(sessionToken: String) = throw error
    override suspend fun clear() = throw error
}

package sh.ory.oryclient.internal.repositories

import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.DeserializationStrategy
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryErrorId
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryUiMessageId
import sh.ory.oryclient.internal.mappers.ErrorMapper
import sh.ory.oryclient.internal.mappers.OryErrorEnvelope
import sh.ory.oryclient.internal.network.FrontendRequest
import sh.ory.oryclient.internal.network.HttpClient
import sh.ory.oryclient.internal.network.HttpResponse

/**
 * The single place non-2xx responses become [OryClientException]s.
 * Classification keys off Ory's stable `error.id` where one exists — status
 * codes alone are ambiguous. Only a 401 without an id or `session_inactive`
 * means the session is gone; any other 401 or 403, such as a proxy's, keeps it.
 */
internal class FrontendGateway(
    private val client: HttpClient,
) {
    suspend fun <R> send(request: FrontendRequest<R>): HttpResponse<R> = client.send(request)

    fun <R> decoded(response: HttpResponse<R>): R =
        if (response.isSuccessful) response.success() else throw error(response)

    /** Decodes the flow a submit returns; a generic error in its place is thrown instead. */
    fun <T> decodedFlow(response: HttpResponse<*>, deserializer: DeserializationStrategy<T>): T {
        if (ErrorMapper.isGenericError(response.body)) throw error(response)
        return response.decode(deserializer)
    }

    /**
     * Returns the [flow] of a submit answered with a 400, or throws when Ory rejected it for a
     * missing captcha. No retry of that submit can succeed, so it must not become a pending flow.
     */
    fun rejectingCaptcha(flow: OryFlow): OryFlow {
        if (flow.messages.any { it.id == OryUiMessageId.CaptchaFailed }) throw OryClientException.CaptchaRequired()
        return flow
    }

    fun error(response: HttpResponse<*>): OryClientException {
        val envelope = ErrorMapper.envelope(response.body)
        return when (response.status) {
            401, 403 -> when (envelope.id) {
                OryErrorId.SessionAal2Required -> OryClientException.SecondFactorRequired()
                OryErrorId.SessionAal2EnrollmentRequired -> OryClientException.SecondFactorEnrollmentRequired()
                OryErrorId.SessionRefreshRequired -> OryClientException.ReauthenticationRequired()
                OryErrorId.SessionInactive -> OryClientException.SessionExpired()
                OryErrorId.SessionVerifiedAddressRequired ->
                    envelope.continuation.verification?.let(OryClientException::AddressVerificationRequired)
                        ?: server(response, envelope)
                null -> if (response.status == 401) OryClientException.SessionExpired() else server(response, envelope)
                else -> server(response, envelope)
            }

            410 -> OryClientException.FlowExpired(replacementFlowId = envelope.useFlowId)

            429 -> OryClientException.RateLimited(retryAfterSeconds = retryAfterSeconds(response.headers))

            else -> server(response, envelope)
        }
    }

    private fun server(response: HttpResponse<*>, envelope: OryErrorEnvelope): OryClientException.Server =
        OryClientException.Server(
            status = response.status,
            errorId = envelope.id,
            messages = envelope.messages,
        )

    // Retry-After is either a delta in seconds or an HTTP-date (RFC 7231 §7.1.3).
    private fun retryAfterSeconds(headers: Map<String, String>): Long? {
        val raw = headers["retry-after"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { return it }
        return runCatching {
            val until = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
            maxOf(0L, Duration.between(Instant.now(), until).seconds)
        }.getOrNull()
    }
}

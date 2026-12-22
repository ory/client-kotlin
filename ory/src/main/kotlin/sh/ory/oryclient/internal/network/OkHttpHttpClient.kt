package sh.ory.oryclient.internal.network

import java.io.IOException
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import sh.ory.oryclient.OryClientException

internal class OkHttpHttpClient(
    private val baseUrl: HttpUrl,
    baseClient: OkHttpClient?,
    private val clientIdentification: String,
    private val installationIdStore: InstallationIdStore? = null,
    private val maxResponseBytes: Long = MAX_RESPONSE_BYTES,
) : HttpClient {

    // The token is applied by the last network interceptor, so no user
    // interceptor sees it and every hop, redirects included, re-checks the
    // origin before it is attached. Ory API flows reject requests that carry
    // cookies (error 4000001), so a cookie jar on the base client is
    // deliberately overridden.
    private val client: OkHttpClient = (baseClient?.newBuilder() ?: OkHttpClient.Builder())
        .cookieJar(CookieJar.NO_COOKIES)
        .addNetworkInterceptor(SessionTokenInterceptor(baseUrl))
        .build()

    override suspend fun <R> send(request: FrontendRequest<R>): HttpResponse<R> {
        val okRequest = buildOkRequest(request, installationIdStore?.id())
        return try {
            client.newCall(okRequest).await { toHttpResponse(it, request.decoder) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw OryClientException.Network(e)
        }
    }

    // The body is read in OkHttp's callback, on its dispatcher thread, so a
    // caller on the main thread never blocks on network I/O.
    private suspend fun <T> Call.await(read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        continuation.resumeWith(Result.failure(e))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        continuation.resumeWith(runCatching { response.use(read) })
                    }
                },
            )
        }

    private fun buildOkRequest(request: FrontendRequest<*>, installationId: UUID?): Request {
        val url = resolveUrl(request.target)
        if (request.authorization is RequestAuthorization.SessionToken && !url.isSameOrigin(baseUrl)) {
            throw OryClientException.UnexpectedResponse(
                IllegalArgumentException("Refusing to send the session token outside the project origin."),
            )
        }
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header(ClientIdentification.HEADER, clientIdentification)
        if (installationId != null && url.isSameOrigin(baseUrl)) {
            builder.header(InstallationIdStore.HEADER, installationId.toString())
        }

        val body = request.body?.toString()?.toRequestBody(JSON_MEDIA_TYPE)
        builder.method(request.method.name, body)

        when (val authorization = request.authorization) {
            is RequestAuthorization.SessionToken ->
                builder.tag(SessionTokenTag::class.java, SessionTokenTag(authorization.token))
            RequestAuthorization.None -> Unit
        }
        return builder.build()
    }

    private fun resolveUrl(target: RequestTarget): HttpUrl = when (target) {
        is RequestTarget.Url -> target.url
        is RequestTarget.Path -> {
            val basePath = baseUrl.encodedPath.trimEnd('/')
            val builder = baseUrl.newBuilder().encodedPath(basePath + target.path)
            for ((name, value) in target.query) {
                builder.addQueryParameter(name, value)
            }
            builder.build()
        }
    }

    private fun <R> toHttpResponse(response: Response, decoder: ResponseDecoder<R>): HttpResponse<R> {
        val headers = buildMap {
            for ((name, value) in response.headers) {
                put(name, value)
            }
        }
        return HttpResponse(
            status = response.code,
            body = readBoundedBody(response),
            headers = headers,
            decoder = decoder,
        )
    }

    // Buffer at most maxResponseBytes+1 before deciding, so an oversized (or
    // hostile) body fails instead of being read fully into memory.
    private fun readBoundedBody(response: Response): String {
        val source = response.body.source()
        source.request(maxResponseBytes + 1)
        if (source.buffer.size > maxResponseBytes) {
            throw OryClientException.UnexpectedResponse(
                IOException("The response body exceeds the $maxResponseBytes byte limit."),
            )
        }
        return response.body.string()
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val MAX_RESPONSE_BYTES = 5L * 1024 * 1024
    }
}

/**
 * Carries the session token to [SessionTokenInterceptor] as a request tag so
 * the header does not exist while user interceptors run.
 */
internal class SessionTokenTag(val value: String)

/**
 * Attaches the session token only to requests for the project origin, so a
 * redirect to another origin is followed without it and without the
 * installation ID.
 */
internal class SessionTokenInterceptor(private val projectUrl: HttpUrl) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.isSameOrigin(projectUrl)) {
            return chain.proceed(
                request.newBuilder()
                    .removeHeader("X-Session-Token")
                    .removeHeader(InstallationIdStore.HEADER)
                    .build(),
            )
        }
        val token = request.tag(SessionTokenTag::class.java) ?: return chain.proceed(request)
        return chain.proceed(request.newBuilder().header("X-Session-Token", token.value).build())
    }
}

internal fun HttpUrl.isSameOrigin(other: HttpUrl): Boolean =
    scheme == other.scheme && host == other.host && port == other.port

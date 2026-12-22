package sh.ory.oryclient.internal.network

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl

internal enum class HttpMethod { GET, POST, DELETE }

internal sealed interface RequestTarget {
    /** A path relative to the project base URL. */
    data class Path(val path: String, val query: Map<String, String> = emptyMap()) : RequestTarget

    /** An absolute URL, e.g. a flow's `ui.action`. */
    data class Url(val url: HttpUrl) : RequestTarget
}

internal sealed interface RequestAuthorization {
    data object None : RequestAuthorization

    /** Applied as `X-Session-Token` after all user extension points. */
    data class SessionToken(val token: String) : RequestAuthorization
}

/**
 * How a request's 2xx body is decoded. Only the success shape is declared
 * here — Ory answers a flow submit with `400 + the flow to re-render`, which
 * is a control path the repository decodes explicitly.
 */
internal sealed interface ResponseDecoder<R> {
    class Json<R>(val deserializer: DeserializationStrategy<R>) : ResponseDecoder<R>

    /** A 2xx with an empty (or `null`) body; anything else is unexpected. */
    data object Empty : ResponseDecoder<Unit>
}

internal class FrontendRequest<R>(
    val method: HttpMethod,
    val target: RequestTarget,
    val decoder: ResponseDecoder<R>,
    val body: JsonElement? = null,
    val authorization: RequestAuthorization = RequestAuthorization.None,
)

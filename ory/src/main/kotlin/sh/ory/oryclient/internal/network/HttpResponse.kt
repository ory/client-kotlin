package sh.ory.oryclient.internal.network

import kotlinx.serialization.DeserializationStrategy
import sh.ory.oryclient.OryClientException

/**
 * A raw server answer: status plus body, with typed decoding on demand. The
 * transport never interprets status codes — repositories do.
 */
internal class HttpResponse<R>(
    val status: Int,
    val body: String,
    headers: Map<String, String>,
    private val decoder: ResponseDecoder<R>,
) {
    /** Header names are case-insensitive on the wire; keys are lowercased here. */
    val headers: Map<String, String> = headers.mapKeys { (key, _) -> key.lowercase() }

    val isSuccessful: Boolean
        get() = status in 200..299

    /** Decodes the declared 2xx shape. */
    fun success(): R = when (decoder) {
        is ResponseDecoder.Json -> decode(decoder.deserializer)
        is ResponseDecoder.Empty -> {
            if (body.isNotBlank() && body.trim() != "null") {
                throw OryClientException.UnexpectedResponse(
                    IllegalStateException("Expected an empty response body."),
                )
            }
            @Suppress("UNCHECKED_CAST")
            Unit as R
        }
    }

    /** Decodes the body as [deserializer] — for non-2xx control paths (400 → flow). */
    fun <T> decode(deserializer: DeserializationStrategy<T>): T = try {
        OryJson.decodeFromString(deserializer, body)
    } catch (e: Exception) {
        throw OryClientException.UnexpectedResponse(e)
    }
}

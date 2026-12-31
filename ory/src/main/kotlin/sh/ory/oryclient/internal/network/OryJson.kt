package sh.ory.oryclient.internal.network

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

/**
 * The single [Json] instance for all Ory wire traffic. `ignoreUnknownKeys`
 * keeps already-shipped builds decoding responses that newer backends extend
 * with additional fields. Without `exceptionsWithDebugInfo`, a decoding error does
 * not quote the response, which can hold a session token.
 */
@OptIn(ExperimentalSerializationApi::class)
internal val OryJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    exceptionsWithDebugInfo = false
}

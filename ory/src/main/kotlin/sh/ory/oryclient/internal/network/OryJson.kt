package sh.ory.oryclient.internal.network

import kotlinx.serialization.json.Json

/**
 * The single [Json] instance for all Ory wire traffic. `ignoreUnknownKeys`
 * keeps already-shipped builds decoding responses that newer backends extend
 * with additional fields.
 */
internal val OryJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

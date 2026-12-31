package sh.ory.oryclient.internal.repositories

import java.time.Instant
import java.util.Base64
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryDeviceAuthenticationMethod
import sh.ory.oryclient.OrySession
import sh.ory.oryclient.internal.dto.ContinueWith
import sh.ory.oryclient.internal.dto.DeviceAuthnKeyContext
import sh.ory.oryclient.internal.dto.DeviceAuthnLoginBody
import sh.ory.oryclient.internal.dto.DeviceAuthnNonce
import sh.ory.oryclient.internal.dto.DeviceAuthnRegistration
import sh.ory.oryclient.internal.dto.DeviceAuthnRemovalBody
import sh.ory.oryclient.internal.dto.DeviceAuthnRotationBody
import sh.ory.oryclient.internal.dto.DeviceAuthnSecretRotation
import sh.ory.oryclient.internal.dto.DeviceAuthnSettingsBody
import sh.ory.oryclient.internal.dto.UiContainer
import sh.ory.oryclient.internal.dto.UiNode
import sh.ory.oryclient.internal.dto.UiNodeAttributes
import sh.ory.oryclient.internal.mappers.DeviceAuthnOptionsMapper
import sh.ory.oryclient.internal.mappers.SessionMapper
import sh.ory.oryclient.internal.mappers.parseInstant
import sh.ory.oryclient.internal.network.FrontendRequests
import sh.ory.oryclient.internal.network.OryJson

/** The nonce a device key attests over or signs, and where to submit the result. */
internal class DeviceChallenge(
    val actionUrl: HttpUrl,
    val nonce: ByteArray,
    val identityId: String?,
    /** The device keys a login flow lets sign in without a password; `null` when Ory sends no list. */
    val firstFactorMethods: Set<OryDeviceAuthenticationMethod>? = null,
)

internal class DeviceLogin(
    val session: OrySession,
    val token: String?,
)

/** A `pin_secret` Ory issued, HPKE-sealed to the transport key of the enrollment or rotation. */
internal class SealedPinSecret(
    val enc: ByteArray,
    val ciphertext: ByteArray,
)

internal class PinEnrollment(
    /** The `client_key_id`s the identity holds after the enrollment. */
    val keyIds: Set<String>,
    val sealed: SealedPinSecret,
)

/** The identity's device keys, as the removal nodes of a settings flow list them. */
internal class DeviceKeyListing(
    val keys: List<ListedDeviceKey>,
    /** The identity the settings flow belongs to. */
    val identityId: String,
    /**
     * The id of every listed key; `null` when the flow does not render the device-authn form, so it
     * says nothing about which keys exist.
     */
    val keyIds: Set<String>?,
)

/** A device key as a removal node of a settings flow lists it. */
internal data class ListedDeviceKey(
    val clientKeyId: String,
    val name: String,
    val createdAt: Instant?,
    val platform: String,
    val state: String,
    /** `null` for a key enrolled before Ory recorded it. */
    val userVerification: String?,
)

internal interface DeviceAuthnRepository {
    suspend fun enrollmentChallenge(sessionToken: String): DeviceChallenge

    /** Returns the `client_key_id`s the identity holds after the enrollment. */
    suspend fun submitEnrollment(
        actionUrl: HttpUrl,
        deviceName: String,
        certificateChain: List<ByteArray>,
        userVerification: String,
        sessionToken: String,
    ): Set<String>

    /**
     * Registers a PIN key whose attestation covers the challenge bound to [transportPublicKey].
     *
     * @throws OryClientException.DeviceAuthentication.NotEnabled when Ory issued no `pin_secret`.
     */
    suspend fun submitPinEnrollment(
        actionUrl: HttpUrl,
        deviceName: String,
        certificateChain: List<ByteArray>,
        transportPublicKey: ByteArray,
        sessionToken: String,
    ): PinEnrollment

    /**
     * Re-issues the `pin_secret` of the PIN key [clientKeyId], whose [signature] covers the settings
     * flow's nonce ‖ [transportPublicKey].
     *
     * @throws OryClientException.DeviceAuthentication.NotEnabled when Ory issued no `pin_secret`.
     */
    suspend fun submitPinRotation(
        actionUrl: HttpUrl,
        clientKeyId: String,
        signature: ByteArray,
        transportPublicKey: ByteArray,
        sessionToken: String,
    ): SealedPinSecret

    suspend fun stepUpChallenge(sessionToken: String): DeviceChallenge

    /**
     * The challenge of a login flow without a session, for a first-factor device login, with the
     * flow's first-factor list.
     */
    suspend fun firstFactorChallenge(): DeviceChallenge

    /** [pinProof] goes with a PIN key's signature only. */
    suspend fun submitDeviceLogin(
        actionUrl: HttpUrl,
        clientKeyId: String,
        signature: ByteArray,
        pinProof: ByteArray?,
        sessionToken: String?,
    ): DeviceLogin

    /** The identity's device keys, from the removal nodes of a new settings flow. */
    suspend fun listDeviceKeys(sessionToken: String): DeviceKeyListing

    /** Removes the key [clientKeyId] from the identity through a new settings flow. */
    suspend fun removeDeviceKey(clientKeyId: String, sessionToken: String)
}

internal class LiveDeviceAuthnRepository(
    private val gateway: FrontendGateway,
) : DeviceAuthnRepository {

    override suspend fun enrollmentChallenge(sessionToken: String): DeviceChallenge {
        val flow = gateway.decoded(gateway.send(FrontendRequests.createSettingsFlow(sessionToken)))
        return challenge(flow.ui, identityId = flow.identity.id)
    }

    override suspend fun submitEnrollment(
        actionUrl: HttpUrl,
        deviceName: String,
        certificateChain: List<ByteArray>,
        userVerification: String,
        sessionToken: String,
    ): Set<String> {
        val body = DeviceAuthnSettingsBody(
            method = METHOD,
            register = DeviceAuthnRegistration(
                deviceName = deviceName,
                certificateChain = certificateChain.map(Base64.getEncoder()::encodeToString),
                userVerification = userVerification,
                version = REGISTRATION_VERSION,
            ),
        )
        val flow = gateway.decoded(gateway.send(FrontendRequests.submitDeviceEnrollment(actionUrl, body, sessionToken)))
        return flow.ui.nodes.mapNotNull(::removalKeyId).toSet()
    }

    override suspend fun submitPinEnrollment(
        actionUrl: HttpUrl,
        deviceName: String,
        certificateChain: List<ByteArray>,
        transportPublicKey: ByteArray,
        sessionToken: String,
    ): PinEnrollment {
        val body = DeviceAuthnSettingsBody(
            method = METHOD,
            register = DeviceAuthnRegistration(
                deviceName = deviceName,
                certificateChain = certificateChain.map(Base64.getEncoder()::encodeToString),
                userVerification = PIN_USER_VERIFICATION,
                version = REGISTRATION_VERSION,
                pinProtected = true,
                transportPublicKey = Base64.getEncoder().encodeToString(transportPublicKey),
            ),
        )
        val flow = gateway.decoded(gateway.send(FrontendRequests.submitDeviceEnrollment(actionUrl, body, sessionToken)))
        return PinEnrollment(
            keyIds = flow.ui.nodes.mapNotNull(::removalKeyId).toSet(),
            sealed = sealedPinSecret(flow.continueWith),
        )
    }

    override suspend fun submitPinRotation(
        actionUrl: HttpUrl,
        clientKeyId: String,
        signature: ByteArray,
        transportPublicKey: ByteArray,
        sessionToken: String,
    ): SealedPinSecret {
        val body = DeviceAuthnRotationBody(
            method = METHOD,
            rotateSecret = DeviceAuthnSecretRotation(
                clientKeyId = clientKeyId,
                transportPublicKey = Base64.getEncoder().encodeToString(transportPublicKey),
                signature = Base64.getEncoder().encodeToString(signature),
            ),
        )
        val flow = gateway.decoded(gateway.send(FrontendRequests.submitPinRotation(actionUrl, body, sessionToken)))
        return sealedPinSecret(flow.continueWith)
    }

    override suspend fun stepUpChallenge(sessionToken: String): DeviceChallenge {
        val request = FrontendRequests.createLoginFlow(aal = OryAuthenticatorAssuranceLevel.AAL2, sessionToken = sessionToken)
        val flow = gateway.decoded(gateway.send(request))
        return challenge(flow.ui, identityId = null)
    }

    override suspend fun firstFactorChallenge(): DeviceChallenge {
        val flow = gateway.decoded(gateway.send(FrontendRequests.createLoginFlow()))
        return DeviceChallenge(
            actionUrl = actionUrl(flow.ui),
            nonce = nonce(flow.ui.nodes),
            identityId = null,
            firstFactorMethods = DeviceAuthnOptionsMapper.firstFactorMethods(
                stringValue(flow.ui.nodes, DeviceAuthnOptionsMapper.NODE_NAME),
            ),
        )
    }

    override suspend fun submitDeviceLogin(
        actionUrl: HttpUrl,
        clientKeyId: String,
        signature: ByteArray,
        pinProof: ByteArray?,
        sessionToken: String?,
    ): DeviceLogin {
        val body = DeviceAuthnLoginBody(
            method = METHOD,
            clientKeyId = clientKeyId,
            signature = Base64.getEncoder().encodeToString(signature),
            pinProof = pinProof?.let(Base64.getEncoder()::encodeToString),
        )
        val login = gateway.decoded(gateway.send(FrontendRequests.submitDeviceLogin(actionUrl, body, sessionToken)))
        return DeviceLogin(SessionMapper.map(login.session), login.sessionToken)
    }

    override suspend fun listDeviceKeys(sessionToken: String): DeviceKeyListing {
        val flow = gateway.decoded(gateway.send(FrontendRequests.createSettingsFlow(sessionToken)))
        val keys = flow.ui.nodes.mapNotNull(::listedKey)
        val rendersDeviceAuthn = stringValue(flow.ui.nodes, NONCE_NODE) != null
        return DeviceKeyListing(
            keys = keys,
            identityId = flow.identity.id,
            keyIds = if (rendersDeviceAuthn) keys.map(ListedDeviceKey::clientKeyId).toSet() else null,
        )
    }

    override suspend fun removeDeviceKey(clientKeyId: String, sessionToken: String) {
        val flow = gateway.decoded(gateway.send(FrontendRequests.createSettingsFlow(sessionToken)))
        val body = DeviceAuthnRemovalBody(method = METHOD, remove = clientKeyId)
        gateway.decoded(gateway.send(FrontendRequests.submitDeviceRemoval(actionUrl(flow.ui), body, sessionToken)))
    }

    private fun challenge(ui: UiContainer, identityId: String?): DeviceChallenge =
        DeviceChallenge(actionUrl(ui), nonce(ui.nodes), identityId)

    private fun actionUrl(ui: UiContainer): HttpUrl = ui.action.toHttpUrlOrNull()
        ?: throw OryClientException.UnexpectedResponse(IllegalStateException("The flow has no valid action URL."))

    // The node holds base64 of {"nonce": "<base64>"}; keys attest over and sign the inner bytes.
    private fun nonce(nodes: List<UiNode>): ByteArray {
        val input = nodes
            .map { it.attributes }
            .filterIsInstance<UiNodeAttributes.Input>()
            .firstOrNull { it.name == NONCE_NODE }
            ?: throw OryClientException.DeviceAuthentication.NotEnabled()
        val value = (input.value as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw OryClientException.UnexpectedResponse(IllegalStateException("The device nonce is not a string."))
        return try {
            val envelope = Base64.getDecoder().decode(value).toString(Charsets.UTF_8)
            Base64.getDecoder().decode(OryJson.decodeFromString(DeviceAuthnNonce.serializer(), envelope).nonce)
        } catch (e: IllegalArgumentException) {
            throw OryClientException.UnexpectedResponse(e)
        } catch (e: SerializationException) {
            throw OryClientException.UnexpectedResponse(e)
        }
    }

    private fun stringValue(nodes: List<UiNode>, name: String): String? = nodes
        .map { it.attributes }
        .filterIsInstance<UiNodeAttributes.Input>()
        .firstOrNull { it.name == name }
        ?.let { (it.value as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content }

    private fun sealedPinSecret(continueWith: List<ContinueWith>?): SealedPinSecret {
        val entry = continueWith.orEmpty().filterIsInstance<ContinueWith.PinEntryUi>().firstOrNull()
            ?: throw OryClientException.DeviceAuthentication.NotEnabled()
        val enc = entry.data?.enc
        val ciphertext = entry.data?.ciphertext
        if (enc == null || ciphertext == null) {
            throw OryClientException.UnexpectedResponse(IllegalStateException("The sealed PIN secret is incomplete."))
        }
        return try {
            SealedPinSecret(Base64.getDecoder().decode(enc), Base64.getDecoder().decode(ciphertext))
        } catch (e: IllegalArgumentException) {
            throw OryClientException.UnexpectedResponse(e)
        }
    }

    // Each key of the identity has a node that removes it, whose value is the key id. Its label
    // context describes the key; a key whose details cannot be read still lists with its id.
    private fun listedKey(node: UiNode): ListedDeviceKey? {
        val clientKeyId = removalKeyId(node) ?: return null
        val details = (node.meta.label?.context as? JsonObject)?.let(::keyDetails)
        return ListedDeviceKey(
            clientKeyId = clientKeyId,
            name = details?.deviceName.orEmpty(),
            createdAt = parseInstant(details?.createdAt),
            platform = details?.deviceType.orEmpty(),
            state = details?.state.orEmpty(),
            userVerification = details?.userVerification,
        )
    }

    private fun removalKeyId(node: UiNode): String? {
        val input = node.attributes as? UiNodeAttributes.Input ?: return null
        if (input.name != REMOVE_NODE) return null
        return (input.value as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }
    }

    private fun keyDetails(context: JsonObject): DeviceAuthnKeyContext? = try {
        OryJson.decodeFromJsonElement(DeviceAuthnKeyContext.serializer(), context)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val METHOD = "deviceauthn"
        const val NONCE_NODE = "deviceauthn_nonce"
        const val REMOVE_NODE = "deviceauthn_remove"
        const val REGISTRATION_VERSION = 1
        const val PIN_USER_VERIFICATION = "pin"
    }
}

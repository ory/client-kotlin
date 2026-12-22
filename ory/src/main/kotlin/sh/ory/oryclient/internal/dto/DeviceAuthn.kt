package sh.ory.oryclient.internal.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The `deviceauthn_nonce` node's value, after base64 decoding: the nonce, base64 again. */
@Serializable
internal data class DeviceAuthnNonce(
    val nonce: String,
)

@Serializable
internal data class DeviceAuthnSettingsBody(
    val method: String,
    @SerialName("deviceauthn_register") val register: DeviceAuthnRegistration,
)

@Serializable
internal data class DeviceAuthnRegistration(
    @SerialName("device_name") val deviceName: String,
    /** The DER attestation certificates, base64, leaf first. */
    @SerialName("certificate_chain_android") val certificateChain: List<String>,
    @SerialName("user_verification") val userVerification: String,
    val version: Int,
    @SerialName("pin_protected") val pinProtected: Boolean? = null,
    /** The raw X25519 public key Ory seals the `pin_secret` to, base64. */
    @SerialName("transport_public_key") val transportPublicKey: String? = null,
)

@Serializable
internal data class DeviceAuthnRotationBody(
    val method: String,
    @SerialName("rotate_secret") val rotateSecret: DeviceAuthnSecretRotation,
)

@Serializable
internal data class DeviceAuthnSecretRotation(
    @SerialName("client_key_id") val clientKeyId: String,
    /** The raw X25519 public key Ory seals the new `pin_secret` to, base64. */
    @SerialName("transport_public_key") val transportPublicKey: String,
    /** The ASN.1 DER ECDSA signature over the raw nonce ‖ transport public key, base64. */
    val signature: String,
)

@Serializable
internal data class DeviceAuthnRemovalBody(
    val method: String,
    @SerialName("deviceauthn_remove") val remove: String,
)

/** A key's details in the label context of the `deviceauthn_remove` node that removes it. */
@Serializable
internal data class DeviceAuthnKeyContext(
    @SerialName("device_name") val deviceName: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("device_type") val deviceType: String? = null,
    val state: String? = null,
    @SerialName("user_verification") val userVerification: String? = null,
)

@Serializable
internal data class DeviceAuthnLoginBody(
    val method: String,
    @SerialName("client_key_id") val clientKeyId: String,
    /** The ASN.1 DER ECDSA signature over the raw nonce, base64. */
    val signature: String,
    /** Only a PIN key sends one; Ory rejects it for any other key. */
    @SerialName("pin_proof") val pinProof: String? = null,
)

/** The `deviceauthn_options` node's value: the user verifications that sign in without a password, per platform. */
@Serializable
internal data class DeviceAuthnOptions(
    @SerialName("first_factor_user_verification") val firstFactorUserVerification: Map<String, List<String>>? = null,
)

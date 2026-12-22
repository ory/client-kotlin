package sh.ory.oryclient.internal.network

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import okhttp3.HttpUrl
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.internal.dto.DeviceAuthnLoginBody
import sh.ory.oryclient.internal.dto.DeviceAuthnRemovalBody
import sh.ory.oryclient.internal.dto.DeviceAuthnRotationBody
import sh.ory.oryclient.internal.dto.DeviceAuthnSettingsBody
import sh.ory.oryclient.internal.dto.LoginFlow
import sh.ory.oryclient.internal.dto.PerformNativeLogoutBody
import sh.ory.oryclient.internal.dto.RecoveryFlow
import sh.ory.oryclient.internal.dto.RegistrationFlow
import sh.ory.oryclient.internal.dto.Session
import sh.ory.oryclient.internal.dto.SettingsFlow
import sh.ory.oryclient.internal.dto.SuccessfulNativeLogin
import sh.ory.oryclient.internal.dto.SuccessfulNativeRegistration
import sh.ory.oryclient.internal.dto.VerificationFlow

internal object FrontendPath {
    const val LOGIN_API = "/self-service/login/api"
    const val LOGIN_FLOWS = "/self-service/login/flows"
    const val REGISTRATION_API = "/self-service/registration/api"
    const val REGISTRATION_FLOWS = "/self-service/registration/flows"
    const val VERIFICATION_API = "/self-service/verification/api"
    const val VERIFICATION_FLOWS = "/self-service/verification/flows"
    const val RECOVERY_API = "/self-service/recovery/api"
    const val RECOVERY_FLOWS = "/self-service/recovery/flows"
    const val SETTINGS_API = "/self-service/settings/api"
    const val SETTINGS_FLOWS = "/self-service/settings/flows"
    const val LOGOUT_API = "/self-service/logout/api"
    const val WHOAMI = "/sessions/whoami"
}

internal object FrontendRequests {

    fun createLoginFlow(
        refresh: Boolean = false,
        aal: OryAuthenticatorAssuranceLevel? = null,
        sessionToken: String? = null,
    ): FrontendRequest<LoginFlow> = FrontendRequest(
        method = HttpMethod.GET,
        target = RequestTarget.Path(
            FrontendPath.LOGIN_API,
            query = buildMap {
                if (refresh) put("refresh", "true")
                aal?.let { put("aal", it.wireValue) }
            },
        ),
        decoder = ResponseDecoder.Json(LoginFlow.serializer()),
        authorization = sessionToken
            ?.let { RequestAuthorization.SessionToken(it) }
            ?: RequestAuthorization.None,
    )

    fun getLoginFlow(id: String): FrontendRequest<LoginFlow> = FrontendRequest(
        method = HttpMethod.GET,
        target = RequestTarget.Path(FrontendPath.LOGIN_FLOWS, query = mapOf("id" to id)),
        decoder = ResponseDecoder.Json(LoginFlow.serializer()),
    )

    fun submitLogin(
        actionUrl: HttpUrl,
        fields: Map<String, String>,
        sessionToken: String?,
    ): FrontendRequest<SuccessfulNativeLogin> = FrontendRequest(
        method = HttpMethod.POST,
        target = RequestTarget.Url(actionUrl),
        decoder = ResponseDecoder.Json(SuccessfulNativeLogin.serializer()),
        body = OryJson.encodeToJsonElement(
            MapSerializer(String.serializer(), String.serializer()),
            fields,
        ),
        authorization = sessionToken
            ?.let { RequestAuthorization.SessionToken(it) }
            ?: RequestAuthorization.None,
    )

    fun createRegistrationFlow(): FrontendRequest<RegistrationFlow> = FrontendRequest(
        method = HttpMethod.GET,
        target = RequestTarget.Path(FrontendPath.REGISTRATION_API),
        decoder = ResponseDecoder.Json(RegistrationFlow.serializer()),
    )

    fun getRegistrationFlow(id: String): FrontendRequest<RegistrationFlow> = FrontendRequest(
        method = HttpMethod.GET,
        target = RequestTarget.Path(FrontendPath.REGISTRATION_FLOWS, query = mapOf("id" to id)),
        decoder = ResponseDecoder.Json(RegistrationFlow.serializer()),
    )

    fun submitRegistration(
        actionUrl: HttpUrl,
        fields: Map<String, String>,
        sessionToken: String?,
    ): FrontendRequest<SuccessfulNativeRegistration> = FrontendRequest(
        method = HttpMethod.POST,
        target = RequestTarget.Url(actionUrl),
        decoder = ResponseDecoder.Json(SuccessfulNativeRegistration.serializer()),
        body = OryJson.encodeToJsonElement(
            MapSerializer(String.serializer(), String.serializer()),
            fields,
        ),
        authorization = sessionToken
            ?.let { RequestAuthorization.SessionToken(it) }
            ?: RequestAuthorization.None,
    )

    fun createVerificationFlow(): FrontendRequest<VerificationFlow> = FrontendRequest(
        method = HttpMethod.GET,
        target = RequestTarget.Path(FrontendPath.VERIFICATION_API),
        decoder = ResponseDecoder.Json(VerificationFlow.serializer()),
    )

    fun getVerificationFlow(id: String): FrontendRequest<VerificationFlow> = FrontendRequest(
        method = HttpMethod.GET,
        target = RequestTarget.Path(FrontendPath.VERIFICATION_FLOWS, query = mapOf("id" to id)),
        decoder = ResponseDecoder.Json(VerificationFlow.serializer()),
    )

    /** Verification is state-driven: both a 2xx and a 400 return the flow. */
    fun submitVerification(
        actionUrl: HttpUrl,
        fields: Map<String, String>,
    ): FrontendRequest<VerificationFlow> = FrontendRequest(
        method = HttpMethod.POST,
        target = RequestTarget.Url(actionUrl),
        decoder = ResponseDecoder.Json(VerificationFlow.serializer()),
        body = OryJson.encodeToJsonElement(
            MapSerializer(String.serializer(), String.serializer()),
            fields,
        ),
    )

    fun createRecoveryFlow(): FrontendRequest<RecoveryFlow> = FrontendRequest(
        method = HttpMethod.GET,
        target = RequestTarget.Path(FrontendPath.RECOVERY_API),
        decoder = ResponseDecoder.Json(RecoveryFlow.serializer()),
    )

    fun getRecoveryFlow(id: String): FrontendRequest<RecoveryFlow> = FrontendRequest(
        method = HttpMethod.GET,
        target = RequestTarget.Path(FrontendPath.RECOVERY_FLOWS, query = mapOf("id" to id)),
        decoder = ResponseDecoder.Json(RecoveryFlow.serializer()),
    )

    /** Recovery is state-driven: both a 2xx and a 400 return the flow. */
    fun submitRecovery(
        actionUrl: HttpUrl,
        fields: Map<String, String>,
    ): FrontendRequest<RecoveryFlow> = FrontendRequest(
        method = HttpMethod.POST,
        target = RequestTarget.Url(actionUrl),
        decoder = ResponseDecoder.Json(RecoveryFlow.serializer()),
        body = OryJson.encodeToJsonElement(
            MapSerializer(String.serializer(), String.serializer()),
            fields,
        ),
    )

    fun createSettingsFlow(sessionToken: String): FrontendRequest<SettingsFlow> = FrontendRequest(
        method = HttpMethod.GET,
        target = RequestTarget.Path(FrontendPath.SETTINGS_API),
        decoder = ResponseDecoder.Json(SettingsFlow.serializer()),
        authorization = RequestAuthorization.SessionToken(sessionToken),
    )

    fun getSettingsFlow(id: String, sessionToken: String): FrontendRequest<SettingsFlow> = FrontendRequest(
        method = HttpMethod.GET,
        target = RequestTarget.Path(FrontendPath.SETTINGS_FLOWS, query = mapOf("id" to id)),
        decoder = ResponseDecoder.Json(SettingsFlow.serializer()),
        authorization = RequestAuthorization.SessionToken(sessionToken),
    )

    /** A 2xx carries the saved flow; a 400 carries the flow to re-render. */
    fun submitSettings(
        actionUrl: HttpUrl,
        fields: Map<String, String>,
        sessionToken: String,
    ): FrontendRequest<SettingsFlow> = FrontendRequest(
        method = HttpMethod.POST,
        target = RequestTarget.Url(actionUrl),
        decoder = ResponseDecoder.Json(SettingsFlow.serializer()),
        body = OryJson.encodeToJsonElement(
            MapSerializer(String.serializer(), String.serializer()),
            fields,
        ),
        authorization = RequestAuthorization.SessionToken(sessionToken),
    )

    fun submitDeviceEnrollment(
        actionUrl: HttpUrl,
        body: DeviceAuthnSettingsBody,
        sessionToken: String,
    ): FrontendRequest<SettingsFlow> = FrontendRequest(
        method = HttpMethod.POST,
        target = RequestTarget.Url(actionUrl),
        decoder = ResponseDecoder.Json(SettingsFlow.serializer()),
        body = OryJson.encodeToJsonElement(DeviceAuthnSettingsBody.serializer(), body),
        authorization = RequestAuthorization.SessionToken(sessionToken),
    )

    fun submitPinRotation(
        actionUrl: HttpUrl,
        body: DeviceAuthnRotationBody,
        sessionToken: String,
    ): FrontendRequest<SettingsFlow> = FrontendRequest(
        method = HttpMethod.POST,
        target = RequestTarget.Url(actionUrl),
        decoder = ResponseDecoder.Json(SettingsFlow.serializer()),
        body = OryJson.encodeToJsonElement(DeviceAuthnRotationBody.serializer(), body),
        authorization = RequestAuthorization.SessionToken(sessionToken),
    )

    fun submitDeviceRemoval(
        actionUrl: HttpUrl,
        body: DeviceAuthnRemovalBody,
        sessionToken: String,
    ): FrontendRequest<SettingsFlow> = FrontendRequest(
        method = HttpMethod.POST,
        target = RequestTarget.Url(actionUrl),
        decoder = ResponseDecoder.Json(SettingsFlow.serializer()),
        body = OryJson.encodeToJsonElement(DeviceAuthnRemovalBody.serializer(), body),
        authorization = RequestAuthorization.SessionToken(sessionToken),
    )

    /** A step-up sends the session token; a first-factor login has none. */
    fun submitDeviceLogin(
        actionUrl: HttpUrl,
        body: DeviceAuthnLoginBody,
        sessionToken: String?,
    ): FrontendRequest<SuccessfulNativeLogin> = FrontendRequest(
        method = HttpMethod.POST,
        target = RequestTarget.Url(actionUrl),
        decoder = ResponseDecoder.Json(SuccessfulNativeLogin.serializer()),
        body = OryJson.encodeToJsonElement(DeviceAuthnLoginBody.serializer(), body),
        authorization = sessionToken
            ?.let { RequestAuthorization.SessionToken(it) }
            ?: RequestAuthorization.None,
    )

    fun whoami(sessionToken: String): FrontendRequest<Session> = FrontendRequest(
        method = HttpMethod.GET,
        target = RequestTarget.Path(FrontendPath.WHOAMI),
        decoder = ResponseDecoder.Json(Session.serializer()),
        authorization = RequestAuthorization.SessionToken(sessionToken),
    )

    /** Native logout carries the token in the body, not the header. */
    fun nativeLogout(sessionToken: String): FrontendRequest<Unit> = FrontendRequest(
        method = HttpMethod.DELETE,
        target = RequestTarget.Path(FrontendPath.LOGOUT_API),
        decoder = ResponseDecoder.Empty,
        body = OryJson.encodeToJsonElement(
            PerformNativeLogoutBody.serializer(),
            PerformNativeLogoutBody(sessionToken),
        ),
    )
}

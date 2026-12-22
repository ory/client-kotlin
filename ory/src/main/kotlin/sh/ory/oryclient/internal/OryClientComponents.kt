package sh.ory.oryclient.internal

import sh.ory.oryclient.OryClientConfiguration
import sh.ory.oryclient.OrySessionStorage
import sh.ory.oryclient.internal.deviceauthn.AndroidBiometricPrompter
import sh.ory.oryclient.internal.deviceauthn.AndroidKeystoreDeviceKeys
import sh.ory.oryclient.internal.deviceauthn.AndroidKeystorePinSealingKeys
import sh.ory.oryclient.internal.deviceauthn.BiometricPrompter
import sh.ory.oryclient.internal.deviceauthn.DeviceKeyRecords
import sh.ory.oryclient.internal.deviceauthn.DeviceKeys
import sh.ory.oryclient.internal.deviceauthn.DevicePinVault
import sh.ory.oryclient.internal.deviceauthn.PinSealingKeys
import sh.ory.oryclient.internal.deviceauthn.SharedPreferencesDeviceKeyRecords
import sh.ory.oryclient.internal.network.ClientIdentification
import sh.ory.oryclient.internal.network.InstallationIdStore
import sh.ory.oryclient.internal.network.OkHttpHttpClient
import sh.ory.oryclient.internal.repositories.DeviceAuthnRepository
import sh.ory.oryclient.internal.repositories.FrontendGateway
import sh.ory.oryclient.internal.repositories.LiveDeviceAuthnRepository
import sh.ory.oryclient.internal.repositories.LiveLoginRepository
import sh.ory.oryclient.internal.repositories.LiveRecoveryRepository
import sh.ory.oryclient.internal.repositories.LiveRegistrationRepository
import sh.ory.oryclient.internal.repositories.LiveSessionRepository
import sh.ory.oryclient.internal.repositories.LiveSettingsRepository
import sh.ory.oryclient.internal.repositories.LiveVerificationRepository
import sh.ory.oryclient.internal.repositories.LoginRepository
import sh.ory.oryclient.internal.repositories.RecoveryRepository
import sh.ory.oryclient.internal.repositories.RegistrationRepository
import sh.ory.oryclient.internal.repositories.SessionRepository
import sh.ory.oryclient.internal.repositories.SettingsRepository
import sh.ory.oryclient.internal.repositories.VerificationRepository

internal class OryClientComponents(
    val loginRepository: LoginRepository,
    val registrationRepository: RegistrationRepository,
    val verificationRepository: VerificationRepository,
    val recoveryRepository: RecoveryRepository,
    val settingsRepository: SettingsRepository,
    val sessionRepository: SessionRepository,
    val storage: OrySessionStorage,
    val deviceAuthnRepository: DeviceAuthnRepository,
    val deviceAuthn: DeviceAuthnComponents? = null,
) {
    companion object {
        fun live(configuration: OryClientConfiguration): OryClientComponents {
            val gateway = FrontendGateway(
                OkHttpHttpClient(
                    configuration.baseUrl,
                    configuration.okHttpClient,
                    ClientIdentification.headerValue(),
                    configuration.applicationContext
                        ?.takeIf { configuration.sendsInstallationId }
                        ?.let(InstallationIdStore::shared),
                ),
            )
            return OryClientComponents(
                loginRepository = LiveLoginRepository(gateway),
                registrationRepository = LiveRegistrationRepository(gateway),
                verificationRepository = LiveVerificationRepository(gateway),
                recoveryRepository = LiveRecoveryRepository(gateway),
                settingsRepository = LiveSettingsRepository(gateway),
                sessionRepository = LiveSessionRepository(gateway),
                storage = configuration.sessionStorage,
                deviceAuthnRepository = LiveDeviceAuthnRepository(gateway),
                deviceAuthn = configuration.applicationContext?.let { context ->
                    DeviceAuthnComponents(
                        keys = AndroidKeystoreDeviceKeys(),
                        records = SharedPreferencesDeviceKeyRecords(context, configuration.projectUrl),
                        prompter = AndroidBiometricPrompter(context),
                        pinSealingKeys = AndroidKeystorePinSealingKeys(),
                    )
                },
            )
        }
    }
}

/** What device keys on this device need; `null` in [OryClientComponents] without a context. */
internal class DeviceAuthnComponents(
    val keys: DeviceKeys,
    val records: DeviceKeyRecords,
    val prompter: BiometricPrompter,
    pinSealingKeys: PinSealingKeys,
) {
    val pinVault = DevicePinVault(pinSealingKeys, sealingKeyAliasPrefix = "${records.scope}.pin.")
}

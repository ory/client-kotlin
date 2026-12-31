package sh.ory.oryclient

import java.io.IOException
import java.security.KeyStoreException
import java.security.MessageDigest
import java.security.UnrecoverableKeyException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import sh.ory.oryclient.internal.DeviceAuthnComponents
import sh.ory.oryclient.internal.OryClientComponents
import sh.ory.oryclient.internal.deviceauthn.DeviceKeyRecord
import sh.ory.oryclient.internal.deviceauthn.DevicePinVault
import sh.ory.oryclient.internal.deviceauthn.PinProof
import sh.ory.oryclient.internal.repositories.DeviceLogin
import sh.ory.oryclient.internal.repositories.ListedDeviceKey
import sh.ory.oryclient.support.FakeBiometricPrompter
import sh.ory.oryclient.support.FakeDeviceAuthnRepository
import sh.ory.oryclient.support.FakeDeviceKeys
import sh.ory.oryclient.support.FakeLoginRepository
import sh.ory.oryclient.support.FakePinSealingKeys
import sh.ory.oryclient.support.FakeRecoveryRepository
import sh.ory.oryclient.support.FakeRegistrationRepository
import sh.ory.oryclient.support.FakeSessionRepository
import sh.ory.oryclient.support.FakeSettingsRepository
import sh.ory.oryclient.support.FakeVerificationRepository
import sh.ory.oryclient.support.InMemoryDeviceKeyRecords
import sh.ory.oryclient.support.sessionOf
import sh.ory.oryclient.support.testActivity

class OryClientDeviceAuthnTest {

    private val storage = InMemorySessionStorage()
    private val sessionRepository = FakeSessionRepository().apply {
        sessionResult = Result.success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL1))
    }
    private val keys = FakeDeviceKeys()
    private val records = InMemoryDeviceKeyRecords()
    private val repository = FakeDeviceAuthnRepository()
    private val prompter = FakeBiometricPrompter()
    private val sealingKeys = FakePinSealingKeys()

    private fun client(
        deviceAuthn: DeviceAuthnComponents? = DeviceAuthnComponents(keys, records, prompter, sealingKeys),
        configure: OryClientConfiguration.Options.() -> Unit = {},
    ): OryClient = OryClient(
        configuration = OryClientConfiguration("https://example.projects.oryapis.com", storage) {
            biometricPromptTitle = "Sign in to Example"
            configure()
        },
        components = OryClientComponents(
            loginRepository = FakeLoginRepository(),
            registrationRepository = FakeRegistrationRepository(),
            verificationRepository = FakeVerificationRepository(),
            recoveryRepository = FakeRecoveryRepository(),
            settingsRepository = FakeSettingsRepository(),
            sessionRepository = sessionRepository,
            storage = storage,
            deviceAuthnRepository = repository,
            deviceAuthn = deviceAuthn,
        ),
    )

    /** The server lists every key this device created, as after a successful enrollment. */
    private fun serverListsKeysOnDevice() {
        repository.enrolledKeyIds = { keys.aliases.map(keys::keyId).toSet() }
    }

    /** Like [serverListsKeysOnDevice], and Ory seals a `pin_secret` for the newest key. */
    private fun serverIssuesPinSecrets() {
        serverListsKeysOnDevice()
        repository.pinKeyId = { keys.keyId(keys.challenges.keys.last()) }
    }

    private suspend fun enrolledRecord(
        alias: String = "earlier-key",
        identityId: String = "identity-1",
        userVerification: OryDeviceUserVerification = OryDeviceUserVerification.None,
    ): DeviceKeyRecord {
        val record = DeviceKeyRecord(
            schemaVersion = DeviceKeyRecord.SCHEMA_VERSION,
            clientKeyId = keys.preload(alias),
            keyAlias = alias,
            userVerification = userVerification.value,
            identityId = identityId,
        )
        records.write(record)
        return record
    }

    /** A PIN key on this device whose secret is [FakeDeviceAuthnRepository.pinSecret] under [pin]. */
    private suspend fun enrolledPinRecord(pin: String = PIN, alias: String = "pin-key"): DeviceKeyRecord {
        val record = DeviceKeyRecord(
            schemaVersion = DeviceKeyRecord.SCHEMA_VERSION,
            clientKeyId = keys.preload(alias),
            keyAlias = alias,
            userVerification = OryDeviceUserVerification.Pin.value,
            identityId = "identity-1",
            pinSecret = DevicePinVault(sealingKeys, "test.pin.").seal(repository.pinSecret.copyOf(), pin.toByteArray()),
        )
        records.write(record)
        return record
    }

    private fun pinProof(clientKeyId: String, nonce: String): ByteArray =
        PinProof.compute(repository.pinSecret, clientKeyId, nonce.toByteArray())

    private fun pinRejection(): OryClientException.Server = OryClientException.Server(
        status = 400,
        errorId = null,
        messages = listOf(
            OryUiMessage(id = OryUiMessageId(4_000_044), text = "The device key could not be verified.", kind = OryUiMessage.Kind.Error),
        ),
    )

    // Availability

    @Test
    fun `device authentication is unavailable without a context`() = runTest {
        storage.store("ory_st_1")
        val client = client(deviceAuthn = null)

        assertFalse(client.isDeviceAuthenticationAvailable)
        assertFailsWith<OryClientException.DeviceAuthentication.Unavailable> { client.enrollDevice("Pixel 9") }
        assertEquals(OryDeviceEnrollmentState.NotEnrolled, client.deviceEnrollment())
    }

    @Test
    fun `device authentication is available when the Keystore is`() {
        assertTrue(client().isDeviceAuthenticationAvailable)

        keys.isAvailable = false
        assertFalse(client().isDeviceAuthenticationAvailable)
    }

    // Enrollment

    @Test
    fun `enrollDevice attests over the raw server nonce and registers the chain`() = runTest {
        // Given a signed-in user and a project with device authentication
        storage.store("ory_st_1")
        serverListsKeysOnDevice()

        // When this device enrolls
        client().enrollDevice("Pixel 9")

        // Then the key was attested over the nonce itself and its chain registered, leaf first
        val alias = keys.aliases.single()
        assertContentEquals("nonce".toByteArray(), keys.challenges[alias])
        val (name, chain) = assertNotNull(repository.lastEnrollment)
        assertEquals("Pixel 9", name)
        assertEquals(listOf(FakeDeviceKeys.LEAF.toList(), FakeDeviceKeys.ROOT.toList()), chain.map { it.toList() })
        // And the record names Ory's id for the key and the identity it belongs to
        val record = assertNotNull(records.record)
        assertEquals(keys.keyId(alias), record.clientKeyId)
        assertEquals(alias, record.keyAlias)
        assertEquals("identity-1", record.identityId)
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.None), client().deviceEnrollment())
    }

    @Test
    fun `enrollDevice at AAL1 steps up with the new key and returns the AAL2 session`() = runTest {
        // Given a signed-in user at AAL1
        storage.store("aal1-token")
        serverListsKeysOnDevice()

        // When this device enrolls
        val result = client().enrollDevice("Pixel 9")

        // Then the new key signed the AAL2 login flow's nonce with the session's token
        val record = assertNotNull(records.record)
        assertEquals(1, repository.stepUpChallenges)
        val (keyId, signature, token) = assertNotNull(repository.lastLogin)
        assertEquals(record.clientKeyId, keyId)
        assertEquals("aal1-token", token)
        assertTrue(keys.verifies(record.keyAlias, "step-up-nonce".toByteArray(), signature))
        // And the upgraded token replaced the stored one, and the AAL2 session is returned
        assertEquals("aal2-token", storage.sessionToken())
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, result.session.authenticatorAssuranceLevel)
    }

    @Test
    fun `enrollDevice steps up when whoami asks for the second factor`() = runTest {
        // Given a project that requires the highest available level once a second factor exists
        storage.store("aal1-token")
        serverListsKeysOnDevice()
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorRequired())

        // When this device enrolls
        val result = client().enrollDevice("Pixel 9")

        // Then it stepped up with the new key
        assertEquals(1, repository.stepUpChallenges)
        assertEquals("aal2-token", storage.sessionToken())
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, result.session.authenticatorAssuranceLevel)
    }

    @Test
    fun `enrollDevice returns a session that already has AAL2 without a login flow or prompt`() = runTest {
        // Given a session that already has AAL2
        storage.store("aal2-token")
        serverListsKeysOnDevice()
        sessionRepository.sessionResult = Result.success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL2))

        // When this device enrolls a biometric key
        val result = client().enrollDevice("Pixel 9", OryDeviceProtection.Biometrics, testActivity())

        // Then the session is returned as is
        assertEquals(0, repository.stepUpChallenges)
        assertNull(repository.lastLogin)
        assertEquals(0, prompter.prompts)
        assertEquals("aal2-token", storage.sessionToken())
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, result.session.authenticatorAssuranceLevel)
        assertNotNull(records.record)
    }

    @Test
    fun `a step-up that Ory rejects after enrollment keeps the key for a retry`() = runTest {
        // Given an enrollment whose step-up Ory rejects
        storage.store("aal1-token")
        serverListsKeysOnDevice()
        val rejection = OryClientException.Server(status = 400, errorId = null, messages = emptyList())
        repository.submitLoginResult = Result.failure(rejection)
        val client = client()

        // When this device enrolls
        val error = assertFailsWith<OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed> {
            client.enrollDevice("Pixel 9")
        }

        // Then the failure names the step-up's cause, and the device keeps the key and its record
        assertEquals(rejection, error.cause)
        val record = assertNotNull(records.record)
        assertEquals(setOf(record.keyAlias), keys.aliases)
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.None), client.deviceEnrollment())
        assertEquals("aal1-token", storage.sessionToken())

        // And a step-up afterwards succeeds with the same key
        repository.submitLoginResult =
            Result.success(DeviceLogin(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL2), "aal2-token"))
        val session = client.authenticateWithDevice()
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, session.session.authenticatorAssuranceLevel)
        assertEquals(record.clientKeyId, repository.lastLogin?.first)
        assertEquals("aal2-token", storage.sessionToken())
    }

    @Test
    fun `a step-up after enrollment that loses the session keeps the key`() = runTest {
        // Given an enrollment whose step-up runs while the user signs out
        storage.store("aal1-token")
        serverListsKeysOnDevice()
        sessionRepository.duringCurrentSession = { storage.clear() }

        val error = assertFailsWith<OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed> {
            client().enrollDevice("Pixel 9")
        }

        assertEquals(OryClientException.NotAuthenticated(), error.cause)
        assertNull(storage.sessionToken())
        assertNotNull(records.record)
    }

    @Test
    fun `enrollDevice needs a signed-in session`() = runTest {
        assertFailsWith<OryClientException.NotAuthenticated> { client().enrollDevice("Pixel 9") }
        assertTrue(keys.aliases.isEmpty())
    }

    @Test
    fun `enrollDevice deletes the new key when the server does not list it`() = runTest {
        // Given a server that answers with another device's key only
        storage.store("ory_st_1")
        repository.enrolledKeyIds = { setOf("another-device-key") }

        assertFailsWith<OryClientException.UnexpectedResponse> { client().enrollDevice("Pixel 9") }

        assertTrue(keys.aliases.isEmpty())
        assertEquals(1, keys.deleted.size)
        assertNull(records.record)
    }

    @Test
    fun `enrollDevice deletes the new key when the server rejects it`() = runTest {
        storage.store("ory_st_1")
        repository.submitEnrollmentError = OryClientException.Server(status = 400, errorId = null, messages = emptyList())

        assertFailsWith<OryClientException.Server> { client().enrollDevice("Pixel 9") }

        assertTrue(keys.aliases.isEmpty())
        assertNull(records.record)
    }

    @Test
    fun `enrollDevice refuses before creating a key when this device belongs to another account`() = runTest {
        // Given this device's key belongs to another identity than the signed-in one
        storage.store("ory_st_1")
        val earlier = enrolledRecord(identityId = "identity-other")

        assertFailsWith<OryClientException.DeviceAuthentication.EnrolledForAnotherAccount> {
            client().enrollDevice("Pixel 9")
        }

        // Then nothing changed
        assertEquals(setOf("earlier-key"), keys.aliases)
        assertEquals(earlier, records.record)
    }

    @Test
    fun `enrolling again replaces the key on this device once Ory confirmed the new one`() = runTest {
        storage.store("ory_st_1")
        enrolledRecord()
        serverListsKeysOnDevice()

        client().enrollDevice("Pixel 9")

        val record = assertNotNull(records.record)
        assertNotEquals("earlier-key", record.keyAlias)
        assertEquals(setOf(record.keyAlias), keys.aliases)
        assertTrue("earlier-key" in keys.deleted)
    }

    @Test
    fun `a failed re-enrollment keeps the earlier key`() = runTest {
        storage.store("ory_st_1")
        val earlier = enrolledRecord()
        repository.submitEnrollmentError = OryClientException.ReauthenticationRequired()

        assertFailsWith<OryClientException.ReauthenticationRequired> { client().enrollDevice("Pixel 9") }

        assertEquals(earlier, records.record)
        assertEquals(setOf("earlier-key"), keys.aliases)
    }

    @Test
    fun `a record write that fails midway keeps every key a record can name`() = runTest {
        // Given a re-enrollment whose record write fails after the record changed in memory
        storage.store("ory_st_1")
        enrolledRecord()
        serverListsKeysOnDevice()
        records.failAfterWrite = IOException("disk full")

        assertFailsWith<OryClientException.Storage> { client().enrollDevice("Pixel 9") }

        // Then the record still names a key the Keystore holds, and the earlier key is kept
        val record = assertNotNull(records.record)
        assertTrue(record.keyAlias in keys.aliases)
        assertTrue("earlier-key" in keys.aliases)
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.None), client().deviceEnrollment())
    }

    @Test
    fun `an enrollment cancelled after its record was written keeps the recorded key`() = runTest {
        storage.store("ory_st_1")
        serverListsKeysOnDevice()
        records.failAfterWrite = CancellationException("cancelled")

        assertFailsWith<CancellationException> { client().enrollDevice("Pixel 9") }

        val record = assertNotNull(records.record)
        assertTrue(record.keyAlias in keys.aliases)
    }

    @Test
    fun `a Keystore failure is reported as a failed device operation`() = runTest {
        storage.store("ory_st_1")
        keys.createError = KeyStoreException("attestation keys unavailable")

        assertFailsWith<OryClientException.DeviceAuthentication.Failed> { client().enrollDevice("Pixel 9") }
    }

    @Test
    fun `a second device operation is rejected while one runs`() = runTest {
        // Given an enrollment waiting for the server
        storage.store("ory_st_1")
        serverListsKeysOnDevice()
        val inFlight = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        repository.duringSubmit = {
            inFlight.complete(Unit)
            release.await()
        }
        val client = client()
        val enrollment = async { client.enrollDevice("Pixel 9") }
        inFlight.await()

        // When another device operation starts
        assertFailsWith<OryClientException.DeviceAuthentication.OperationInProgress> {
            client.authenticateWithDevice()
        }

        // Then the first one still completes
        release.complete(Unit)
        enrollment.await()
        assertNotNull(records.record)
    }

    // Enrollment state

    @Test
    fun `a record whose Keystore key is gone reads as not enrolled`() = runTest {
        // Given a record restored from a backup onto a device without its key
        records.write(
            DeviceKeyRecord(DeviceKeyRecord.SCHEMA_VERSION, "key-1", "missing-alias", "none", "identity-1"),
        )

        assertEquals(OryDeviceEnrollmentState.NotEnrolled, client().deviceEnrollment())
    }

    @Test
    fun `an enrollment replaces a record whose Keystore key is gone`() = runTest {
        // Given a record restored from a backup onto a device without its key
        storage.store("aal1-token")
        serverListsKeysOnDevice()
        records.write(
            DeviceKeyRecord(DeviceKeyRecord.SCHEMA_VERSION, "key-1", "missing-alias", "none", "identity-1"),
        )

        // When the user enrolls this device
        client().enrollDevice("Pixel")

        // Then the record names the new key
        val record = assertNotNull(records.record)
        assertNotEquals("missing-alias", record.keyAlias)
        assertNotNull(keys.publicKey(record.keyAlias))
    }

    @Test
    fun `reading the enrollment keeps a record that an enrollment saved meanwhile`() = runTest {
        // Given an enrollment that saves a new record and deletes the earlier key while the read checks it
        enrolledRecord(alias = "earlier-key")
        val replacement = DeviceKeyRecord(
            schemaVersion = DeviceKeyRecord.SCHEMA_VERSION,
            clientKeyId = keys.preload("new-key"),
            keyAlias = "new-key",
            userVerification = OryDeviceUserVerification.None.value,
            identityId = "identity-1",
        )
        keys.beforePublicKey = { alias ->
            if (alias == "earlier-key") {
                records.record = replacement
                keys.delete("earlier-key")
            }
        }

        // When the app reads the enrollment state
        client().deviceEnrollment()

        // Then the new record stays
        assertEquals(replacement, records.record)
    }

    @Test
    fun `deviceEnrollment for a session tells another account's key apart`() = runTest {
        enrolledRecord(identityId = "identity-1")

        assertEquals(
            OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.None),
            client().deviceEnrollment(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL1)),
        )
        assertEquals(
            OryDeviceEnrollmentState.EnrolledForAnotherAccount,
            client().deviceEnrollment(sessionOf("identity-other", OryAuthenticatorAssuranceLevel.AAL1)),
        )
    }

    // Step-up

    @Test
    fun `authenticateWithDevice signs the AAL2 login nonce and stores the upgraded token`() = runTest {
        // Given an AAL1 session on a device with a key
        storage.store("aal1-token")
        val record = enrolledRecord()
        sessionRepository.sessionResult = Result.success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL1))

        // When the user steps up with this device
        val result = client().authenticateWithDevice()

        // Then the key signed the login flow's nonce for Ory's id of the key
        val (keyId, signature, token) = assertNotNull(repository.lastLogin)
        assertEquals(record.clientKeyId, keyId)
        assertEquals("aal1-token", token)
        assertTrue(keys.verifies("earlier-key", "step-up-nonce".toByteArray(), signature))
        // And the AAL2 token replaced the stored one
        assertEquals("aal2-token", storage.sessionToken())
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, result.session.authenticatorAssuranceLevel)
    }

    private fun stepUpRejection(messageId: Long): OryClientException.Server = OryClientException.Server(
        status = 400,
        errorId = null,
        messages = listOf(OryUiMessage(id = OryUiMessageId(messageId), text = "Rejected.", kind = OryUiMessage.Kind.Error)),
    )

    @Test
    fun `a step-up rejected because the key can never sign again throws the typed error and removes the key`() = runTest {
        listOf(
            4_000_042L to OryClientException.DeviceAuthentication.KeyNotRegistered(),
            4_000_045L to OryClientException.DeviceAuthentication.ReenrollmentRequired(),
            4_000_046L to OryClientException.DeviceAuthentication.ReenrollmentRequired(),
        ).forEach { (messageId, expected) ->
            // Given an AAL1 session and a key Ory no longer accepts
            storage.store("aal1-token")
            enrolledRecord()
            repository.submitLoginResult = Result.failure(stepUpRejection(messageId))

            // When / Then
            val error = assertFailsWith<OryClientException.DeviceAuthentication> { client().authenticateWithDevice() }
            assertEquals(expected, error, "message $messageId")

            // And the key is gone, so the app offers another factor or enrollment, and the session stays
            assertNull(records.record)
            assertNull(keys.publicKey("earlier-key"), "message $messageId")
            assertEquals(OryDeviceEnrollmentState.NotEnrolled, client().deviceEnrollment())
            assertEquals("aal1-token", storage.sessionToken())
        }
    }

    @Test
    fun `a PIN step-up rejected because the account no longer has the key is not a wrong PIN`() = runTest {
        storage.store("aal1-token")
        val record = enrolledPinRecord()
        repository.submitLoginResult = Result.failure(stepUpRejection(4_000_042L))

        assertFailsWith<OryClientException.DeviceAuthentication.KeyNotRegistered> { client().authenticateWithDevice(pin = PIN) }

        assertNull(records.record)
        assertTrue(record.pinSecret!!.sealingKeyAlias in sealingKeys.deleted)
    }

    @Test
    fun `a step-up keeps the key when Ory hides which account is signed in`() = runTest {
        // Given a key of one account and a session that needs a second factor before Ory names its
        // account, so the rejection may only mean that another account is signed in
        storage.store("aal1-token")
        val record = enrolledRecord()
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorRequired())
        repository.submitLoginResult = Result.failure(stepUpRejection(4_000_042L))
        repository.listedKeys = Result.failure(OryClientException.SecondFactorRequired())

        // When / Then
        assertFailsWith<OryClientException.DeviceAuthentication.KeyNotRegistered> { client().authenticateWithDevice() }
        assertEquals(record, records.record)
        assertTrue(keys.deleted.isEmpty())
    }

    @Test
    fun `a step-up with another account's key keeps the key and names the reason`() = runTest {
        storage.store("aal1-token")
        val record = enrolledRecord(identityId = "identity-1")
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorRequired())
        repository.submitLoginResult = Result.failure(stepUpRejection(4_000_042L))
        repository.listedIdentityId = "identity-2"

        assertFailsWith<OryClientException.DeviceAuthentication.EnrolledForAnotherAccount> { client().authenticateWithDevice() }

        assertEquals(record, records.record)
        assertTrue(keys.deleted.isEmpty())
    }

    @Test
    fun `a step-up rejection that the account's device list contradicts keeps the key`() = runTest {
        // Given a rejection that says the key is gone while the account still lists it
        storage.store("aal1-token")
        val record = enrolledRecord()
        val rejection = stepUpRejection(4_000_042L)
        repository.submitLoginResult = Result.failure(rejection)
        repository.listedKeys = Result.success(listOf(ListedDeviceKey(record.clientKeyId, "Pixel 10", null, "Android", "confirmed", "none")))

        assertEquals(rejection, assertFailsWith<OryClientException.Server> { client().authenticateWithDevice() })

        assertEquals(record, records.record)
    }

    @Test
    fun `a step-up rejection keeps the key when the account's device list is incomplete`() = runTest {
        // Given a list that does not say which keys exist
        storage.store("aal1-token")
        val record = enrolledRecord()
        repository.submitLoginResult = Result.failure(stepUpRejection(4_000_042L))
        repository.listsKeyIds = false

        // When / Then
        assertFailsWith<OryClientException.DeviceAuthentication.KeyNotRegistered> { client().authenticateWithDevice() }
        assertEquals(record, records.record)
        assertTrue(keys.deleted.isEmpty())
    }

    @Test
    fun `another step-up rejection keeps the key and Ory's error`() = runTest {
        storage.store("aal1-token")
        val record = enrolledRecord()
        val rejection = stepUpRejection(4_000_044L)
        repository.submitLoginResult = Result.failure(rejection)

        val error = assertFailsWith<OryClientException.Server> { client().authenticateWithDevice() }

        assertEquals(rejection, error)
        assertEquals(record, records.record)
    }

    @Test
    fun `authenticateWithDevice steps up when whoami asks for the second factor`() = runTest {
        storage.store("aal1-token")
        enrolledRecord()
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorRequired())

        client().authenticateWithDevice()

        assertEquals(1, repository.stepUpChallenges)
        assertEquals("aal2-token", storage.sessionToken())
    }

    @Test
    fun `authenticateWithDevice returns an AAL2 session without a login flow`() = runTest {
        storage.store("aal2-token")
        enrolledRecord()
        sessionRepository.sessionResult = Result.success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL2))

        val result = client().authenticateWithDevice()

        assertEquals(0, repository.stepUpChallenges)
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, result.session.authenticatorAssuranceLevel)
    }

    @Test
    fun `authenticateWithDevice without a key throws not enrolled`() = runTest {
        storage.store("aal1-token")

        assertFailsWith<OryClientException.DeviceAuthentication.NotEnrolled> { client().authenticateWithDevice() }
    }

    @Test
    fun `authenticateWithDevice refuses another account's session`() = runTest {
        storage.store("aal1-token")
        enrolledRecord(identityId = "identity-1")
        sessionRepository.sessionResult = Result.success(sessionOf("identity-other", OryAuthenticatorAssuranceLevel.AAL1))

        assertFailsWith<OryClientException.DeviceAuthentication.EnrolledForAnotherAccount> {
            client().authenticateWithDevice()
        }
        assertEquals(0, repository.stepUpChallenges)
    }

    @Test
    fun `a step-up does not store its token after a logout during it`() = runTest {
        // Given a step-up whose submit is in flight when the user signs out
        storage.store("aal1-token")
        enrolledRecord()
        sessionRepository.sessionResult = Result.success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL1))
        repository.duringSubmit = { storage.clear() }

        assertFailsWith<OryClientException.NotAuthenticated> { client().authenticateWithDevice() }

        assertNull(storage.sessionToken())
    }

    // Biometrics

    @Test
    fun `biometric enrollment creates a key that asks for biometrics and prompts once for the step-up`() = runTest {
        // Given a signed-in user at AAL1
        storage.store("aal1-token")
        serverListsKeysOnDevice()

        // When this device enrolls a biometric key
        val result = client().enrollDevice("Pixel 9", OryDeviceProtection.Biometrics, testActivity())

        // Then the key asks for biometrics, and only the step-up's signature showed the prompt
        val alias = keys.aliases.single()
        assertTrue(alias in keys.biometric)
        assertEquals("platform", repository.lastUserVerification)
        assertEquals(1, prompter.prompts)
        val (_, signature, _) = assertNotNull(repository.lastLogin)
        assertTrue(keys.verifies(alias, "step-up-nonce".toByteArray(), signature))
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, result.session.authenticatorAssuranceLevel)
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform), client().deviceEnrollment())
    }

    @Test
    fun `biometric enrollment without enrolled biometrics changes nothing`() = runTest {
        storage.store("ory_st_1")
        prompter.isAvailable = false

        assertFailsWith<OryClientException.DeviceAuthentication.BiometricsUnavailable> {
            client().enrollDevice("Pixel 9", OryDeviceProtection.Biometrics, testActivity())
        }

        assertTrue(keys.aliases.isEmpty())
        assertNull(repository.lastEnrollment)
    }

    @Test
    fun `biometric enrollment without an activity throws before anything changes`() = runTest {
        // Given a signed-in user with a key on this device
        storage.store("aal1-token")
        val earlier = enrolledRecord()

        // When the app enrolls a biometric key without an activity for the prompt
        assertFailsWith<IllegalArgumentException> {
            client().enrollDevice("Pixel 9", OryDeviceProtection.Biometrics)
        }

        // Then no request was sent and no key was created
        assertNull(repository.lastEnrollment)
        assertEquals(setOf("earlier-key"), keys.aliases)
        assertEquals(earlier, records.record)
        assertEquals(0, sessionRepository.whoamiCalls)
        assertEquals("aal1-token", storage.sessionToken())
    }

    @Test
    fun `a dismissed prompt after biometric enrollment keeps the key for a retry`() = runTest {
        // Given a user who dismisses the step-up's biometric prompt
        storage.store("aal1-token")
        serverListsKeysOnDevice()
        prompter.error = OryClientException.DeviceAuthentication.Cancelled()
        val client = client()

        // When this device enrolls a biometric key
        val error = assertFailsWith<OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed> {
            client.enrollDevice("Pixel 9", OryDeviceProtection.Biometrics, testActivity())
        }

        // Then the failure names the cancelled prompt, and the device keeps the key and session
        assertEquals(OryClientException.DeviceAuthentication.Cancelled(), error.cause)
        assertNull(repository.lastLogin)
        assertEquals("aal1-token", storage.sessionToken())
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform), client.deviceEnrollment())

        // And a step-up afterwards succeeds once the user confirms
        prompter.error = null
        val session = client.authenticateWithDevice(testActivity())
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, session.session.authenticatorAssuranceLevel)
        assertEquals(2, prompter.prompts)
        assertEquals("aal2-token", storage.sessionToken())
    }

    @Test
    fun `a cancelled coroutine during the step-up after enrollment stays a cancellation`() = runTest {
        storage.store("aal1-token")
        serverListsKeysOnDevice()
        prompter.error = CancellationException("screen closed")

        val error = assertFailsWith<CancellationException> {
            client().enrollDevice("Pixel 9", OryDeviceProtection.Biometrics, testActivity())
        }

        assertEquals("screen closed", error.message)
        assertNotNull(records.record)
    }

    @Test
    fun `a step-up with a biometric key signs after the prompt`() = runTest {
        // Given an AAL1 session on a device with a biometric key
        storage.store("aal1-token")
        enrolledRecord(userVerification = OryDeviceUserVerification.Platform)
        sessionRepository.sessionResult = Result.success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL1))

        // When the user steps up
        client().authenticateWithDevice(testActivity())

        // Then the prompt showed the configured title and the unlocked key signed the nonce
        assertEquals(1, prompter.prompts)
        assertEquals("Sign in to Example", prompter.lastText?.title)
        val (_, signature, _) = assertNotNull(repository.lastLogin)
        assertTrue(keys.verifies("earlier-key", "step-up-nonce".toByteArray(), signature))
        assertEquals("aal2-token", storage.sessionToken())
    }

    @Test
    fun `a biometric key needs an activity to show its prompt`() = runTest {
        storage.store("aal1-token")
        enrolledRecord(userVerification = OryDeviceUserVerification.Platform)
        sessionRepository.sessionResult = Result.success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL1))

        assertFailsWith<IllegalArgumentException> { client().authenticateWithDevice() }

        assertEquals(0, repository.stepUpChallenges)
    }

    @Test
    fun `a dismissed prompt is reported as cancelled and keeps the session`() = runTest {
        storage.store("aal1-token")
        enrolledRecord(userVerification = OryDeviceUserVerification.Platform)
        sessionRepository.sessionResult = Result.success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL1))
        prompter.error = OryClientException.DeviceAuthentication.Cancelled()

        assertFailsWith<OryClientException.DeviceAuthentication.Cancelled> {
            client().authenticateWithDevice(testActivity())
        }

        assertNull(repository.lastLogin)
        assertEquals("aal1-token", storage.sessionToken())
    }

    @Test
    fun `a cancelled coroutine stays a cancellation while the prompt shows`() = runTest {
        storage.store("aal1-token")
        enrolledRecord(userVerification = OryDeviceUserVerification.Platform)
        sessionRepository.sessionResult = Result.success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL1))
        prompter.error = CancellationException("screen closed")

        val error = assertFailsWith<CancellationException> { client().authenticateWithDevice(testActivity()) }

        assertEquals("screen closed", error.message)
    }

    @Test
    fun `a key that a new fingerprint invalidated is removed and reported`() = runTest {
        // Given a biometric key the system invalidated after a new fingerprint
        storage.store("aal1-token")
        enrolledRecord(userVerification = OryDeviceUserVerification.Platform)
        sessionRepository.sessionResult = Result.success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL1))
        keys.invalidated += "earlier-key"

        assertFailsWith<OryClientException.DeviceAuthentication.BiometricsChanged> {
            client().authenticateWithDevice(testActivity())
        }

        // Then the device forgets the key, so the user can enroll again
        assertTrue("earlier-key" in keys.deleted)
        assertNull(records.record)
        assertEquals(0, prompter.prompts)
    }

    @Test
    fun `loginWithDevice signs in with the biometric key and no session`() = runTest {
        // Given a signed-out device with a biometric key
        enrolledRecord(userVerification = OryDeviceUserVerification.Platform)

        // When the user signs in with it
        val result = client().loginWithDevice(testActivity())

        // Then the key signed the login flow's nonce after the prompt, without a session token
        assertEquals(1, repository.firstFactorChallenges)
        assertEquals(1, prompter.prompts)
        val (_, signature, token) = assertNotNull(repository.lastLogin)
        assertNull(token)
        assertTrue(keys.verifies("earlier-key", "first-factor-nonce".toByteArray(), signature))
        // And the new session is stored
        assertEquals("aal2-token", storage.sessionToken())
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, result.session.authenticatorAssuranceLevel)
    }

    @Test
    fun `a key without biometrics cannot sign in alone`() = runTest {
        enrolledRecord(userVerification = OryDeviceUserVerification.None)

        assertFailsWith<OryClientException.DeviceAuthentication.NotEnrolled> { client().loginWithDevice(testActivity()) }
        assertFailsWith<OryClientException.DeviceAuthentication.NotEnrolled> { client().loginWithDevice(pin = PIN) }

        assertEquals(0, repository.firstFactorChallenges)
    }

    @Test
    fun `loginWithDevice with a biometric key and no activity sends no request`() = runTest {
        // Given a signed-out device with a biometric key
        enrolledRecord(userVerification = OryDeviceUserVerification.Platform)

        // When the app signs in without an activity for the prompt
        assertFailsWith<IllegalArgumentException> { client().loginWithDevice() }

        // Then no login flow was created and no session stored
        assertEquals(0, repository.firstFactorChallenges)
        assertEquals(0, prompter.prompts)
        assertNull(storage.sessionToken())
    }

    // First-factor list

    @Test
    fun `a biometric key the login flow does not list throws without a prompt or a submit`() = runTest {
        listOf(setOf(OryDeviceAuthenticationMethod.Pin), emptySet()).forEach { listed ->
            // Given a biometric key and a login flow whose first-factor list leaves biometric keys out
            val record = enrolledRecord(userVerification = OryDeviceUserVerification.Platform)
            repository.firstFactorChallengeResult =
                Result.success(FakeDeviceAuthnRepository.challenge("first-factor-nonce", firstFactorMethods = listed))

            // When / Then
            assertFailsWith<OryClientException.DeviceAuthentication.FirstFactorNotAllowed> {
                client().loginWithDevice(testActivity())
            }

            // And the user was never prompted, nothing was submitted, and the key stays
            assertEquals(0, prompter.prompts)
            assertEquals(0, repository.logins)
            assertNull(storage.sessionToken())
            assertEquals(record, records.record)
            assertFalse("earlier-key" in keys.deleted)
        }
    }

    @Test
    fun `a biometric key the login flow lists prompts and signs in`() = runTest {
        enrolledRecord(userVerification = OryDeviceUserVerification.Platform)
        repository.firstFactorChallengeResult = Result.success(
            FakeDeviceAuthnRepository.challenge(
                "first-factor-nonce",
                firstFactorMethods = setOf(OryDeviceAuthenticationMethod.Pin, OryDeviceAuthenticationMethod.Biometric),
            ),
        )

        client().loginWithDevice(testActivity())

        assertEquals(1, prompter.prompts)
        assertEquals(1, repository.logins)
        assertEquals("aal2-token", storage.sessionToken())
    }

    @Test
    fun `a biometric key prompts as before when the login flow sends no list`() = runTest {
        enrolledRecord(userVerification = OryDeviceUserVerification.Platform)
        repository.firstFactorChallengeResult =
            Result.success(FakeDeviceAuthnRepository.challenge("first-factor-nonce", firstFactorMethods = null))

        client().loginWithDevice(testActivity())

        assertEquals(1, prompter.prompts)
        assertEquals("aal2-token", storage.sessionToken())
    }

    @Test
    fun `a PIN key the login flow does not list throws before the PIN is unlocked`() = runTest {
        // Given a PIN key whose sealing key is gone, so unlocking its PIN would remove the key
        val record = enrolledPinRecord()
        sealingKeys.delete(record.pinSecret!!.sealingKeyAlias)
        repository.firstFactorChallengeResult = Result.success(
            FakeDeviceAuthnRepository.challenge(
                "first-factor-nonce",
                firstFactorMethods = setOf(OryDeviceAuthenticationMethod.Biometric),
            ),
        )

        // When / Then
        assertFailsWith<OryClientException.DeviceAuthentication.FirstFactorNotAllowed> {
            client().loginWithDevice(pin = PIN)
        }

        // And the PIN was never unlocked, so the key stays, and nothing was submitted
        assertEquals(record, records.record)
        assertEquals(0, repository.logins)
    }

    @Test
    fun `a PIN key the login flow lists signs in with the PIN's proof`() = runTest {
        val record = enrolledPinRecord()
        repository.firstFactorChallengeResult = Result.success(
            FakeDeviceAuthnRepository.challenge("first-factor-nonce", firstFactorMethods = setOf(OryDeviceAuthenticationMethod.Pin)),
        )

        client().loginWithDevice(pin = PIN)

        assertContentEquals(pinProof(record.clientKeyId, "first-factor-nonce"), repository.lastPinProof)
        assertEquals("aal2-token", storage.sessionToken())
    }

    @Test
    fun `loginWithDevice without a key throws not enrolled`() = runTest {
        assertFailsWith<OryClientException.DeviceAuthentication.NotEnrolled> { client().loginWithDevice(testActivity()) }
    }

    // PIN policy

    @Test
    fun `the client checks PINs with the configured policy`() {
        // Given a configuration with a policy of its own
        val digitsOnly = OryPinPolicy { pin ->
            if (pin.all(Char::isDigit)) null else OryPinPolicy.Violation.Custom("Use digits only.")
        }

        // When the client is created with it
        val client = client { pinPolicy = digitsOnly }

        // Then the client returns that policy, which replaced the default
        assertSame(digitsOnly, client.pinPolicy)
        assertSame(digitsOnly, client.configuration.pinPolicy)
        assertNull(client.pinPolicy.violation("1111"))
    }

    @Test
    fun `the client checks PINs with the default policy unless configured`() {
        assertSame(OryPinPolicy.Default, client().pinPolicy)
        assertEquals(OryPinPolicy.Violation.RepeatedCharacter, client().pinPolicy.violation("1111"))
    }

    @Test
    fun `a PIN is always offered and biometrics when the device has them`() {
        assertEquals(
            setOf(OryDeviceAuthenticationMethod.Pin, OryDeviceAuthenticationMethod.Biometric),
            client().availableDeviceAuthenticationMethods,
        )

        prompter.isAvailable = false
        assertEquals(setOf(OryDeviceAuthenticationMethod.Pin), client().availableDeviceAuthenticationMethods)

        keys.isAvailable = false
        assertTrue(client().availableDeviceAuthenticationMethods.isEmpty())
        assertTrue(client(deviceAuthn = null).availableDeviceAuthenticationMethods.isEmpty())
    }

    // PIN enrollment

    @Test
    fun `PIN enrollment binds the transport key, keeps the secret under the PIN and steps up with its proof`() = runTest {
        // Given a signed-in user at AAL1 and a project that issues PIN secrets
        storage.store("aal1-token")
        serverIssuesPinSecrets()

        // When this device enrolls with a PIN
        val result = client().enrollDevice("Pixel 9", OryDeviceProtection.Pin(PIN))

        // Then the key attested SHA-256(nonce ‖ transport public key) and was registered as a PIN key
        val alias = keys.aliases.single()
        val transportPublicKey = assertNotNull(repository.lastTransportPublicKey)
        assertContentEquals(
            MessageDigest.getInstance("SHA-256").digest("nonce".toByteArray() + transportPublicKey),
            keys.challenges[alias],
        )
        assertEquals("pin", repository.lastUserVerification)
        // And the record holds Ory's secret, which only the PIN unlocks
        val record = assertNotNull(records.record)
        assertEquals("pin", record.userVerification)
        val protectedSecret = assertNotNull(record.pinSecret)
        assertContentEquals(
            repository.pinSecret,
            DevicePinVault(sealingKeys, "test.pin.").unlock(protectedSecret, PIN.toByteArray()),
        )
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Pin), client().deviceEnrollment())
        // And the step-up signed the AAL2 nonce with the PIN's proof, without a prompt
        val (keyId, signature, token) = assertNotNull(repository.lastLogin)
        assertEquals(record.clientKeyId, keyId)
        assertEquals("aal1-token", token)
        assertTrue(keys.verifies(alias, "step-up-nonce".toByteArray(), signature))
        assertContentEquals(pinProof(record.clientKeyId, "step-up-nonce"), repository.lastPinProof)
        assertEquals(0, prompter.prompts)
        assertEquals("aal2-token", storage.sessionToken())
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, result.session.authenticatorAssuranceLevel)
    }

    @Test
    fun `a PIN that breaks the policy is refused before any request`() = runTest {
        // Given no session at all, so any request would fail differently
        val error = assertFailsWith<OryClientException.PinPolicyViolation> {
            client().enrollDevice("Pixel 9", OryDeviceProtection.Pin("1111"))
        }

        assertEquals(OryPinPolicy.Violation.RepeatedCharacter, error.violation)
        // An empty PIN is too short for the default policy, and refused even by a policy that accepts it
        val empty = assertFailsWith<OryClientException.PinPolicyViolation> {
            client().enrollDevice("Pixel 9", OryDeviceProtection.Pin(""))
        }
        assertEquals(OryPinPolicy.Violation.TooShort(OryPinPolicy.DEFAULT_MINIMUM_LENGTH), empty.violation)
        assertFailsWith<IllegalArgumentException> {
            client { pinPolicy = OryPinPolicy { null } }.enrollDevice("Pixel 9", OryDeviceProtection.Pin(""))
        }
        assertEquals(0, sessionRepository.whoamiCalls)
        assertEquals(0, repository.pinEnrollments)
        assertTrue(keys.aliases.isEmpty())
        assertTrue(sealingKeys.aliases.isEmpty())
    }

    @Test
    fun `a PIN enrollment checks the configured policy`() = runTest {
        // Given a policy that accepts a PIN the default policy refuses
        storage.store("aal1-token")
        serverIssuesPinSecrets()
        val client = client { pinPolicy = OryPinPolicy { null } }

        // When the device enrolls with that PIN
        client.enrollDevice("Pixel 9", OryDeviceProtection.Pin("1111"))

        // Then the PIN key is enrolled, and the PIN unlocks its secret
        assertEquals(1, repository.pinEnrollments)
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Pin), client.deviceEnrollment())
        assertContentEquals(
            repository.pinSecret,
            DevicePinVault(sealingKeys, "test.pin.").unlock(assertNotNull(records.record?.pinSecret), "1111".toByteArray()),
        )
    }

    @Test
    fun `a PIN enrollment without a sealed secret deletes the new key`() = runTest {
        // Given a project that registers the key but issues no PIN secret
        storage.store("aal1-token")
        serverListsKeysOnDevice()

        assertFailsWith<OryClientException.DeviceAuthentication.NotEnabled> {
            client().enrollDevice("Pixel 9", OryDeviceProtection.Pin(PIN))
        }

        assertTrue(keys.aliases.isEmpty())
        assertNull(records.record)
        assertTrue(sealingKeys.aliases.isEmpty())
    }

    @Test
    fun `a PIN secret sealed for another key fails and leaves no keys behind`() = runTest {
        // Given a secret whose additional data names another key
        storage.store("aal1-token")
        serverListsKeysOnDevice()
        repository.pinKeyId = { "another-key" }

        assertFailsWith<OryClientException.DeviceAuthentication.Failed> {
            client().enrollDevice("Pixel 9", OryDeviceProtection.Pin(PIN))
        }

        assertTrue(keys.aliases.isEmpty())
        assertNull(records.record)
        assertTrue(sealingKeys.aliases.isEmpty())
    }

    @Test
    fun `a PIN enrollment cancelled while it seals the secret leaves no keys behind`() = runTest {
        // Given an enrollment that is cancelled once its sealing key exists
        storage.store("aal1-token")
        serverIssuesPinSecrets()
        val client = client()
        lateinit var enrollment: Job
        sealingKeys.onCreate = { enrollment.cancel() }

        // When the enrollment runs
        enrollment = launch { client.enrollDevice("Pixel 9", OryDeviceProtection.Pin(PIN)) }
        enrollment.join()

        // Then neither the device key nor the sealing key stays without a record naming it
        assertTrue(enrollment.isCancelled)
        assertNull(records.record)
        assertTrue(keys.aliases.isEmpty())
        assertTrue(sealingKeys.aliases.isEmpty())
    }

    @Test
    fun `a PIN enrollment whose record cannot be saved keeps the key a record can name`() = runTest {
        storage.store("aal1-token")
        serverIssuesPinSecrets()
        records.failAfterWrite = IOException("disk full")

        assertFailsWith<OryClientException.Storage> { client().enrollDevice("Pixel 9", OryDeviceProtection.Pin(PIN)) }

        val record = assertNotNull(records.record)
        assertTrue(record.keyAlias in keys.aliases)
        assertTrue(assertNotNull(record.pinSecret).sealingKeyAlias in sealingKeys.aliases)
    }

    @Test
    fun `enrolling again deletes the sealing key of the replaced PIN key`() = runTest {
        // Given a PIN key on this device
        storage.store("aal1-token")
        val earlier = enrolledPinRecord()
        serverIssuesPinSecrets()

        // When the device enrolls a new PIN key
        client().enrollDevice("Pixel 9", OryDeviceProtection.Pin("2468"))

        // Then the earlier key and its sealing key are gone, and the new ones remain
        val record = assertNotNull(records.record)
        assertEquals(setOf(record.keyAlias), keys.aliases)
        assertEquals(listOf(earlier.pinSecret!!.sealingKeyAlias), sealingKeys.deleted)
        assertEquals(setOf(record.pinSecret!!.sealingKeyAlias), sealingKeys.aliases)
    }

    @Test
    fun `a PIN is the same PIN in the digits of every script`() = runTest {
        // Given a device enrolled with 2580, typed on an Arabic keyboard
        storage.store("aal1-token")
        serverIssuesPinSecrets()
        client().enrollDevice("Pixel 9", OryDeviceProtection.Pin("٢٥٨٠"))
        val record = assertNotNull(records.record)

        for (pin in listOf("2580", "٢٥٨٠", "２５８０")) {
            // When the user signs in and steps up on any keyboard
            client().loginWithDevice(pin = pin)
            val loginProof = repository.lastPinProof
            storage.store("aal1-token")
            client().authenticateWithDevice(pin = pin)

            // Then both proofs are Ory's secret over the nonce
            assertContentEquals(pinProof(record.clientKeyId, "first-factor-nonce"), loginProof, "sign-in with $pin")
            assertContentEquals(pinProof(record.clientKeyId, "step-up-nonce"), repository.lastPinProof, "step-up with $pin")
        }
    }

    @Test
    fun `a passcode with letters, symbols and other numbers is used as typed`() = runTest {
        // Given a key whose secret is sealed under the plain bytes of the passcode
        val passcode = "pässwörd四²1️⃣"
        val record = enrolledPinRecord(pin = passcode)

        client().loginWithDevice(pin = passcode)

        assertContentEquals(pinProof(record.clientKeyId, "first-factor-nonce"), repository.lastPinProof)
    }

    // PIN sign-in

    @Test
    fun `loginWithDevice with a PIN signs the nonce and sends the PIN proof without a prompt`() = runTest {
        // Given a signed-out device with a PIN key
        val record = enrolledPinRecord()

        // When the user signs in with the PIN
        val result = client().loginWithDevice(pin = PIN)

        // Then the key signed the first-factor nonce, and the proof is Ory's secret over that nonce
        val (keyId, signature, token) = assertNotNull(repository.lastLogin)
        assertEquals(record.clientKeyId, keyId)
        assertNull(token)
        assertTrue(keys.verifies("pin-key", "first-factor-nonce".toByteArray(), signature))
        assertContentEquals(pinProof(record.clientKeyId, "first-factor-nonce"), repository.lastPinProof)
        assertEquals(0, prompter.prompts)
        // And the new session is stored
        assertEquals("aal2-token", storage.sessionToken())
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, result.session.authenticatorAssuranceLevel)
    }

    @Test
    fun `loginWithDevice without the PIN of a PIN key sends no request`() = runTest {
        enrolledPinRecord()

        assertFailsWith<OryClientException.DeviceAuthentication.PinRequired> { client().loginWithDevice() }
        assertFailsWith<OryClientException.DeviceAuthentication.PinRequired> { client().loginWithDevice(pin = "") }

        assertEquals(0, repository.firstFactorChallenges)
        assertEquals(0, repository.logins)
        assertNotNull(records.record)
    }

    @Test
    fun `a wrong PIN is rejected by Ory and reported as an invalid PIN`() = runTest {
        // Given a PIN key, and Ory rejecting the proof a wrong PIN yields
        val record = enrolledPinRecord()
        repository.submitLoginResult = Result.failure(pinRejection())

        // When the user signs in with another PIN
        assertFailsWith<OryClientException.DeviceAuthentication.InvalidPin> { client().loginWithDevice(pin = "9753") }

        // Then the proof did reach Ory, it was not the right PIN's, and nothing was stored
        val proof = assertNotNull(repository.lastPinProof)
        assertFalse(proof.contentEquals(pinProof(record.clientKeyId, "first-factor-nonce")))
        assertNull(storage.sessionToken())
        assertEquals(record, records.record)
    }

    @Test
    fun `other server errors of a PIN sign-in stay server errors`() = runTest {
        enrolledPinRecord()
        val unavailable = OryClientException.Server(status = 503, errorId = null, messages = emptyList())
        repository.submitLoginResult = Result.failure(unavailable)

        val error = assertFailsWith<OryClientException.Server> { client().loginWithDevice(pin = PIN) }

        assertEquals(unavailable, error)
    }

    @Test
    fun `PIN material that no PIN can unlock reads as not enrolled and is removed`() = runTest {
        // Given a PIN key whose sealing key is gone, as after a restore onto another device
        val record = enrolledPinRecord()
        sealingKeys.delete(record.pinSecret!!.sealingKeyAlias)

        assertFailsWith<OryClientException.DeviceAuthentication.NotEnrolled> { client().loginWithDevice(pin = PIN) }

        // Then only the login flow was created, nothing was submitted, and the key and its record
        // are gone so the user can enroll again
        assertEquals(1, repository.firstFactorChallenges)
        assertEquals(0, repository.logins)
        assertNull(records.record)
        assertTrue("pin-key" in keys.deleted)
        assertEquals(OryDeviceEnrollmentState.NotEnrolled, client().deviceEnrollment())
    }

    @Test
    fun `a Keystore error while unlocking the PIN keeps the key for a retry`() = runTest {
        // Given a PIN key whose sealing key the Keystore cannot hand out right now
        val record = enrolledPinRecord()
        sealingKeys.getError = UnrecoverableKeyException("Keystore busy")

        // When the user signs in with the PIN
        assertFailsWith<OryClientException.DeviceAuthentication.Failed> { client().loginWithDevice(pin = PIN) }

        // Then only the login flow was created, nothing was submitted, and the key stays for the
        // next attempt
        assertEquals(1, repository.firstFactorChallenges)
        assertEquals(0, repository.logins)
        assertEquals(record, records.record)
        assertTrue(keys.deleted.isEmpty())
        assertTrue(sealingKeys.deleted.isEmpty())
        sealingKeys.getError = null
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, client().loginWithDevice(pin = PIN).session.authenticatorAssuranceLevel)
    }

    @Test
    fun `a PIN record whose device key is gone reads as not enrolled and drops its sealing key`() = runTest {
        // Given a PIN record whose signing key is gone, as after a restore onto another device
        val record = enrolledPinRecord()
        keys.delete("pin-key")

        // When the user signs in with the PIN
        assertFailsWith<OryClientException.DeviceAuthentication.NotEnrolled> { client().loginWithDevice(pin = PIN) }

        // Then no request went out, and the record and its sealing key are gone
        assertEquals(0, repository.firstFactorChallenges)
        assertNull(records.record)
        assertTrue(record.pinSecret!!.sealingKeyAlias in sealingKeys.deleted)
        assertTrue(sealingKeys.aliases.isEmpty())
    }

    @Test
    fun `a biometric key signs in after the prompt and ignores a PIN`() = runTest {
        enrolledRecord(userVerification = OryDeviceUserVerification.Platform)

        client().loginWithDevice(testActivity(), pin = PIN)

        assertEquals(1, prompter.prompts)
        assertNull(repository.lastPinProof)
    }

    // PIN step-up

    @Test
    fun `a step-up with a PIN key sends the PIN proof with the signature`() = runTest {
        // Given an AAL1 session on a device with a PIN key
        storage.store("aal1-token")
        val record = enrolledPinRecord()

        // When the user steps up with the PIN
        client().authenticateWithDevice(pin = PIN)

        // Then the AAL2 nonce was signed and proven with the PIN, and the upgraded token stored
        val (_, signature, token) = assertNotNull(repository.lastLogin)
        assertEquals("aal1-token", token)
        assertTrue(keys.verifies("pin-key", "step-up-nonce".toByteArray(), signature))
        assertContentEquals(pinProof(record.clientKeyId, "step-up-nonce"), repository.lastPinProof)
        assertEquals("aal2-token", storage.sessionToken())
    }

    @Test
    fun `a step-up with a PIN key and no PIN creates no login flow`() = runTest {
        storage.store("aal1-token")
        enrolledPinRecord()

        assertFailsWith<OryClientException.DeviceAuthentication.PinRequired> { client().authenticateWithDevice() }

        assertEquals(0, repository.stepUpChallenges)
        assertEquals(0, repository.logins)
        assertEquals("aal1-token", storage.sessionToken())
    }

    @Test
    fun `a PIN key returns an AAL2 session without its PIN`() = runTest {
        storage.store("aal2-token")
        enrolledPinRecord()
        sessionRepository.sessionResult = Result.success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL2))

        val result = client().authenticateWithDevice()

        assertEquals(0, repository.stepUpChallenges)
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, result.session.authenticatorAssuranceLevel)
    }

    @Test
    fun `a wrong PIN at step-up is an invalid PIN and keeps the session`() = runTest {
        // Given an AAL1 session, a PIN key, and Ory rejecting the proof a wrong PIN yields
        storage.store("aal1-token")
        val record = enrolledPinRecord()
        repository.submitLoginResult = Result.failure(pinRejection())

        // When the user steps up with another PIN
        assertFailsWith<OryClientException.DeviceAuthentication.InvalidPin> { client().authenticateWithDevice(pin = "9753") }

        // Then the proof reached Ory, it was not the right PIN's, and the session and key stay
        assertEquals(1, repository.logins)
        val proof = assertNotNull(repository.lastPinProof)
        assertFalse(proof.contentEquals(pinProof(record.clientKeyId, "step-up-nonce")))
        assertEquals("aal1-token", storage.sessionToken())
        assertEquals(record, records.record)
    }

    @Test
    fun `a step-up with PIN material that no PIN can unlock forgets the key and keeps the session`() = runTest {
        // Given an AAL1 session and a PIN key whose sealing key is gone
        storage.store("aal1-token")
        val record = enrolledPinRecord()
        sealingKeys.delete(record.pinSecret!!.sealingKeyAlias)

        // When the user steps up with the PIN
        assertFailsWith<OryClientException.DeviceAuthentication.NotEnrolled> { client().authenticateWithDevice(pin = PIN) }

        // Then no login flow was created, the key is gone so the user can enroll again, and the session stays
        assertEquals(0, repository.stepUpChallenges)
        assertNull(records.record)
        assertTrue("pin-key" in keys.deleted)
        assertEquals(OryDeviceEnrollmentState.NotEnrolled, client().deviceEnrollment())
        assertEquals("aal1-token", storage.sessionToken())
    }

    @Test
    fun `a step-up with a key without a PIN ignores a PIN and sends no proof`() = runTest {
        // Given an AAL1 session on a device whose key has no PIN
        storage.store("aal1-token")
        enrolledRecord()

        // When the app passes a PIN anyway
        val result = client().authenticateWithDevice(pin = PIN)

        // Then the key steps the session up by its signature alone
        assertNull(repository.lastPinProof)
        assertEquals("aal2-token", storage.sessionToken())
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, result.session.authenticatorAssuranceLevel)
    }

    @Test
    fun `Ory's verifier rejection of a key without a PIN stays a server error`() = runTest {
        // Given a key without a PIN, which sends no proof, and Ory rejecting its signature
        storage.store("aal1-token")
        enrolledRecord()
        repository.submitLoginResult = Result.failure(pinRejection())

        // When the user steps up, passing a PIN the key does not use
        val error = assertFailsWith<OryClientException.Server> { client().authenticateWithDevice(pin = PIN) }

        // Then the rejection is not about a PIN
        assertEquals(OryUiMessageId(4_000_044), error.messages.single().id)
        assertNull(repository.lastPinProof)
    }

    // PIN reset

    @Test
    fun `resetDevicePIN proves the key over the nonce and transport key and keeps the new secret under the new PIN`() = runTest {
        // Given an AAL1 session on a device with a PIN key
        storage.store("aal1-token")
        val record = enrolledPinRecord()

        // When the user sets a new PIN
        client().resetDevicePIN(NEW_PIN)

        // Then the key signed the raw nonce ‖ transport public key, without a prompt, with the session at hand
        val rotation = assertNotNull(repository.lastRotation)
        assertEquals(record.clientKeyId, rotation.clientKeyId)
        assertEquals("aal1-token", rotation.sessionToken)
        assertEquals(32, rotation.transportPublicKey.size)
        assertTrue(keys.verifies("pin-key", "nonce".toByteArray() + rotation.transportPublicKey, rotation.signature))
        assertEquals(0, prompter.prompts)
        // And it neither checked the session nor stepped up
        assertEquals(0, sessionRepository.whoamiCalls)
        assertEquals(0, repository.stepUpChallenges)
        assertEquals("aal1-token", storage.sessionToken())
        // And the same key now holds the new secret, which only the new PIN unlocks
        val updated = assertNotNull(records.record)
        assertEquals(record.copy(pinSecret = updated.pinSecret), updated)
        val vault = DevicePinVault(sealingKeys, "test.pin.")
        val protectedSecret = assertNotNull(updated.pinSecret)
        assertContentEquals(repository.rotatedPinSecret, vault.unlock(protectedSecret, NEW_PIN.toByteArray()))
        assertFalse(repository.rotatedPinSecret.contentEquals(vault.unlock(protectedSecret, PIN.toByteArray())))
        // And the key that sealed the old secret is gone
        assertEquals(listOf(record.pinSecret!!.sealingKeyAlias), sealingKeys.deleted)
        assertEquals(setOf(protectedSecret.sealingKeyAlias), sealingKeys.aliases)
    }

    @Test
    fun `a new PIN is the same PIN in the digits of every script`() = runTest {
        // Given a device with a PIN key
        storage.store("aal1-token")
        enrolledPinRecord()

        // When the user sets 7531, typed on an Arabic keyboard
        client().resetDevicePIN("٧٥٣١")

        // Then 7531 unlocks the new secret
        val protectedSecret = assertNotNull(records.record?.pinSecret)
        val vault = DevicePinVault(sealingKeys, "test.pin.")
        assertContentEquals(repository.rotatedPinSecret, vault.unlock(protectedSecret, NEW_PIN.toByteArray()))
    }

    @Test
    fun `a new PIN that breaks the policy is refused before any request`() = runTest {
        // Given a PIN key and a policy that asks for six characters
        storage.store("aal1-token")
        val record = enrolledPinRecord()
        val client = client {
            pinPolicy = OryPinPolicy { if (it.length < 6) OryPinPolicy.Violation.TooShort(minimumLength = 6) else null }
        }

        // When the user picks a shorter PIN, or an empty one
        val error = assertFailsWith<OryClientException.PinPolicyViolation> { client.resetDevicePIN(NEW_PIN) }
        val empty = assertFailsWith<OryClientException.PinPolicyViolation> { client().resetDevicePIN("") }
        assertFailsWith<IllegalArgumentException> { client { pinPolicy = OryPinPolicy { null } }.resetDevicePIN("") }

        // Then nothing was sent and the old PIN stays
        assertEquals(OryPinPolicy.Violation.TooShort(minimumLength = 6), error.violation)
        assertEquals(OryPinPolicy.Violation.TooShort(OryPinPolicy.DEFAULT_MINIMUM_LENGTH), empty.violation)
        assertEquals(0, repository.rotations)
        assertEquals(record, records.record)
        assertTrue(sealingKeys.deleted.isEmpty())
    }

    @Test
    fun `resetDevicePIN without a PIN key throws not enrolled`() = runTest {
        storage.store("aal1-token")

        // A device without a key
        assertFailsWith<OryClientException.DeviceAuthentication.NotEnrolled> { client().resetDevicePIN(NEW_PIN) }
        // A key without a PIN has no secret to issue again
        val record = enrolledRecord()
        assertFailsWith<OryClientException.DeviceAuthentication.NotEnrolled> { client().resetDevicePIN(NEW_PIN) }

        assertEquals(0, repository.rotations)
        assertEquals(record, records.record)
    }

    @Test
    fun `resetDevicePIN refuses another account's session`() = runTest {
        storage.store("aal1-token")
        val record = enrolledPinRecord()
        repository.enrollmentChallengeResult =
            Result.success(FakeDeviceAuthnRepository.challenge(nonce = "nonce", identityId = "identity-other"))

        assertFailsWith<OryClientException.DeviceAuthentication.EnrolledForAnotherAccount> {
            client().resetDevicePIN(NEW_PIN)
        }

        assertEquals(0, repository.rotations)
        assertEquals(record, records.record)
    }

    @Test
    fun `resetDevicePIN without a session throws not authenticated`() = runTest {
        // Given a PIN key on a signed-out device
        val record = enrolledPinRecord()

        // When the user sets a new PIN
        assertFailsWith<OryClientException.NotAuthenticated> { client().resetDevicePIN(NEW_PIN) }

        // Then nothing was sent and the old PIN stays
        assertEquals(0, repository.rotations)
        assertEquals(record, records.record)
    }

    @Test
    fun `a PIN reset in flight rejects every other device operation`() = runTest {
        // Given a reset waiting for Ory to issue the new secret
        storage.store("aal1-token")
        enrolledPinRecord()
        val inFlight = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        repository.duringSubmit = {
            inFlight.complete(Unit)
            release.await()
        }
        val client = client()
        val reset = async { client.resetDevicePIN(NEW_PIN) }
        inFlight.await()
        repository.duringSubmit = null

        // When other device operations start
        val others: List<suspend () -> Unit> = listOf(
            { client.resetDevicePIN("8642") },
            { client.loginWithDevice(pin = PIN) },
            { client.authenticateWithDevice(pin = PIN) },
            { client.enrollDevice("Pixel 9", OryDeviceProtection.Pin("8642")) },
            { client.removeDevice() },
            { client.forgetDevice() },
        )

        // Then each is rejected without a request, and the reset still completes
        others.forEach { operation ->
            assertFailsWith<OryClientException.DeviceAuthentication.OperationInProgress> { operation() }
        }
        assertEquals(1, repository.rotations)
        assertEquals(0, repository.logins)
        release.complete(Unit)
        reset.await()
        assertContentEquals(
            repository.rotatedPinSecret,
            DevicePinVault(sealingKeys, "test.pin.").unlock(assertNotNull(records.record?.pinSecret), NEW_PIN.toByteArray()),
        )
    }

    @Test
    fun `a failed PIN reset ends its device operation`() = runTest {
        // Given a reset that Ory refused
        storage.store("aal1-token")
        enrolledPinRecord()
        repository.rotationError = OryClientException.ReauthenticationRequired()
        val client = client()
        assertFailsWith<OryClientException.ReauthenticationRequired> { client.resetDevicePIN(NEW_PIN) }

        // When the user tries again after signing in again
        repository.rotationError = null
        client.resetDevicePIN(NEW_PIN)

        // Then the second reset ran and holds the new secret
        assertEquals(2, repository.rotations)
        assertContentEquals(
            repository.rotatedPinSecret,
            DevicePinVault(sealingKeys, "test.pin.").unlock(assertNotNull(records.record?.pinSecret), NEW_PIN.toByteArray()),
        )
    }

    @Test
    fun `Ory's demand for a second factor reaches the caller and keeps the old PIN`() = runTest {
        // Given a PIN key, and a project that requires AAL2 for settings while the key still works,
        // which Ory enforces when the settings flow is created
        storage.store("aal1-token")
        val record = enrolledPinRecord()
        repository.enrollmentChallengeResult = Result.failure(OryClientException.SecondFactorRequired())

        assertFailsWith<OryClientException.SecondFactorRequired> { client().resetDevicePIN(NEW_PIN) }

        // Then nothing was signed or rotated, and the old secret still opens with the old PIN
        assertEquals(0, repository.rotations)
        assertEquals(record, records.record)
        assertContentEquals(
            repository.pinSecret,
            DevicePinVault(sealingKeys, "test.pin.").unlock(record.pinSecret!!, PIN.toByteArray()),
        )
        assertEquals(setOf(record.pinSecret!!.sealingKeyAlias), sealingKeys.aliases)
    }

    @Test
    fun `a session outside the privileged window must sign in again and keeps the old PIN`() = runTest {
        // Given a PIN key, and Ory refusing the rotation for a session that is too old
        storage.store("aal1-token")
        val record = enrolledPinRecord()
        repository.rotationError = OryClientException.ReauthenticationRequired()

        assertFailsWith<OryClientException.ReauthenticationRequired> { client().resetDevicePIN(NEW_PIN) }

        // Then the old secret and its sealing key stay
        assertEquals(1, repository.rotations)
        assertEquals(record, records.record)
        assertEquals(setOf(record.pinSecret!!.sealingKeyAlias), sealingKeys.aliases)
    }

    @Test
    fun `a rotation without a new secret means the project does not offer PIN keys`() = runTest {
        storage.store("aal1-token")
        val record = enrolledPinRecord()
        repository.rotationIssuesSecret = false

        assertFailsWith<OryClientException.DeviceAuthentication.NotEnabled> { client().resetDevicePIN(NEW_PIN) }

        assertEquals(record, records.record)
        assertEquals(setOf(record.pinSecret!!.sealingKeyAlias), sealingKeys.aliases)
    }

    @Test
    fun `a reset recovers a PIN key whose sealed secret no PIN can unlock`() = runTest {
        // Given a PIN key whose sealing key is gone
        storage.store("aal1-token")
        val record = enrolledPinRecord()
        sealingKeys.delete(record.pinSecret!!.sealingKeyAlias)

        client().resetDevicePIN(NEW_PIN)

        // Then the key stays and the new PIN unlocks the new secret
        val updated = assertNotNull(records.record)
        assertEquals(record.keyAlias, updated.keyAlias)
        assertContentEquals(
            repository.rotatedPinSecret,
            DevicePinVault(sealingKeys, "test.pin.").unlock(updated.pinSecret!!, NEW_PIN.toByteArray()),
        )
    }

    @Test
    fun `a reset cancelled after Ory issued the new secret still stores it under the new PIN`() = runTest {
        // Given a PIN key, and a reset that is cancelled while it seals the new secret
        storage.store("aal1-token")
        val record = enrolledPinRecord()
        val client = client()
        lateinit var reset: Job
        sealingKeys.onCreate = { reset.cancel() }

        // When the reset runs
        reset = launch { client.resetDevicePIN(NEW_PIN) }
        reset.join()

        // Then the record holds the secret Ory now expects, and only its sealing key is left
        assertTrue(reset.isCancelled)
        val updated = assertNotNull(records.record)
        assertContentEquals(
            repository.rotatedPinSecret,
            DevicePinVault(sealingKeys, "test.pin.").unlock(updated.pinSecret!!, NEW_PIN.toByteArray()),
        )
        assertEquals(setOf(updated.pinSecret!!.sealingKeyAlias), sealingKeys.aliases)
        assertEquals(listOf(record.pinSecret!!.sealingKeyAlias), sealingKeys.deleted)
    }

    @Test
    fun `a reset whose record cannot be saved keeps only the sealing key the record names`() = runTest {
        // Given a PIN key, and a write that fails before it changes the record
        storage.store("aal1-token")
        val record = enrolledPinRecord()
        records.failWrite = IOException("disk full")

        assertFailsWith<OryClientException.Storage> { client().resetDevicePIN(NEW_PIN) }

        // Then the record and its sealing key stay, and the new sealing key is gone
        assertEquals(record, records.record)
        assertEquals(setOf(record.pinSecret!!.sealingKeyAlias), sealingKeys.aliases)
    }

    @Test
    fun `a reset whose saved record reports a failure keeps only the new sealing key`() = runTest {
        // Given a PIN key, and a write that changes the record but still fails
        storage.store("aal1-token")
        val record = enrolledPinRecord()
        records.failAfterWrite = IOException("disk full")

        assertFailsWith<OryClientException.Storage> { client().resetDevicePIN(NEW_PIN) }

        // Then the record names the new secret, and the old sealing key is gone
        val updated = assertNotNull(records.record)
        assertEquals(setOf(updated.pinSecret!!.sealingKeyAlias), sealingKeys.aliases)
        assertEquals(listOf(record.pinSecret!!.sealingKeyAlias), sealingKeys.deleted)
    }

    @Test
    fun `a PIN protection hides the PIN in its description`() {
        val protection = OryDeviceProtection.Pin("2580")

        assertFalse("2580" in protection.toString())
        assertEquals(OryDeviceProtection.Pin("2580"), protection)
        assertNotEquals<OryDeviceProtection>(OryDeviceProtection.Pin("2581"), protection)
    }

    private companion object {
        const val PIN = "2580"
        const val NEW_PIN = "7531"
    }
}

package sh.ory.oryclient

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import sh.ory.oryclient.internal.DeviceAuthnComponents
import sh.ory.oryclient.internal.OryClientComponents
import sh.ory.oryclient.internal.deviceauthn.DeviceKeyRecord
import sh.ory.oryclient.internal.deviceauthn.DevicePinVault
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
import sh.ory.oryclient.support.testActivity

class OryClientDeviceManagementTest {

    private val storage = InMemorySessionStorage()
    private val keys = FakeDeviceKeys()
    private val records = InMemoryDeviceKeyRecords()
    private val repository = FakeDeviceAuthnRepository()
    private val prompter = FakeBiometricPrompter()
    private val sealingKeys = FakePinSealingKeys()
    private val enrolledAt = Instant.parse("2026-11-01T10:00:00Z")

    private fun client(
        deviceAuthn: DeviceAuthnComponents? = DeviceAuthnComponents(keys, records, prompter, sealingKeys),
    ): OryClient = OryClient(
        configuration = OryClientConfiguration("https://example.projects.oryapis.com", storage),
        components = OryClientComponents(
            loginRepository = FakeLoginRepository(),
            registrationRepository = FakeRegistrationRepository(),
            verificationRepository = FakeVerificationRepository(),
            recoveryRepository = FakeRecoveryRepository(),
            settingsRepository = FakeSettingsRepository(),
            sessionRepository = FakeSessionRepository(),
            storage = storage,
            deviceAuthnRepository = repository,
            deviceAuthn = deviceAuthn,
        ),
    )

    private suspend fun thisDevice(
        userVerification: OryDeviceUserVerification = OryDeviceUserVerification.None,
    ): DeviceKeyRecord {
        val pinSecret = if (userVerification == OryDeviceUserVerification.Pin) {
            DevicePinVault(sealingKeys, "test.pin.").seal(ByteArray(32) { 1 }, "2580".toByteArray())
        } else {
            null
        }
        val record = DeviceKeyRecord(
            schemaVersion = DeviceKeyRecord.SCHEMA_VERSION,
            clientKeyId = keys.preload("this-device"),
            keyAlias = "this-device",
            userVerification = userVerification.value,
            identityId = "identity-1",
            pinSecret = pinSecret,
        )
        records.write(record)
        return record
    }

    private fun listed(
        clientKeyId: String,
        name: String = "Pixel 10",
        platform: String = "Android",
        state: String = "confirmed",
        userVerification: String? = "none",
    ) = ListedDeviceKey(clientKeyId, name, enrolledAt, platform, state, userVerification)

    private fun anotherDevice(clientKeyId: String = "other-key") = OryEnrolledDevice(
        clientKeyId = clientKeyId,
        name = "iPhone",
        enrolledAt = enrolledAt,
        platform = OryEnrolledDevice.Platform.IOS,
        userVerification = OryDeviceUserVerification.Platform,
        isLocked = false,
        isCurrentDevice = false,
    )

    // Listing

    @Test
    fun `enrolledDevices lists the identity's keys and marks this device`() = runTest {
        // Given this device's key and another device's locked PIN key
        storage.store("ory_st_1")
        val record = thisDevice()
        repository.listedKeys = Result.success(
            listOf(
                listed(record.clientKeyId),
                listed("other-key", name = "iPhone", platform = "iOS", state = "locked", userVerification = "pin"),
            ),
        )

        // When the app lists the devices
        val devices = client().enrolledDevices()

        // Then both show, in Ory's order, with this device marked
        assertEquals(
            listOf(
                OryEnrolledDevice(
                    clientKeyId = record.clientKeyId,
                    name = "Pixel 10",
                    enrolledAt = enrolledAt,
                    platform = OryEnrolledDevice.Platform.Android,
                    userVerification = OryDeviceUserVerification.None,
                    isLocked = false,
                    isCurrentDevice = true,
                ),
                OryEnrolledDevice(
                    clientKeyId = "other-key",
                    name = "iPhone",
                    enrolledAt = enrolledAt,
                    platform = OryEnrolledDevice.Platform.IOS,
                    userVerification = OryDeviceUserVerification("pin"),
                    isLocked = true,
                    isCurrentDevice = false,
                ),
            ),
            devices,
        )
    }

    @Test
    fun `a record restored without its Keystore key marks no entry as this device`() = runTest {
        // Given a record from a backup whose key this device does not have
        storage.store("ory_st_1")
        records.write(DeviceKeyRecord(DeviceKeyRecord.SCHEMA_VERSION, "restored-key", "missing-alias", "none", "identity-1"))
        repository.listedKeys = Result.success(listOf(listed("restored-key")))

        // When the app lists the devices, then the restored key's entry is not this device
        assertFalse(client().enrolledDevices().single().isCurrentDevice)
    }

    @Test
    fun `a key without a recorded user verification asks nothing of its user`() = runTest {
        storage.store("ory_st_1")
        repository.listedKeys = Result.success(listOf(listed("old-key", userVerification = null)))

        assertEquals(OryDeviceUserVerification.None, client().enrolledDevices().single().userVerification)
    }

    @Test
    fun `a device that cannot hold keys lists the identity's other devices`() = runTest {
        storage.store("ory_st_1")
        repository.listedKeys = Result.success(listOf(listed("other-key")))

        val devices = client(deviceAuthn = null).enrolledDevices()

        assertFalse(devices.single().isCurrentDevice)
    }

    // Reconciling this device's key

    @Test
    fun `a list without this device's key removes the key and its record`() = runTest {
        listOf(emptyList(), listOf(listed("other-key"))).forEach { listedKeys ->
            // Given this device's key, which the account no longer has, for example after it was
            // removed on another device
            storage.store("ory_st_1")
            thisDevice()
            repository.listedKeys = Result.success(listedKeys)

            // When the app lists the devices
            val devices = client().enrolledDevices()

            // Then the key that can never sign again is gone from this device
            assertEquals(listedKeys.map { it.clientKeyId }, devices.map { it.clientKeyId })
            assertTrue(devices.none { it.isCurrentDevice })
            assertNull(records.record)
            assertNull(keys.publicKey("this-device"))
            assertEquals(OryDeviceEnrollmentState.NotEnrolled, client().deviceEnrollment())
        }
    }

    @Test
    fun `a list with this device's key keeps it`() = runTest {
        storage.store("ory_st_1")
        val record = thisDevice()
        repository.listedKeys = Result.success(listOf(listed("other-key"), listed(record.clientKeyId)))

        client().enrolledDevices()

        assertEquals(record, records.record)
        assertTrue(keys.deleted.isEmpty())
    }

    @Test
    fun `a failed list keeps this device's key`() = runTest {
        storage.store("ory_st_1")
        val record = thisDevice()
        repository.listedKeys = Result.failure(OryClientException.Network(java.io.IOException("offline")))

        assertFailsWith<OryClientException.Network> { client().enrolledDevices() }

        assertEquals(record, records.record)
        assertTrue(keys.deleted.isEmpty())
    }

    @Test
    fun `another account's list keeps this device's key`() = runTest {
        // Given this device's key of identity-1 while identity-2 is signed in
        storage.store("ory_st_1")
        val record = thisDevice()
        repository.listedIdentityId = "identity-2"
        repository.listedKeys = Result.success(listOf(listed("their-key")))

        client().enrolledDevices()

        assertEquals(record, records.record)
    }

    @Test
    fun `a list from a flow without device authentication keeps this device's key`() = runTest {
        storage.store("ory_st_1")
        val record = thisDevice()
        repository.listsKeyIds = false

        client().enrolledDevices()

        assertEquals(record, records.record)
    }

    @Test
    fun `a key enrolled while the list loads is kept`() = runTest {
        // Given a list fetched before a new enrollment replaced this device's key
        storage.store("ory_st_1")
        thisDevice()
        val replacement = DeviceKeyRecord(
            schemaVersion = DeviceKeyRecord.SCHEMA_VERSION,
            clientKeyId = keys.preload("new-key"),
            keyAlias = "new-key",
            userVerification = OryDeviceUserVerification.None.value,
            identityId = "identity-1",
        )
        repository.listedKeys = Result.success(listOf(listed("other-key")))
        repository.duringListing = { records.write(replacement) }

        // When
        client().enrolledDevices()

        // Then the replacement, which the list could not know about, stays with its key
        assertEquals(replacement, records.record)
        assertFalse("new-key" in keys.deleted)
    }

    @Test
    fun `a key enrolled while the list loads is marked as this device when the list has it`() = runTest {
        // Given an enrollment that replaces this device's key before Ory answers the list
        storage.store("ory_st_1")
        thisDevice()
        val replacementId = keys.preload("new-key")
        repository.duringListing = {
            records.write(DeviceKeyRecord(DeviceKeyRecord.SCHEMA_VERSION, replacementId, "new-key", "none", "identity-1"))
        }
        repository.listedKeys = Result.success(listOf(listed("other-key"), listed(replacementId)))

        // When / Then
        assertEquals(listOf(false, true), client().enrolledDevices().map { it.isCurrentDevice })
    }

    @Test
    fun `a list while another device operation runs keeps this device's key`() = runTest {
        // Given a removal of another device that is still waiting for Ory
        storage.store("ory_st_1")
        val record = thisDevice()
        val releaseRemoval = CompletableDeferred<Unit>()
        val removalStarted = CompletableDeferred<Unit>()
        repository.duringSubmit = {
            removalStarted.complete(Unit)
            releaseRemoval.await()
        }
        val client = client()
        val removal = async { client.removeDevice(anotherDevice()) }
        removalStarted.await()
        repository.listedKeys = Result.success(listOf(listed("other-key")))

        // When the devices are listed meanwhile
        client.enrolledDevices()

        // Then the key stays, and the next list after the operation can remove it
        assertEquals(record, records.record)
        releaseRemoval.complete(Unit)
        removal.await()
    }

    @Test
    fun `enrolledDevices without a session throws NotAuthenticated`() = runTest {
        assertFailsWith<OryClientException.NotAuthenticated> { client().enrolledDevices() }
        assertEquals(0, repository.listings)
    }

    // Removing another device

    @Test
    fun `removing another device keeps this device's key`() = runTest {
        storage.store("ory_st_1")
        val record = thisDevice()

        client().removeDevice(anotherDevice())

        assertEquals(listOf("other-key" to "ory_st_1"), repository.removals)
        assertEquals(record, records.record)
        assertNotNull(keys.publicKey(record.keyAlias))
    }

    @Test
    fun `removing the entry of this device also deletes its key`() = runTest {
        storage.store("ory_st_1")
        val record = thisDevice()

        client().removeDevice(anotherDevice(clientKeyId = record.clientKeyId))

        assertNull(records.record)
        assertNull(keys.publicKey(record.keyAlias))
    }

    @Test
    fun `a device that cannot hold keys removes another device`() = runTest {
        storage.store("ory_st_1")

        client(deviceAuthn = null).removeDevice(anotherDevice())

        assertEquals(listOf("other-key" to "ory_st_1"), repository.removals)
    }

    @Test
    fun `a removal that needs a second factor steps up with this device's key and tries again`() = runTest {
        // Given an AAL1 session that Ory does not let remove keys
        storage.store("aal1-token")
        val record = thisDevice()
        repository.removalFailures += OryClientException.SecondFactorRequired()

        // When the user removes another device
        client().removeDevice(anotherDevice())

        // Then this device's key stepped the session up, and the removal went again with the new token
        assertEquals(record.clientKeyId, repository.lastLogin?.first)
        assertEquals(listOf("other-key" to "aal1-token", "other-key" to "aal2-token"), repository.removals)
        assertEquals("aal2-token", storage.sessionToken())
    }

    @Test
    fun `the step-up of a removal keeps another account's key`() = runTest {
        // Given this device's key of one account while another account, which Ory does not name
        // before the second factor, removes one of its devices
        storage.store("aal1-token")
        val record = thisDevice()
        repository.removalFailures += OryClientException.SecondFactorRequired()
        repository.submitLoginResult = Result.failure(
            OryClientException.Server(
                status = 400,
                errorId = null,
                messages = listOf(OryUiMessage(OryUiMessageId(4_000_042), "Rejected.", OryUiMessage.Kind.Error)),
            ),
        )
        repository.listedKeys = Result.failure(OryClientException.SecondFactorRequired())

        // When / Then
        assertFailsWith<OryClientException.DeviceAuthentication.KeyNotRegistered> { client().removeDevice(anotherDevice()) }
        assertEquals(record, records.record)
        assertTrue(keys.deleted.isEmpty())
    }

    @Test
    fun `a removal that needs a second factor fails on a device without a key`() = runTest {
        storage.store("aal1-token")
        repository.removalFailures += OryClientException.SecondFactorRequired()

        assertFailsWith<OryClientException.SecondFactorRequired> { client().removeDevice(anotherDevice()) }

        assertEquals(0, repository.stepUpChallenges)
    }

    @Test
    fun `the step-up of a removal shows the biometric prompt for a key with biometrics`() = runTest {
        storage.store("aal1-token")
        thisDevice(userVerification = OryDeviceUserVerification.Platform)
        repository.removalFailures += OryClientException.SecondFactorRequired()

        client().removeDevice(anotherDevice(), testActivity())

        assertEquals(1, prompter.prompts)
        assertEquals(2, repository.removals.size)
    }

    @Test
    fun `a removal that needs a second factor does not step up with a PIN key`() = runTest {
        // Given an AAL1 session on a device whose key needs its PIN to step up
        storage.store("aal1-token")
        val record = thisDevice(userVerification = OryDeviceUserVerification.Pin)
        repository.removalFailures += OryClientException.SecondFactorRequired()

        // When the user removes this device
        assertFailsWith<OryClientException.SecondFactorRequired> { client().removeDevice() }

        // Then Ory's answer stands: no step-up, one attempt, and the key stays
        assertEquals(0, repository.stepUpChallenges)
        assertEquals(1, repository.removals.size)
        assertEquals(record, records.record)
        assertEquals("aal1-token", storage.sessionToken())
    }

    @Test
    fun `removing this device deletes the sealing key of its PIN`() = runTest {
        storage.store("aal2-token")
        val record = thisDevice(userVerification = OryDeviceUserVerification.Pin)

        client().removeDevice()

        assertNull(records.record)
        assertEquals(listOf(record.pinSecret!!.sealingKeyAlias), sealingKeys.deleted)
        assertTrue(sealingKeys.aliases.isEmpty())
    }

    @Test
    fun `a removal that needs a recent sign-in fails without a step-up`() = runTest {
        storage.store("ory_st_1")
        thisDevice()
        repository.removalFailures += OryClientException.ReauthenticationRequired()

        assertFailsWith<OryClientException.ReauthenticationRequired> { client().removeDevice(anotherDevice()) }

        assertEquals(0, repository.stepUpChallenges)
    }

    // Removing this device

    @Test
    fun `removeDevice removes this device's key from the identity and from this device`() = runTest {
        storage.store("ory_st_1")
        val record = thisDevice()

        client().removeDevice()

        assertEquals(listOf(record.clientKeyId to "ory_st_1"), repository.removals)
        assertNull(records.record)
        assertNull(keys.publicKey(record.keyAlias))
        assertEquals(OryDeviceEnrollmentState.NotEnrolled, client().deviceEnrollment())
    }

    @Test
    fun `removeDevice on a device without a key throws NotEnrolled`() = runTest {
        storage.store("ory_st_1")

        assertFailsWith<OryClientException.DeviceAuthentication.NotEnrolled> { client().removeDevice() }

        assertTrue(repository.removals.isEmpty())
    }

    @Test
    fun `a failed removal keeps this device's key`() = runTest {
        storage.store("ory_st_1")
        val record = thisDevice()
        repository.removalFailures += OryClientException.Network(java.io.IOException("offline"))

        assertFailsWith<OryClientException.Network> { client().removeDevice() }

        assertEquals(record, records.record)
        assertNotNull(keys.publicKey(record.keyAlias))
    }

    @Test
    fun `a removal is rejected while another device operation runs`() = runTest {
        // Given a removal waiting for the server
        storage.store("ory_st_1")
        thisDevice()
        val inFlight = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        repository.duringSubmit = {
            inFlight.complete(Unit)
            release.await()
        }
        val client = client()
        val removal = async { client.removeDevice(anotherDevice()) }
        inFlight.await()

        // When another removal starts
        assertFailsWith<OryClientException.DeviceAuthentication.OperationInProgress> {
            client.removeDevice(anotherDevice(clientKeyId = "third-key"))
        }

        // Then the first one still completes
        release.complete(Unit)
        removal.await()
        assertEquals(listOf("other-key"), repository.removals.map { it.first })
    }

    // Forgetting this device

    @Test
    fun `forgetDevice deletes this device's key without calling Ory`() = runTest {
        val record = thisDevice()

        client().forgetDevice()

        assertNull(records.record)
        assertNull(keys.publicKey(record.keyAlias))
        assertTrue(repository.removals.isEmpty())
        assertEquals(OryDeviceEnrollmentState.NotEnrolled, client().deviceEnrollment())
    }

    @Test
    fun `forgetDevice deletes the sealing key of a PIN key`() = runTest {
        // Given a PIN key on this device
        val record = thisDevice(userVerification = OryDeviceUserVerification.Pin)

        // When the device forgets it
        client().forgetDevice()

        // Then the key, its record and the key that sealed its PIN secret are gone
        assertNull(records.record)
        assertNull(keys.publicKey(record.keyAlias))
        assertEquals(listOf(record.pinSecret!!.sealingKeyAlias), sealingKeys.deleted)
        assertTrue(sealingKeys.aliases.isEmpty())
    }

    @Test
    fun `forgetDevice on a device without a key does nothing`() = runTest {
        client().forgetDevice()
        client(deviceAuthn = null).forgetDevice()

        assertNull(records.record)
    }
}

package sh.ory.oryclient.internal.deviceauthn

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class FileDeviceKeyRecordsTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val records = FileDeviceKeyRecords(context, "https://one.example.com")
    private val otherProject = FileDeviceKeyRecords(context, "https://two.example.com")
    private val record = DeviceKeyRecord(DeviceKeyRecord.SCHEMA_VERSION, "key-1", "alias-1", "none", "identity-1")

    @AfterTest
    fun tearDown() {
        listOf(records.scope, otherProject.scope).forEach {
            context.deleteSharedPreferences(it)
            context.noBackupFilesDir.resolve(it).delete()
        }
    }

    @Test
    fun aRecordRoundTrips() = runTest {
        records.write(record)

        assertEquals(record, records.read())
    }

    @Test
    fun aClearedRecordIsGone() = runTest {
        records.write(record)

        records.clear()

        assertNull(records.read())
    }

    @Test
    fun projectsKeepSeparateRecords() = runTest {
        records.write(record)

        assertNull(otherProject.read())
        assertNotEquals(records.scope, otherProject.scope)
    }

    @Test
    fun anUnreadableRecordReadsAsNone() = runTest {
        context.noBackupFilesDir.resolve(records.scope).writeText("{")

        assertNull(records.read())
    }

    @Test
    fun aRecordFromVersion010StaysEnrolled() = runTest {
        // Given a record as version 0.1.0 stored it
        val json = """{"schema_version":1,"client_key_id":"key-1","key_alias":"alias-1",""" +
            """"user_verification":"none","identity_id":"identity-1"}"""
        context.getSharedPreferences(records.scope, Context.MODE_PRIVATE).edit().putString("device_key", json).commit()

        // When it is read
        val read = records.read()

        // Then the record is the same and only the file holds it
        assertEquals(record, read)
        assertEquals(json, context.noBackupFilesDir.resolve(records.scope).readText())
        assertFalse(context.getSharedPreferences(records.scope, Context.MODE_PRIVATE).contains("device_key"))
    }
}

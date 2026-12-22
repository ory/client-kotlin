package sh.ory.oryclient.internal.deviceauthn

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class SharedPreferencesDeviceKeyRecordsTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val records = SharedPreferencesDeviceKeyRecords(context, "https://one.example.com")
    private val otherProject = SharedPreferencesDeviceKeyRecords(context, "https://two.example.com")
    private val record = DeviceKeyRecord(DeviceKeyRecord.SCHEMA_VERSION, "key-1", "alias-1", "none", "identity-1")

    @AfterTest
    fun tearDown() {
        context.deleteSharedPreferences(records.scope)
        context.deleteSharedPreferences(otherProject.scope)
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
        context.getSharedPreferences(records.scope, Context.MODE_PRIVATE).edit().putString("device_key", "{").commit()

        assertNull(records.read())
    }
}

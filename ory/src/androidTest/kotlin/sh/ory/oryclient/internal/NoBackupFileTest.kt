package sh.ory.oryclient.internal

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NoBackupFileTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "test.${UUID.randomUUID()}"
    private val file = File(context.noBackupFilesDir, name)
    private val temporaryFile = File(context.noBackupFilesDir, "$name.tmp")
    private val preferences get() = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    @AfterTest
    fun tearDown() {
        context.deleteSharedPreferences(name)
        file.delete()
        temporaryFile.delete()
    }

    private fun noBackupFile() = NoBackupFile(context, name, preferencesKey = "value")

    @Test
    fun aValueFromPreferencesMovesUnchanged() {
        // Given a value version 0.1.0 stored
        preferences.edit().putString("value", "old").commit()

        // When it is read
        val value = noBackupFile().read()

        // Then only the file holds it
        assertEquals("old", value)
        assertEquals("old", file.readText())
        assertFalse(preferences.contains("value"))
        assertEquals("old", noBackupFile().read())
    }

    @Test
    fun anExistingFileWinsOverPreferences() {
        // Given both copies, as after a crash before the old one was deleted and a later write
        preferences.edit().putString("value", "old").commit()
        noBackupFile().write("new")

        // Then the file's value stays and the old one goes
        assertEquals("new", noBackupFile().read())
        assertFalse(preferences.contains("value"))
    }

    @Test
    fun aClearAlsoRemovesTheOldValue() {
        // Given a value version 0.1.0 stored
        preferences.edit().putString("value", "old").commit()

        // When it is cleared before any read
        noBackupFile().clear()

        // Then the next start finds nothing
        assertNull(noBackupFile().read())
        assertFalse(preferences.contains("value"))
    }

    @Test
    fun theAppsOwnPreferencesStay() {
        // Given an app that keeps its own setting in the file it named
        preferences.edit().putString("value", "old").putString("setting", "kept").commit()

        assertEquals("old", noBackupFile().read())

        assertEquals(mapOf<String, Any?>("setting" to "kept"), preferences.all)
    }

    @Test
    fun aFailedWriteThrowsAndKeepsTheEarlierValue() {
        // Given a stored value and a temporary file that cannot be written
        noBackupFile().write("first")
        assertTrue(temporaryFile.mkdir())

        assertFailsWith<IOException> { noBackupFile().write("second") }

        assertEquals("first", noBackupFile().read())
    }

    @Test
    fun aFailedMoveThrows() {
        // Given a directory in place of the file, so the written value cannot take its name
        assertTrue(file.mkdir())

        assertFailsWith<IOException> { noBackupFile().write("value") }
    }
}

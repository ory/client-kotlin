package sh.ory.oryclient.internal.network

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class InstallationIdStoreTest {

    private val directory: File = Files.createTempDirectory("ory-installation-id").toFile()
    private val nested = File(directory, "nested")
    private val file = File(nested, "installation-id")

    @AfterTest
    fun tearDown() {
        file.setReadable(true)
        directory.deleteRecursively()
    }

    @Test
    fun `the ID is created once and read back by a later launch`() = runTest {
        // Given
        val first = assertNotNull(InstallationIdStore { file }.id())

        // When
        val second = InstallationIdStore { file }.id()

        // Then
        assertEquals(first, second)
        assertEquals(first.toString(), file.readText())
    }

    @Test
    fun `removing the file, as clearing the app's data does, gives a new ID`() = runTest {
        // Given
        val first = assertNotNull(InstallationIdStore { file }.id())
        file.delete()

        // When
        val second = InstallationIdStore { file }.id()

        // Then
        assertNotNull(second)
        assertNotEquals(first, second)
    }

    @Test
    fun `the file is resolved only when the ID is first needed`() = runTest {
        // Given
        var resolved = 0
        val store = InstallationIdStore {
            resolved++
            file
        }

        // When
        val before = resolved
        store.id()
        store.id()

        // Then
        assertEquals(0, before)
        assertEquals(1, resolved)
    }

    @Test
    fun `a file that does not hold a UUID is replaced`() = runTest {
        // Given
        nested.mkdirs()
        file.writeText("not-a-uuid")

        // When
        val id = assertNotNull(InstallationIdStore { file }.id())

        // Then
        assertEquals(id.toString(), file.readText())
    }

    @Test
    fun `a file that cannot be read keeps its ID and no ID is returned`() = runTest {
        // Given
        val stored = assertNotNull(InstallationIdStore { file }.id())
        file.setReadable(false)

        // When
        val id = InstallationIdStore { file }.id()

        // Then
        assertNull(id)
        file.setReadable(true)
        assertEquals(stored.toString(), file.readText())
    }
}

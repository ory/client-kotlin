package sh.ory.oryclient.internal.network

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps the random ID sent in the [HEADER] header in a file in
 * `Context.noBackupFilesDir`. Deleting the app removes it and Auto Backup never
 * copies it, so every install on every device gets its own ID. SharedPreferences
 * would be restored from a backup.
 *
 * [file] is resolved on the first [id] call, on the I/O dispatcher: Android
 * creates `noBackupFilesDir` when it is first read.
 */
internal class InstallationIdStore(file: () -> File) {

    private val file by lazy(file)

    private val mutex = Mutex()

    @Volatile
    private var cached: UUID? = null

    /**
     * The ID, created on first use, or `null` when the file can neither be read
     * nor created; the next call tries again.
     */
    suspend fun id(): UUID? = cached ?: mutex.withLock {
        cached ?: withContext(Dispatchers.IO) { loadLocked() }.also { cached = it }
    }

    // Other processes of the app use the same file, so reading and creating it
    // run under a lock on a file next to it.
    private fun loadLocked(): UUID? = try {
        file.parentFile?.mkdirs()
        RandomAccessFile(File("${file.path}.lock"), "rw").channel.use { channel ->
            channel.lock().use { load() }
        }
    } catch (_: IOException) {
        null
    }

    private fun load(): UUID? {
        if (file.exists()) {
            val text = try {
                file.readText()
            } catch (_: IOException) {
                return null
            }
            parse(text)?.let { return it }
            if (!file.delete()) return null
        }
        return create()
    }

    private fun create(): UUID? {
        val id = UUID.randomUUID()
        return try {
            if (!file.createNewFile()) return null
            file.writeText(id.toString())
            id
        } catch (_: IOException) {
            null
        }
    }

    private fun parse(text: String): UUID? =
        text.takeIf { it.length == UUID_LENGTH }?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    companion object {
        const val HEADER: String = "Ory-Client-Installation-Id"
        private const val UUID_LENGTH = 36

        @Volatile
        private var shared: InstallationIdStore? = null

        /** The one store of the app, shared by every client. */
        fun shared(context: Context): InstallationIdStore = shared ?: synchronized(this) {
            val applicationContext = context.applicationContext
            shared ?: InstallationIdStore {
                File(applicationContext.noBackupFilesDir, "sh.ory.oryclient.installation-id")
            }.also { shared = it }
        }
    }
}

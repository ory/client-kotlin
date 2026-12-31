package sh.ory.oryclient.internal

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * One value in a file in `Context.noBackupFilesDir`, which Auto Backup and a transfer to a new
 * device leave out.
 *
 * Version 0.1.0 kept the value in the SharedPreferences file [name] under [preferencesKey]. The
 * first [read] moves it. Every function does file I/O and throws [IOException] when it fails.
 */
internal class NoBackupFile(
    context: Context,
    private val name: String,
    private val preferencesKey: String,
) {
    private val applicationContext = context.applicationContext

    private val file by lazy { File(applicationContext.noBackupFilesDir, name) }
    private val temporaryFile by lazy { File(applicationContext.noBackupFilesDir, "$name.tmp") }

    private val preferences: SharedPreferences
        get() = applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    private var isOutOfPreferences = false

    fun read(): String? = synchronized(lock) {
        if (!isOutOfPreferences) {
            if (!file.exists()) preferences.getString(preferencesKey, null)?.let(::replace)
            removeFromPreferences()
        }
        if (file.exists()) file.readText() else null
    }

    fun write(value: String): Unit = synchronized(lock) { replace(value) }

    /** Removes the old copy first: left alone, it would come back on the next start. */
    fun clear(): Unit = synchronized(lock) {
        if (!isOutOfPreferences) removeFromPreferences()
        Files.deleteIfExists(temporaryFile.toPath())
        Files.deleteIfExists(file.toPath())
    }

    // android.util.AtomicFile only logs a failed sync or rename, so a lost value would look saved.
    private fun replace(value: String) {
        FileOutputStream(temporaryFile).use {
            it.write(value.toByteArray())
            it.fd.sync()
        }
        Files.move(temporaryFile.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    private fun removeFromPreferences() {
        val old = preferences
        // An app that chose the name itself may keep its own values in the same file.
        val removed = if (old.all.keys.any { it != preferencesKey }) {
            old.edit().remove(preferencesKey).commit()
        } else {
            applicationContext.deleteSharedPreferences(name)
        }
        if (!removed) throw IOException("The value could not be removed from SharedPreferences.")
        isOutOfPreferences = true
    }

    private companion object {
        /** Two clients can use the same file, so all files share one lock. */
        val lock = Any()
    }
}

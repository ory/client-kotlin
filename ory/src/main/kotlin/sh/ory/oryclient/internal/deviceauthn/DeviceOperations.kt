package sh.ory.oryclient.internal.deviceauthn

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import sh.ory.oryclient.OryClientException

/**
 * Runs one device operation at a time per record scope, across every client in the process. A
 * second operation is rejected, not queued: it would act on a key the first one may replace.
 */
internal object DeviceOperations {

    private val mutex = Mutex()
    private val activeScopes = mutableSetOf<String>()

    suspend fun <T> perform(scope: String, operation: suspend () -> T): T {
        currentCoroutineContext().ensureActive()
        val started = mutex.withLock { activeScopes.add(scope) }
        if (!started) throw OryClientException.DeviceAuthentication.OperationInProgress()
        try {
            return operation()
        } finally {
            withContext(NonCancellable) { mutex.withLock { activeScopes.remove(scope) } }
        }
    }
}

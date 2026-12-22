package sh.ory.oryclient.internal.deviceauthn

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import java.security.Signature
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.R
import sh.ory.oryclient.internal.localization.OryLocalizer

/** What the biometric prompt shows. A `null` title or cancel label shows the library's text in the app's language. */
internal class BiometricPromptText(
    val title: String?,
    val subtitle: String?,
    val cancelLabel: String?,
)

/** Unlocks a biometric-bound signature with the system biometric prompt. */
internal interface BiometricPrompter {
    /** Whether the device has strong biometrics enrolled. */
    val isAvailable: Boolean

    /**
     * Shows the prompt on [activity] and returns [signature] once the user passed it. A cancelled
     * coroutine closes the prompt and rethrows its `CancellationException`.
     */
    suspend fun authenticate(activity: FragmentActivity, signature: Signature, text: BiometricPromptText): Signature
}

internal class AndroidBiometricPrompter(context: Context) : BiometricPrompter {

    private val manager = BiometricManager.from(context.applicationContext)

    override val isAvailable: Boolean
        get() = manager.canAuthenticate(STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    override suspend fun authenticate(
        activity: FragmentActivity,
        signature: Signature,
        text: BiometricPromptText,
    ): Signature = suspendCancellableCoroutine { continuation ->
        // BiometricPrompt runs on the main thread, without needing a Main coroutine dispatcher.
        val mainThread = ContextCompat.getMainExecutor(activity)
        val shown = AtomicReference<Prompt?>()
        continuation.invokeOnCancellation { mainThread.execute { shown.get()?.close() } }
        mainThread.execute {
            if (!continuation.isActive) return@execute
            // BiometricPrompt ignores a request from an activity that saved its state, and throws for a
            // destroyed one, which saved none when it never started.
            val destroyed = activity.lifecycle.currentState == Lifecycle.State.DESTROYED
            if (destroyed || activity.supportFragmentManager.isStateSaved) {
                continuation.resumeWithException(OryClientException.DeviceAuthentication.Cancelled())
            } else {
                shown.set(Prompt(activity, mainThread, continuation).apply { show(signature, text) })
            }
        }
    }

    /** One prompt on [activity], used on the main thread only. */
    private class Prompt(
        private val activity: FragmentActivity,
        mainThread: Executor,
        private val continuation: CancellableContinuation<Signature>,
    ) : BiometricPrompt.AuthenticationCallback(), LifecycleEventObserver {

        private val prompt = BiometricPrompt(activity, mainThread, this)

        fun show(signature: Signature, text: BiometricPromptText) {
            activity.lifecycle.addObserver(this)
            val localizer = OryLocalizer(activity)
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(text.title ?: localizer.text(R.string.ory_biometric_prompt_title))
                .apply { text.subtitle?.let(::setSubtitle) }
                .setNegativeButtonText(text.cancelLabel ?: localizer.text(R.string.ory_biometric_prompt_cancel))
                .setAllowedAuthenticators(STRONG)
                .build()
            prompt.authenticate(info, BiometricPrompt.CryptoObject(signature))
        }

        fun close() {
            activity.lifecycle.removeObserver(this)
            prompt.cancelAuthentication()
        }

        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            val unlocked = result.cryptoObject?.signature
            finish(
                if (unlocked != null) {
                    Result.success(unlocked)
                } else {
                    Result.failure(
                        OryClientException.DeviceAuthentication.Failed(
                            IllegalStateException("The biometric prompt returned no signature."),
                        ),
                    )
                },
            )
        }

        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            finish(Result.failure(biometricPromptError(errorCode, errString)))
        }

        // BiometricPrompt drops the result of a prompt whose activity is recreated, so the prompt
        // ends when its activity stops, or is destroyed without having started.
        override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
            if (event != Lifecycle.Event.ON_STOP && event != Lifecycle.Event.ON_DESTROY) return
            close()
            finish(Result.failure(OryClientException.DeviceAuthentication.Cancelled()))
        }

        private fun finish(result: Result<Signature>) {
            activity.lifecycle.removeObserver(this)
            if (continuation.isActive) continuation.resumeWith(result)
        }
    }

    private companion object {
        const val STRONG = BiometricManager.Authenticators.BIOMETRIC_STRONG
    }
}

/** The exception for a [BiometricPrompt] error code. */
internal fun biometricPromptError(errorCode: Int, errString: CharSequence): OryClientException = when (errorCode) {
    BiometricPrompt.ERROR_USER_CANCELED,
    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
    BiometricPrompt.ERROR_CANCELED,
    -> OryClientException.DeviceAuthentication.Cancelled()

    BiometricPrompt.ERROR_LOCKOUT,
    BiometricPrompt.ERROR_LOCKOUT_PERMANENT,
    BiometricPrompt.ERROR_NO_BIOMETRICS,
    BiometricPrompt.ERROR_HW_NOT_PRESENT,
    BiometricPrompt.ERROR_HW_UNAVAILABLE,
    -> OryClientException.DeviceAuthentication.BiometricsUnavailable()

    else -> OryClientException.DeviceAuthentication.Failed(IllegalStateException(errString.toString()))
}

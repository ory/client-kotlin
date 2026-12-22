package sh.ory.oryclient.internal.deviceauthn

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.security.Signature
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import sh.ory.oryclient.OryClientException

class AndroidBiometricPrompterTest {

    private val prompter = AndroidBiometricPrompter(InstrumentationRegistry.getInstrumentation().targetContext)
    private val text = BiometricPromptText(title = "Confirm it's you", subtitle = null, cancelLabel = "Cancel")

    @Test
    fun promptOnStoppedActivityIsCancelled() {
        ActivityScenario.launch(FragmentActivity::class.java).use { scenario ->
            // Given an activity in the background, which BiometricPrompt refuses to show a prompt on.
            scenario.moveToState(Lifecycle.State.CREATED)
            lateinit var activity: FragmentActivity
            scenario.onActivity { activity = it }

            // When / Then the prompt ends as cancelled instead of waiting forever.
            runBlocking {
                withTimeout(5.seconds) {
                    assertFailsWith<OryClientException.DeviceAuthentication.Cancelled> {
                        prompter.authenticate(activity, Signature.getInstance("SHA256withECDSA"), text)
                    }
                }
            }
        }
    }

    @Test
    fun promptOnActivityDestroyedBeforeItStartedIsCancelled() {
        // Given an activity that finished in onCreate, which Android destroys without starting it
        ActivityScenario.launch(FinishingActivity::class.java).close()
        val activity = checkNotNull(FinishingActivity.created)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        assertTrue(activity.isDestroyed)

        // When / Then the prompt ends as cancelled instead of failing on its destroyed fragment manager.
        runBlocking {
            withTimeout(5.seconds) {
                assertFailsWith<OryClientException.DeviceAuthentication.Cancelled> {
                    prompter.authenticate(activity, Signature.getInstance("SHA256withECDSA"), text)
                }
            }
        }
    }
}

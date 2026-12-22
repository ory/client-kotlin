package sh.ory.oryclientexample.device

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.fragment.app.FragmentActivity

/**
 * The activity that hosts the biometric prompt of a device key. `OryClient` takes it per call;
 * MainActivity is a FragmentActivity for it.
 */
@Composable
fun promptHost(): FragmentActivity = LocalActivity.current as FragmentActivity

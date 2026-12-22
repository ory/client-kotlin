package sh.ory.oryclientexample.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclientexample.ui.FlowForm

/**
 * Renders a login flow. [onForgotPassword], [onVerificationNeeded] and [onCancel]
 * are optional, so the screen also serves re-authentication and second-factor
 * login, which have a title of their own and no recovery link. [aboveForm] adds
 * content between the title and the form, such as this device's key on the
 * second-factor screen.
 *
 * On the second step of an identifier-first login the flow has no identifier
 * field, so the screen names the account and offers a new flow to change it.
 */
@Composable
fun LoginScreen(
    viewModel: LoginViewModel,
    modifier: Modifier = Modifier,
    onForgotPassword: (() -> Unit)? = null,
    onVerificationNeeded: ((OryVerificationHandle) -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    cancelLabel: String = "Cancel",
    aboveForm: @Composable () -> Unit = {},
) {
    val verificationRequired by viewModel.verificationRequired.collectAsStateWithLifecycle()
    LaunchedEffect(verificationRequired) {
        val verification = verificationRequired ?: return@LaunchedEffect
        onVerificationNeeded?.invoke(verification)
        viewModel.verificationHandled()
    }

    val state by viewModel.state.collectAsStateWithLifecycle()
    val isSubmitting by viewModel.isSubmitting.collectAsStateWithLifecycle()
    val submitError by viewModel.submitError.collectAsStateWithLifecycle()

    when (val current = state) {
        is LoginUiState.Loading -> Centered(modifier) { CircularProgressIndicator() }

        is LoginUiState.Form -> Column(modifier) {
            val (heading, explanation) = title(current.flow)
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp),
            ) {
                Text(heading, style = MaterialTheme.typography.headlineSmall)
                explanation?.let { Text(it) }
                current.flow.submittedIdentifier?.let { identifier ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Signing in as $identifier", modifier = Modifier.weight(1f))
                        TextButton(onClick = viewModel::start, enabled = !isSubmitting) {
                            Text("Use another account")
                        }
                    }
                }
            }
            aboveForm()
            FlowForm(
                flow = current.flow,
                value = { field -> viewModel.formValues[field] },
                onValueChange = viewModel::setValue,
                onSubmit = viewModel::submit,
                isSubmitting = isSubmitting,
                submitError = submitError,
            )
            onForgotPassword?.let {
                TextButton(
                    onClick = it,
                    enabled = !isSubmitting,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text(
                        "Forgot password?",
                        fontWeight = if (current.emphasizesForgotPassword) FontWeight.Bold else null,
                    )
                }
            }
            onCancel?.let {
                TextButton(
                    onClick = it,
                    enabled = !isSubmitting,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text(cancelLabel)
                }
            }
        }

        is LoginUiState.Failed -> Centered(modifier) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(16.dp),
            ) {
                Text("Something went wrong")
                Text(current.message)
                Button(onClick = { viewModel.start() }) { Text("Try again") }
                onCancel?.let { TextButton(onClick = it) { Text(cancelLabel) } }
            }
        }
    }
}

/** `OryFlow.isRefresh` and `requestedAal` tell the screen what it is confirming. */
private fun title(flow: OryFlow): Pair<String, String?> = when {
    flow.requestedAal == OryAuthenticatorAssuranceLevel.AAL2 ->
        "Second factor" to "Your account needs a second sign-in step."
    flow.isRefresh -> "Confirm it's you" to "Enter your password again to continue."
    else -> "Sign in" to null
}

@Composable
private fun Centered(modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        content()
    }
}

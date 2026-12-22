package sh.ory.oryclientexample.registration

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclientexample.ui.FlowForm

@Composable
fun RegistrationScreen(
    viewModel: RegistrationViewModel,
    onVerificationNeeded: (handle: OryVerificationHandle, signedIn: Boolean) -> Unit,
    onAccountCreated: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isSubmitting by viewModel.isSubmitting.collectAsStateWithLifecycle()
    val submitError by viewModel.submitError.collectAsStateWithLifecycle()
    val next by viewModel.next.collectAsStateWithLifecycle()

    // Navigation happens here, not in the view model, because the view model outlives the
    // back stack it would capture across a configuration change.
    LaunchedEffect(next) {
        when (val step = next) {
            is RegistrationNext.Verify -> onVerificationNeeded(step.handle, step.signedIn)
            RegistrationNext.SignIn -> onAccountCreated()
            null -> return@LaunchedEffect
        }
        viewModel.nextHandled()
    }

    when (val current = state) {
        is RegistrationUiState.Loading -> Centered(modifier) { CircularProgressIndicator() }

        is RegistrationUiState.Form -> Column(modifier) {
            Text(
                "Create account",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp),
            )
            FlowForm(
                flow = current.flow,
                value = { field -> viewModel.formValues[field] },
                onValueChange = viewModel::setValue,
                onSubmit = viewModel::submit,
                isSubmitting = isSubmitting,
                submitError = submitError,
            )
        }

        is RegistrationUiState.Failed -> Centered(modifier) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(16.dp),
            ) {
                Text("Something went wrong")
                Text(current.message)
                Button(onClick = { viewModel.start() }) { Text("Try again") }
            }
        }
    }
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

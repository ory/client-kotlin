package sh.ory.oryclientexample.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sh.ory.oryclient.OrySettingsHandle
import sh.ory.oryclientexample.ui.FlowForm

@Composable
fun RecoveryScreen(
    viewModel: RecoveryViewModel,
    setNewPassword: @Composable (OrySettingsHandle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isSubmitting by viewModel.isSubmitting.collectAsStateWithLifecycle()
    val submitError by viewModel.submitError.collectAsStateWithLifecycle()

    when (val current = state) {
        is RecoveryUiState.Loading -> Centered(modifier) { CircularProgressIndicator() }

        is RecoveryUiState.Form -> Column(modifier) {
            Text(
                "Recover your account",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp),
            )
            FlowForm(
                modifier = Modifier.weight(1f, fill = false),
                flow = current.flow,
                value = { field -> viewModel.formValues[field] },
                onValueChange = viewModel::setValue,
                onSubmit = viewModel::submit,
                isSubmitting = isSubmitting,
                submitError = submitError,
            )
            // Ory offers no way back from the address choice, so the app starts over.
            if (current.flow.recoveryAddressActions.isNotEmpty()) {
                TextButton(
                    onClick = viewModel::start,
                    enabled = !isSubmitting,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("Use a different address")
                }
            }
        }

        is RecoveryUiState.SetNewPassword -> setNewPassword(current.settings)

        is RecoveryUiState.Recovered -> Centered(modifier) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(24.dp),
            ) {
                Text("Account recovered", style = MaterialTheme.typography.headlineSmall)
                Text("You're signed in with your new password.", textAlign = TextAlign.Center)
                Button(onClick = viewModel::finish) { Text("Continue") }
            }
        }

        is RecoveryUiState.Failed -> Centered(modifier) {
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

package sh.ory.oryclientexample.verification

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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sh.ory.oryclientexample.ui.FlowForm

@Composable
fun VerificationScreen(
    viewModel: VerificationViewModel,
    onVerified: () -> Unit,
    modifier: Modifier = Modifier,
    onSkip: (() -> Unit)? = null,
    successMessage: String = "Your address has been verified. Sign in to finish.",
    continueLabel: String = "Continue to sign in",
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isSubmitting by viewModel.isSubmitting.collectAsStateWithLifecycle()
    val submitError by viewModel.submitError.collectAsStateWithLifecycle()

    when (val current = state) {
        is VerificationUiState.Loading -> Centered(modifier) { CircularProgressIndicator() }

        is VerificationUiState.Form -> Column(modifier) {
            Text(
                "Verify your address",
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
            onSkip?.let {
                TextButton(onClick = it, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Skip for now") }
            }
        }

        is VerificationUiState.Verified -> Centered(modifier) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(16.dp),
            ) {
                Text("Verified", style = MaterialTheme.typography.headlineSmall)
                Text(successMessage)
                Button(onClick = onVerified) { Text(continueLabel) }
            }
        }

        is VerificationUiState.Failed -> Centered(modifier) {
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
